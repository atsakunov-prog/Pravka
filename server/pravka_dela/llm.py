"""Модели Claude в Делах, их цены и учёт трат — общее для правки словами (ask.py) и разбора (parse.py).

Траты копятся в crm.state 'llm_cost' (всего, по дням, по видам и моделям); писать туда может только
служебный пользователь, поэтому учёт ходит своей сессией. Цены — C:\\Bot\\README.md §5.1.
"""

from __future__ import annotations

import logging
import time
from datetime import timedelta

from psycopg.types.json import Jsonb

from . import db

log = logging.getLogger("dela.llm")

# $ за 1 млн токенов: вход, выход, запись кэша (5 мин), чтение кэша. Правда — Свод (claude.prices, prices() ниже),
# эта таблица — запас, пока Свода нет (06.10.2026, LOGIC.md §11: было около 11 таблиц по службам).
# cache_write_1h — запись часового кэша (справочник Claude Дел с 13.10.2026): вдвое дороже входа.
PRICES = {
    "claude-sonnet-5-5": {"in": 2.0, "out": 10.0, "cache_write": 2.5, "cache_write_1h": 4.0, "cache_read": 0.20},
    "claude-opus-5-5": {"in": 4.0, "out": 20.0, "cache_write": 5.0, "cache_write_1h": 8.0, "cache_read": 0.20},
    # Haiku Дела не зовут, но книга трат (spend.py) считает по этой таблице и строки служб компа (Шаббат грузит
    # главу Haiku): без неё чужая модель считалась бы по цене Opus.
    "claude-haiku-4-5": {"in": 1.0, "out": 5.0, "cache_write": 1.25, "cache_write_1h": 2.0, "cache_read": 0.10},
}
# Выбор в настройках веба («Настройки» → Claude): ключ настройки → модель.
MODELS = {"sonnet": "claude-sonnet-5-5", "opus": "claude-opus-5-5"}
EFFORTS = ("low", "medium", "high")

# Дороги Claude, у которых модель выбирает владелец, а не «Настройки» человека (13.10.2026): одна запись Свода
# models.dela — {дорога: {model, effort}} — меняет их без выкладки («переведи карточку на Sonnet» — одна правка).
# Здесь — заводские значения: Свода нет или в нём чужое слово — они.
ROUTES = {
    # Claude в карточке дела и «Кстати» — как Claude карточек (ask.CARD_MODEL): Opus, глубина явно.
    "task": {"model": "claude-opus-5-5", "effort": "low"},
    # Строка страницы и разговор под ней (13.10.2026): вопросы, правки, новые дела — Opus, глубина явно.
    "talk": {"model": "claude-opus-5-5", "effort": "low"},
    # «Когда» в карточке: фразу, которую не понял свой разбор (when.py), — Sonnet без размышлений.
    "when": {"model": "claude-sonnet-5-5", "effort": "low"},
    # Захват (capture.py, 15.10.2026): фразу, которую правило не узнало, раскладывает модель на сервере — как Разноска
    # телефона до этого (Опус high): та же глубина, только одна дорога на всех.
    "capture": {"model": "claude-opus-5-5", "effort": "high"},
}
ROUTES_KEY = "models.dela"
ROUTES_EVERY = 300  # Свод перечитывается раз в 5 минут: правка владельца доходит быстро, запрос — копеечный


SVOD_EVERY = 3600
_svod: dict = {"at": -SVOD_EVERY, "prices": {}}
_routes: dict = {"at": -ROUTES_EVERY, "value": {}}


def route(url: str | None, name: str) -> tuple[str, str]:
    """Модель и глубина дороги: Свод владельца (models.dela), поверх заводских ROUTES. Модель — только знакомая
    (есть цена), глубина — из EFFORTS; иначе заводское."""
    if url and time.monotonic() - _routes["at"] >= ROUTES_EVERY:
        _routes["at"] = time.monotonic()
        try:
            with db.session(url, "system", via="claude") as conn:
                row = conn.execute("SELECT value FROM crm.svod WHERE owner_id = crm.owner_id() AND key = %s",
                                   (ROUTES_KEY,)).fetchone()
            got = (row or {}).get("value")
            _routes["value"] = got if isinstance(got, dict) else {}
        except Exception:  # noqa: BLE001
            log.exception("дороги Claude из Свода")
    base = ROUTES[name]
    own = _routes["value"].get(name) if isinstance(_routes["value"].get(name), dict) else {}
    model = MODELS.get(own.get("model"), own.get("model"))
    effort = own.get("effort")
    return (model if model in PRICES else base["model"]), (effort if effort in EFFORTS else base["effort"])


def parse_prices(value) -> dict:
    """Запись Свода claude.prices → таблица как PRICES. Кривая модель пропускается, а не роняет всё."""
    got = {}
    for m, v in (value if isinstance(value, dict) else {}).items():
        if not (m.startswith("claude-") and isinstance(v, dict)):
            continue
        try:
            got[m] = {"in": float(v["in"]), "out": float(v["out"]), "cache_write": float(v["cache_write_5m"]),
                      "cache_write_1h": float(v.get("cache_write_1h") or 2 * float(v["in"])),
                      "cache_read": float(v["cache_read"])}
        except (KeyError, TypeError, ValueError):
            log.warning("цены Claude из Свода: %s — кривая запись", m)
    return got


def price_of(table: dict, model: str | None) -> dict:
    """Цена модели из таблицы: точное имя, потом начало имени (claude-opus-5-5-20261001), иначе Opus — дороже не бывает."""
    m = model or ""
    return table.get(m) or next((v for k, v in table.items() if m.startswith(k)), table["claude-opus-5-5"])


def prices(url: str | None = None) -> dict:
    """Цены по моделям: из Свода (claude.prices, перечитывается раз в час), поверх запасной PRICES.

    Свод — правда о ценах для всех: телефон читает его синком, службы на ПК — файлом, который кладут Встречи;
    Дела — прямо из своей базы. Без url (или Свод недоступен) — то, что уже прочитано, иначе запас."""
    if url and time.monotonic() - _svod["at"] >= SVOD_EVERY:
        _svod["at"] = time.monotonic()
        try:
            with db.session(url, "system", via="claude") as conn:
                row = conn.execute("SELECT value FROM crm.svod WHERE key = 'claude.prices' AND value IS NOT NULL "
                                   "ORDER BY updated_at DESC LIMIT 1").fetchone()
            _svod["prices"] = parse_prices(row["value"] if row else None)
        except Exception:  # noqa: BLE001
            log.exception("цены Claude из Свода")
    return {**PRICES, **_svod["prices"]}


def cost(usage: dict | None, model: str | None = None, url: str | None = None) -> float:
    """Цена ответа по его usage; модель — та, что ответила (после отказа бывает резервная). url — освежить
    цены из Свода (не чаще раза в час)."""
    if not usage:
        return 0.0
    p = price_of(prices(url), usage.get("model") or model)
    # Запись кэша — по сроку: 5 минут (cache_write) и час (cache_write_1h, у справочника Дел) стоят по-разному.
    return (usage.get("input", 0) * p["in"] + usage.get("output", 0) * p["out"]
            + usage.get("cache_write", 0) * p["cache_write"]
            + usage.get("cache_write_1h", 0) * p.get("cache_write_1h", 2 * p["in"])
            + usage.get("cache_read", 0) * p["cache_read"]) / 1e6


def usage_of(msg, model: str) -> dict:
    """Токены ответа; запись кэша — раздельно: на 5 минут (cache_write) и на час (cache_write_1h) — у них разная цена."""
    u = msg.usage
    total = getattr(u, "cache_creation_input_tokens", 0) or 0
    split = getattr(u, "cache_creation", None)
    hour = (getattr(split, "ephemeral_1h_input_tokens", 0) or 0) if split is not None else 0
    out = {"model": getattr(msg, "model", None) or model, "input": u.input_tokens, "output": u.output_tokens,
           "cache_write": max(0, total - hour), "cache_read": getattr(u, "cache_read_input_tokens", 0) or 0}
    if hour:
        out["cache_write_1h"] = hour
    return out


def paid(err: Exception, msg, model: str) -> Exception:
    """Ответ оплачен, но не годится (отказ, обрыв, не JSON): ошибка несёт его токены (err.usage) — вызывающий
    запишет траты (account_failed). До 14.10.2026 такие ответы в учёт не попадали вовсе (аудит трат)."""
    try:
        err.usage = usage_of(msg, model)
    except Exception:  # noqa: BLE001 — учёт не должен подменять настоящую ошибку
        pass
    return err


def account_failed(url: str, what: str, err: Exception, model: str) -> None:
    """Траты ответа, который не пригодился (см. paid). Нет токенов в ошибке — сеть, ключ: платить было не за что."""
    u = getattr(err, "usage", None)
    if u:
        account(url, what, cost(u, model, url), u.get("model") or model, usage=u)


def add_usage(a: dict | None, b: dict | None) -> dict:
    """Сумма токенов двух ответов (пачка из многих встреч — одна строка книги)."""
    out = dict(a or {})
    for k, v in (b or {}).items():
        if isinstance(v, (int, float)) and not isinstance(v, bool):
            out[k] = out.get(k, 0) + v
        elif k == "model" and v:
            out.setdefault("model", v)
    return out


def account(url: str, what: str, usd: float, model: str | None = None, usage: dict | None = None,
            batch: bool = False, calls: int = 1, service: str | None = None, task: str | None = None) -> None:
    """Траты в crm.state 'llm_cost' (total, days — последние 120, by — вид, models) и строкой в общую книгу трат
    Claude (crm.claude_spend, spend.py, с 14.10.2026): с токенами, кэшем и признаком пачки — чтобы экран трат и
    недельный советник видели не только $, но и почему столько. Сбой учёта правку не роняет.

    usd — уже со скидкой пачки (вызывающий умножил на 0,5); batch — так ли было; calls — сколько ответов в сумме.
    service и task — строка книги, если она не «Дела · what»: чистка семьи (family_claude) пишется службой family
    и задачей-человеком, чтобы траты было видно по телефонам."""
    if usd <= 0:
        return
    try:
        with db.session(url, "system", via="claude") as conn:
            day = conn.execute("SELECT crm.today()::text AS d").fetchone()["d"]
            row = conn.execute("SELECT value FROM crm.state WHERE key = 'llm_cost' FOR UPDATE").fetchone()
            v = dict(row["value"]) if row else {}
            days, by, models = v.setdefault("days", {}), v.setdefault("by", {}), v.setdefault("models", {})
            v["total"] = round(v.get("total", 0) + usd, 4)
            days[day] = round(days.get(day, 0) + usd, 4)
            by[what] = round(by.get(what, 0) + usd, 4)
            if model:
                models[model] = round(models.get(model, 0) + usd, 4)
            v["days"] = dict(sorted(days.items())[-120:])
            conn.execute("INSERT INTO crm.state (key, value) VALUES ('llm_cost', %s) "
                         "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", (Jsonb(v),))
    except Exception:  # noqa: BLE001
        log.exception("учёт трат Claude")
    try:
        from . import spend

        spend.add(url, task or what, usd, (usage or {}).get("model") or model, usage, batch, calls,
                  **({"service": service} if service else {}))
    except Exception:  # noqa: BLE001
        log.exception("книга трат Claude")


def spent(url: str) -> dict:
    """Траты для «Настроек»: сегодня, 30 дней, всего, по видам и моделям."""
    with db.session(url, "system", via="claude") as conn:
        today = conn.execute("SELECT crm.today() AS d").fetchone()["d"]
        row = conn.execute("SELECT value FROM crm.state WHERE key = 'llm_cost'").fetchone()
    v = dict(row["value"]) if row else {}
    days = v.get("days", {})
    since = (today - timedelta(days=29)).isoformat()
    return {"today": days.get(today.isoformat(), 0), "month": round(sum(x for d, x in days.items() if d >= since), 4),
            "total": v.get("total", 0), "by": v.get("by", {}), "models": v.get("models", {})}
