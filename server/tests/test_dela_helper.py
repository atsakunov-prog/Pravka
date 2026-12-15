"""Помощник человека (15.12.2026, capture.py): фраза с «Д» — не правилу и не модели Дел, а его помощнику.

Владелец: «надо сделать кнопку в правку, которая будет делать ровно то же самое» (что семейный помощник в Telegram).
У человека с settings.helper capture.say ничего не раскладывает: наговорка ждёт помощника, служба помощника забирает её
видом helper_inbox (токеном самого человека) и отвечает операцией capture.helper — ответ встаёт итогом захвата.
Имена и фразы выдуманные.
"""

from __future__ import annotations

import threading
import time
import uuid

import pytest
from starlette.testclient import TestClient

from pravka_dela import api, capture, store, tokens
from pravka_dela import db as dela_db
from pravka_dela.config import Config
from test_dela_schema import dela  # noqa: F401

USER = "marianna"


def ops(url, user, *items):
    return store.apply_ops(url, user, list(items), "app")["results"]


def helper_on(url, user=USER):
    with dela_db.session(url, "system", "test") as c:
        c.execute("UPDATE crm.users SET settings = settings || '{\"helper\": \"fam\"}'::jsonb WHERE id = %s", (user,))


def say(url, text, lane="auto", frm="d", user=USER, ref=None):
    r = ops(url, user, {"op": "capture.say", "text": text, "ref": ref or str(uuid.uuid4()), "lane": lane, "from": frm})[0]
    assert r["ok"], r
    return r["capture"]


def tasks_of(url, user=USER):
    with dela_db.session(url, "system", "test") as c:
        return c.execute("SELECT title FROM tasks.tasks WHERE owner_id = %s", (user,)).fetchall()


def test_phrase_waits_for_helper_and_nothing_is_laid_out(dela):
    helper_on(dela)
    got = say(dela, "купить молоко и напомни завтра взять форму")
    assert got["status"] == "pending" and got["by"] == "helper" and got["helper"] == "fam"
    assert got["head"].startswith("Передал помощнику")
    assert tasks_of(dela) == []  # ни правило («купить молоко» оно бы взяло), ни модель
    # Фоновый разбор её не берёт: без ключа он бы сразу сделал «не разложил».
    assert capture.tick(dela, key="", ask_fn=lambda h, u: pytest.fail("модель Дел не зовётся")) == 0
    again = store.view(dela, USER, "capture", ref=got["ref"])["capture"]
    assert again["status"] == "pending" and again["by"] == "helper"


def test_rule_lane_stays_silent_for_helper(dela):
    """«З» и «сказать» спрашивают правило параллельно своей развилке: у человека с помощником оно молчит, ничего не пишется."""
    helper_on(dela)
    got = say(dela, "купить молоко", lane="rule", frm="z")
    assert got["status"] == "none"
    assert store.view(dela, USER, "helper_inbox")["inbox"] == []


def test_without_helper_capture_is_as_before(dela):
    got = say(dela, "купить магний")
    assert got["status"] == "done" and got["by"] == "rule"
    assert store.view(dela, USER, "helper_inbox")["inbox"] == []


def test_inbox_only_own_and_answer_becomes_capture_result(dela):
    helper_on(dela)
    a = say(dela, "в четверг в 15 маникюр")
    b = say(dela, "надо попросить Сашу купить ботинки Боре", frm="z")
    inbox = store.view(dela, USER, "helper_inbox")["inbox"]
    assert [x["ref"] for x in inbox] == [a["ref"], b["ref"]]
    assert inbox[0]["text"] == "в четверг в 15 маникюр" and inbox[0]["from"] == "d" and inbox[0]["helper"] == "fam"
    assert store.view(dela, "sasha", "helper_inbox")["inbox"] == []  # чужие фразы владелец этим видом не видит

    answer = "Записал.\n\n📋 #12 Маникюр — чт 15:00\n🛒 В покупки: молоко"
    r = ops(dela, USER, {"op": "capture.helper", "ref": a["ref"], "answer": answer})[0]
    assert r["ok"], r
    cap = r["capture"]
    assert cap["status"] == "done" and cap["head"] == "Записал." and cap["answer"] == answer
    assert [x["line"] for x in cap["items"]] == ["Записал.", "📋 #12 Маникюр — чт 15:00", "🛒 В покупки: молоко"]
    assert store.view(dela, USER, "capture", ref=a["ref"])["capture"]["status"] == "done"
    assert [x["ref"] for x in store.view(dela, USER, "helper_inbox")["inbox"]] == [b["ref"]]
    # Повтор (служба не узнала, что ответ дошёл) — прежний итог, без ошибки.
    again = ops(dela, USER, {"op": "capture.helper", "ref": a["ref"], "answer": "другой ответ"})[0]
    assert again["ok"] and again["capture"]["head"] == "Записал."

    one = ops(dela, USER, {"op": "capture.helper", "ref": b["ref"], "answer": "🙋 Саше: Купить ботинки Боре"})[0]
    assert one["capture"]["head"] == "🙋 Саше: Купить ботинки Боре" and one["capture"]["items"] == []


def test_helper_error_and_foreign_phrase(dela):
    helper_on(dela)
    a = say(dela, "что у нас в субботу")
    r = ops(dela, USER, {"op": "capture.helper", "ref": a["ref"], "error": "Claude недоступен"})[0]
    assert r["capture"]["status"] == "error" and r["capture"]["head"] == "Помощник не смог: Claude недоступен"
    # Чужая фраза и фраза без помощника — не его.
    own = say(dela, "купить магний", user="sasha")
    bad = ops(dela, "sasha", {"op": "capture.helper", "ref": own["ref"], "answer": "x"})[0]
    assert not bad["ok"] and "нет такой фразы" in bad["error"]
    b = say(dela, "купить хлеб")
    bad = ops(dela, "sasha", {"op": "capture.helper", "ref": b["ref"], "answer": "x"})[0]
    assert not bad["ok"]
    empty = ops(dela, USER, {"op": "capture.helper", "ref": b["ref"]})[0]
    assert not empty["ok"] and "пустой" in empty["error"]


def test_helper_is_set_only_by_owner_command(dela):
    r = ops(dela, USER, {"op": "user.settings", "settings": {"helper": "fam"}})[0]
    assert not r["ok"] and "команда helper" in r["error"]


def test_long_poll_wakes_on_phrase(dela):
    helper_on(dela)
    h = {"Authorization": f"Bearer {tokens.issue(dela, USER, 'device', 'помощник-тест')}"}
    with TestClient(api.build(Config(db_url=dela))) as client:
        t0 = time.monotonic()
        r = client.get("/api/view/helper_inbox?wait=0.5", headers=h)
        assert r.status_code == 200 and r.json()["inbox"] == [] and time.monotonic() - t0 >= 0.45
        box = {}
        th = threading.Thread(target=lambda: (time.sleep(0.6), box.update(c=say(dela, "купить батарейки"))))
        th.start()
        t0 = time.monotonic()
        r = client.get("/api/view/helper_inbox?wait=20", headers=h)
        took = time.monotonic() - t0
        th.join()
        assert r.status_code == 200, r.text
        assert [x["ref"] for x in r.json()["inbox"]] == [box["c"]["ref"]]
        assert took < 5, took  # толчок, а не конец ожидания
        assert client.get("/api/me", headers=h).json()["settings"]["helper"] == "fam"
