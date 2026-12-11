"""Чистка «П» семейной Правки ключом сервера (11.12.2026, family_claude.py): дверь /api/claude Дел.

Anthropic поддельный (httpx2.MockTransport в клиенте SDK): ответ потоком SSE — тот же, что разбирает телефон. Числа и
тексты выдуманные.
"""

from __future__ import annotations

import json

import anthropic
import httpx2
import pytest
from starlette.testclient import TestClient

from pravka_dela import api, db, guard, parse, spend, store, tokens
from pravka_dela.config import Config
from test_dela_schema import dela  # noqa: F401  (фикстура)

START = {"type": "message_start", "message": {
    "id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-5-5", "content": [],
    "stop_reason": None, "stop_sequence": None,
    "usage": {"input_tokens": 40, "output_tokens": 1, "cache_creation_input_tokens": 0, "cache_read_input_tokens": 3000}}}
EVENTS = [
    START,
    {"type": "content_block_start", "index": 0, "content_block": {"type": "text", "text": ""}},
    {"type": "content_block_delta", "index": 0, "delta": {"type": "text_delta", "text": "Привет, Иван."}},
    {"type": "content_block_stop", "index": 0},
    {"type": "message_delta", "delta": {"stop_reason": "end_turn", "stop_sequence": None}, "usage": {"output_tokens": 7}},
    {"type": "message_stop"},
]
MESSAGE = {"id": "msg_2", "type": "message", "role": "assistant", "model": "claude-sonnet-5-5",
           "content": [{"type": "text", "text": "Привет, Иван."}], "stop_reason": "end_turn", "stop_sequence": None,
           "usage": {"input_tokens": 40, "output_tokens": 7, "cache_creation_input_tokens": 0, "cache_read_input_tokens": 0}}


class FakeAnthropic:
    def __init__(self):
        self.calls: list[tuple[dict, dict]] = []
        self.fail: tuple[int, str] | None = None

    def __call__(self, request: httpx2.Request) -> httpx2.Response:
        body = json.loads(request.content)
        self.calls.append((dict(request.headers), body))
        if self.fail:
            code, kind = self.fail
            return httpx2.Response(code, json={"type": "error", "error": {"type": kind, "message": "выдуманный отказ"}})
        if body.get("stream"):
            sse = "".join(f"event: {e['type']}\ndata: {json.dumps(e, ensure_ascii=False)}\n\n" for e in EVENTS)
            return httpx2.Response(200, content=sse.encode(), headers={"content-type": "text/event-stream"})
        return httpx2.Response(200, json=MESSAGE)


@pytest.fixture
def fake(monkeypatch):
    f = FakeAnthropic()
    real = parse.client

    def client(key, proxy):
        return anthropic.Anthropic(api_key=key, http_client=httpx2.Client(transport=httpx2.MockTransport(f)), max_retries=0)

    monkeypatch.setattr(parse, "client", client)
    yield f
    monkeypatch.setattr(parse, "client", real)


@pytest.fixture
def client(dela):
    with db.session(dela, "system", "t") as c:
        c.execute("UPDATE crm.users SET family = (id IN ('sasha', 'marianna'))")
    return TestClient(api.build(Config(db_url=dela, anthropic_key="sk-test-server", claude_proxy=None)))


def _h(url, user, kind="device", name=None):
    return {"Authorization": f"Bearer {tokens.issue(url, user, kind, name or f'{user}-phone')}"}


def req(stream=True, **kw) -> dict:
    """Запрос, как его собирает ClaudeProvider.request телефона: стабильная голова под кэшем, хвост — текст."""
    body = {"model": "claude-sonnet-5-5", "max_tokens": 1200, "stream": stream,
            "output_config": {"effort": "high"}, "thinking": {"type": "between_tools"},
            "messages": [{"role": "user", "content": [
                {"type": "text", "text": "Ты корректор…", "cache_control": {"type": "ephemeral", "ttl": "1h"}},
                {"type": "text", "text": "привет иван"}]}]}
    body.update(kw)
    return body


def spent(url) -> list[dict]:
    with db.session(url, "system", "t") as c:
        return c.execute("SELECT service, task, model, calls, input, output, cache_read, usd FROM crm.claude_spend "
                         "ORDER BY task").fetchall()


def events(text: str) -> list[dict]:
    return [json.loads(line[6:]) for line in text.splitlines() if line.startswith("data: ")]


def test_family_phone_gets_anthropic_stream_and_spend_is_per_person(dela, client, fake):
    r = client.post("/api/claude", json=req(), headers=_h(dela, "marianna"))
    assert r.status_code == 200 and r.headers["content-type"].startswith("text/event-stream")
    got = events(r.text)
    assert [e["type"] for e in got] == [e["type"] for e in EVENTS]
    assert got[2]["delta"]["text"] == "Привет, Иван." and got[4]["usage"]["output_tokens"] == 7
    # До Anthropic дошёл тот же запрос — ключом сервера, а свежие поля (усилие, размышления) телом как есть.
    headers, body = fake.calls[0]
    assert headers["x-api-key"] == "sk-test-server"
    assert body["output_config"] == {"effort": "high"} and body["thinking"] == {"type": "between_tools"}
    assert body["messages"][0]["content"][0]["cache_control"]["ttl"] == "1h" and body["stream"] is True
    # Книга трат: служба family, задача — человек.
    (row,) = spent(dela)
    assert (row["service"], row["task"], row["model"], row["calls"]) == ("family", "marianna", "claude-sonnet-5-5", 1)
    assert (row["input"], row["output"], row["cache_read"]) == (40, 7, 3000) and float(row["usd"]) > 0


def test_spend_view_shows_family_block_by_name(dela, client, fake):
    client.post("/api/claude", json=req(), headers=_h(dela, "marianna"))
    client.post("/api/claude", json=req(stream=False), headers=_h(dela, "sasha"))
    v = store.view(dela, "sasha", "spend")
    fam = next(b for b in v["periods"]["today"]["blocks"] if b["block"] == "family")
    assert fam["title"] == "Семья" and {t["task"] for t in fam["tasks"]} == {"marianna", "sasha"}
    with db.session(dela, "system", "t") as c:
        names = {r["id"]: r["name"] for r in c.execute("SELECT id, name FROM crm.users").fetchall()}
    assert {t["title"] for t in fam["tasks"]} == {names["marianna"], names["sasha"]}
    assert all(t["service_title"] == "Правка семьи" for t in fam["tasks"])
    assert all(s["service"] != spend.FAMILY for b in v["periods"]["today"]["blocks"] if b["block"] == "server"
               for s in b["services"])


def test_non_stream_answer_is_message_json(dela, client, fake):
    r = client.post("/api/claude", json=req(stream=False), headers=_h(dela, "marianna"))
    assert r.status_code == 200 and r.json()["content"][0]["text"] == "Привет, Иван."
    assert spent(dela)[0]["output"] == 7


def test_strangers_team_and_services_are_refused(dela, client, fake):
    none = client.post("/api/claude", json=req())
    assert none.status_code == 401 and none.json()["type"] == "error"
    team = client.post("/api/claude", json=req(), headers=_h(dela, "natasha"))
    assert team.status_code == 403 and "только семье" in team.json()["error"]["message"]
    svc = client.post("/api/claude", json=req(), headers=_h(dela, "sasha", kind="service", name="meetings"))
    assert svc.status_code == 403 and "только телефону" in svc.json()["error"]["message"]
    assert fake.calls == [] and spent(dela) == []


@pytest.mark.parametrize("bad, word", [
    (req(model="claude-fable-5-2"), "не положена"),
    (req(max_tokens=100_000), "max_tokens"),
    (req(tools=[{"name": "x"}]), "лишние поля"),
    (req(messages=[{"role": "user", "content": [{"type": "image", "source": {}}]}]), "только текстовые"),
    (req(messages=[]), "нет сообщений"),
])
def test_only_narrow_text_requests_pass(dela, client, fake, bad, word):
    r = client.post("/api/claude", json=bad, headers=_h(dela, "marianna"))
    assert r.status_code == 400 and word in r.json()["error"]["message"]
    assert fake.calls == []


def test_anthropic_key_refusal_is_not_401_for_the_phone(dela, client, fake):
    fake.fail = (401, "authentication_error")
    r = client.post("/api/claude", json=req(), headers=_h(dela, "marianna"))
    assert r.status_code == 502 and "на сервере не принят" in r.json()["error"]["message"]
    fake.fail = (529, "overloaded_error")
    r = client.post("/api/claude", json=req(), headers=_h(dela, "marianna"))
    assert r.status_code == 529 and r.json()["error"]["type"] == "overloaded_error"
    assert spent(dela) == []


def test_daily_quota_per_person(dela, client, fake, monkeypatch):
    real = guard.caps

    def caps(url):
        c = real(url)
        return {**c, "user_day": {**c["user_day"], "family": 1}}

    monkeypatch.setattr(guard, "caps", caps)
    h = _h(dela, "marianna")
    assert client.post("/api/claude", json=req(), headers=h).status_code == 200
    r = client.post("/api/claude", json=req(), headers=h)
    assert r.status_code == 429 and "чисток диктовки" in r.json()["error"]["message"]
    assert len(fake.calls) == 1


def test_pair_out_writes_line_instead_of_qr(dela, tmp_path, monkeypatch):
    """`pair --out`: строка подключения — в файл (родным не рядом), QR не рисуется, токен рабочий."""
    import argparse

    from pravka_dela import __main__ as cli

    monkeypatch.setattr(cli.config_mod, "load", lambda env: Config(db_url=dela, phone_url="https://dela.example/"))
    out = tmp_path / "pair.txt"
    args = argparse.Namespace(env=None, user="marianna", name="телефон Марианны", wait=0, out=str(out))
    assert cli.cmd_pair(args, ask=lambda _: pytest.fail("Enter не нужен")) == 0
    line = out.read_text(encoding="utf-8").strip()
    assert line.startswith(cli.PAIR_PREFIX)
    payload = json.loads(line.removeprefix(cli.PAIR_PREFIX))
    assert payload["url"] == "https://dela.example/"
    who = tokens.who(dela, payload["token"])
    assert who is not None and who.user == "marianna" and who.kind == "device"
