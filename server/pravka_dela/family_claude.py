"""Чистка «П» телефонов семьи ключом сервера (11.12.2026, «Правка для семьи»).

Владелец: «давай вариант А — сделаем через ключ на сервере». У семейной Правки (родные владельца) своего ключа
Claude нет и не будет: ключ не уезжает на чужие телефоны. Телефон собирает тот же запрос, что ушёл бы в Anthropic
(промпт чистки, текст, модель, усилие), и шлёт его сюда своим токеном устройства; Дела зовут Claude ключом №1 через
свой клиент (guard.client — рубильник от петли и пороги) и возвращают ответ тем же потоком SSE, что отдал бы
Anthropic: разбор потока на телефоне один на обе дороги.

Узко, потому что это чужие деньги на чужом телефоне:
- только устройство (kind=device) человека с флагом семьи (crm.users.family) — как дверь «Слуха»;
- только модели Sonnet 5.5 и Opus 5.5, max_tokens до MAX_TOKENS, тело до MAX_BODY, поля запроса — белым списком,
  в сообщениях — только текст (ни картинок, ни инструментов: чистке они не нужны, а чужому — дорогая игрушка);
- суточный предел на человека (guard.quota, user_day.family) и пороги задачи family рубильника за 10 минут и час;
- траты — книгой Дел (llm.account, задача family): ответ, оборванный телефоном, — по тому, что успело прийти.

Ошибки — в форме Anthropic ({"type": "error", "error": {...}}): телефон читает их тем же кодом. Свой отказ ключа
у Anthropic (401/403) отдаём как 502 — у телефона 401 значит «тебя не пустили», а не «ключ сервера плох».
"""

from __future__ import annotations

import json
import logging

import anyio
from starlette.requests import Request
from starlette.responses import JSONResponse, Response, StreamingResponse

from . import guard, llm, spend

log = logging.getLogger("dela.family_claude")

TASK = "family"
MODELS = frozenset({"claude-sonnet-5-5", "claude-opus-5-5"})
MAX_BODY = 256 * 1024
MAX_TOKENS = 8192
# Поля запроса, которые шлёт ClaudeProvider телефона (request()); всё прочее — 400.
FIELDS = frozenset({"model", "max_tokens", "messages", "system", "stream", "thinking", "output_config",
                    "temperature", "stop_sequences"})
NO_STORE = {"Cache-Control": "no-store"}


class Refused(Exception):
    def __init__(self, why: str, status: int = 400, kind: str = "invalid_request_error"):
        super().__init__(why)
        self.status, self.kind = status, kind


def error(why: str, status: int, kind: str = "invalid_request_error") -> JSONResponse:
    return JSONResponse({"type": "error", "error": {"type": kind, "message": why}}, status_code=status, headers=NO_STORE)


def _text_blocks(content, where: str) -> None:
    if isinstance(content, str):
        return
    if not isinstance(content, list) or not content:
        raise Refused(f"{where}: ожидается текст")
    for b in content:
        if not isinstance(b, dict) or b.get("type") != "text" or not isinstance(b.get("text"), str):
            raise Refused(f"{where}: только текстовые блоки")
        extra = set(b) - {"type", "text", "cache_control"}
        if extra:
            raise Refused(f"{where}: лишние поля блока: {', '.join(sorted(extra))}")


def check(body) -> dict:
    """Запрос телефона → он же, если годится; иначе Refused со словами."""
    if not isinstance(body, dict):
        raise Refused("ожидается JSON-объект запроса")
    extra = set(body) - FIELDS
    if extra:
        raise Refused(f"лишние поля запроса: {', '.join(sorted(extra))}")
    if body.get("model") not in MODELS:
        raise Refused(f"модель {body.get('model')!r} семье не положена — только {', '.join(sorted(MODELS))}")
    mt = body.get("max_tokens")
    if not isinstance(mt, int) or isinstance(mt, bool) or not 1 <= mt <= MAX_TOKENS:
        raise Refused(f"max_tokens — от 1 до {MAX_TOKENS}")
    msgs = body.get("messages")
    if not isinstance(msgs, list) or not msgs:
        raise Refused("нет сообщений")
    for m in msgs:
        if not isinstance(m, dict) or m.get("role") not in ("user", "assistant") or set(m) - {"role", "content"}:
            raise Refused("сообщение — только role и content")
        _text_blocks(m.get("content"), "сообщение")
    if "system" in body:
        _text_blocks(body["system"], "system")
    return body


def usage(start: dict | None, output: int, model: str) -> dict:
    """Токены потока: вход и кэш — из message_start, выход — последний message_delta (он нарастающий)."""
    s = start or {}
    total = s.get("cache_creation_input_tokens") or 0
    hour = (s.get("cache_creation") or {}).get("ephemeral_1h_input_tokens") or 0
    out = {"model": model, "input": s.get("input_tokens") or 0, "output": output,
           "cache_write": max(0, total - hour), "cache_read": s.get("cache_read_input_tokens") or 0}
    if hour:
        out["cache_write_1h"] = hour
    return out


def _account(url: str, user: str, u: dict) -> None:
    # Книга трат: служба family, задача — человек (экран трат подпишет его именем): траты видны по телефонам.
    usd = llm.cost(u, u.get("model"), url)
    llm.account(url, TASK, usd, u.get("model"), usage=u, service=spend.FAMILY, task=user)
    log.info("семья: %s · %s · вход %s (кэш %s) · выход %s · $%.4f", user, u.get("model"), u.get("input"),
             u.get("cache_read"), u.get("output"), usd)


def _anthropic_error(e: Exception) -> JSONResponse:
    import anthropic

    if isinstance(e, guard.Stopped):
        return error(f"Claude на сервере на паузе: {e}", 429, "rate_limit_error")
    if isinstance(e, anthropic.APIStatusError):
        code = e.status_code
        msg = ""
        body = e.body if isinstance(e.body, dict) else {}
        err = body.get("error") if isinstance(body.get("error"), dict) else body
        msg = str((err or {}).get("message") or e.message or "")
        if code in (401, 403):
            return error(f"Ключ Claude на сервере не принят ({code}): {msg}", 502, "api_error")
        return error(msg or f"Anthropic ответил {code}", code, str((err or {}).get("type") or "api_error"))
    if isinstance(e, anthropic.APIConnectionError):
        return error("Сервер не достучался до Claude — попробуй ещё раз", 502, "api_error")
    log.exception("семья: сбой вызова Claude")
    return error(f"Сбой на сервере: {type(e).__name__}", 500, "api_error")


async def handle(request: Request, who, url: str, key: str, proxy: str | None) -> Response:
    """POST /api/claude: тело — запрос Messages API телефона. Кто и семья ли — проверил вызывающий (api.claude)."""
    if not key:
        return error("На сервере нет ключа Claude", 503, "api_error")
    size = request.headers.get("content-length")
    if size and size.isdigit() and int(size) > MAX_BODY:
        return error(f"запрос больше {MAX_BODY // 1024} КБ", 413)
    raw = await request.body()
    if len(raw) > MAX_BODY:
        return error(f"запрос больше {MAX_BODY // 1024} КБ", 413)
    try:
        body = check(json.loads(raw))
    except ValueError:
        return error("ожидается JSON", 400)
    except Refused as e:
        return error(str(e), e.status, e.kind)
    try:
        await anyio.to_thread.run_sync(guard.quota, url, who.user, TASK)
    except guard.OverQuota as e:
        return error(str(e), 429, "rate_limit_error")

    model = body["model"]
    stream = bool(body.get("stream"))
    # Модель, длина и сообщения — именованными; прочее (system, thinking, output_config…) — как есть телом запроса:
    # SDK сервера может не знать свежих полей, а Anthropic их знает.
    rest = {k: v for k, v in body.items() if k not in ("model", "max_tokens", "messages", "stream")}

    def call():
        cl = guard.client(url, key, proxy, TASK)
        return cl.messages.create(model=model, max_tokens=body["max_tokens"], messages=body["messages"],
                                  stream=stream, extra_body=rest or None)

    try:
        got = await anyio.to_thread.run_sync(call)
    except Exception as e:  # noqa: BLE001 — всё словами в форме Anthropic; не дошедший вызов не оплачен
        return _anthropic_error(e)

    if not stream:
        u = llm.usage_of(got, model)
        await anyio.to_thread.run_sync(_account, url, who.user, u)
        return JSONResponse(json.loads(got.to_json(indent=None)), headers=NO_STORE)

    it = iter(got)
    seen = {"start": None, "output": 0, "model": model}

    def pull():
        return next(it, None)

    async def events():
        try:
            while True:
                try:
                    ev = await anyio.to_thread.run_sync(pull)
                except Exception as e:  # noqa: BLE001 — обрыв посреди ответа: событием error, как у Anthropic
                    msg = getattr(e, "message", None) or str(e) or type(e).__name__
                    yield ("event: error\ndata: " + json.dumps(
                        {"type": "error", "error": {"type": "api_error", "message": msg}}, ensure_ascii=False)
                        + "\n\n").encode()
                    return
                if ev is None:
                    return
                data = json.loads(ev.to_json(indent=None))
                kind = data.get("type")
                if kind == "message_start":
                    msg = data.get("message") or {}
                    seen["start"] = msg.get("usage") or {}
                    seen["model"] = msg.get("model") or model
                elif kind == "message_delta":
                    seen["output"] = int((data.get("usage") or {}).get("output_tokens") or seen["output"])
                yield f"event: {kind}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n".encode()
        finally:
            # И при обрыве телефоном («Сброс»): поток закрыть, а пришедшее — в книгу трат.
            try:
                got.close()
            except Exception:  # noqa: BLE001
                pass
            if seen["start"] is not None:
                with anyio.CancelScope(shield=True):
                    await anyio.to_thread.run_sync(_account, url, who.user,
                                                   usage(seen["start"], seen["output"], seen["model"]))

    return StreamingResponse(events(), media_type="text/event-stream", headers=NO_STORE)
