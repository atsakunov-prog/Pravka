"""Ритм (rhythm.py, вид rhythm): выполнения регулярного по дням и неделям из книги выполнений, счёт нерегулярного."""

from __future__ import annotations

import datetime as dt

from pravka_dela import store
from pravka_dela import db as dela_db
from test_dela_schema import dela  # noqa: F401  (фикстура)


def today(url) -> dt.date:
    with dela_db.session(url, "system", "test") as c:
        return c.execute("SELECT crm.today() AS d").fetchone()["d"]


def ops(url, user, *items):
    return store.apply_ops(url, user, list(items), "app")["results"]


def mk(url, title, user="sasha", **kw):
    return ops(url, user, {"op": "task.create", "task": {"title": title, **kw}})[0]["task"]


def test_rhythm_week_days_weeks_and_irregular(dela, conn):
    d = today(dela)
    monday = d - dt.timedelta(days=d.isoweekday() - 1)
    daily = mk(dela, "Зарядка", due_date=str(d), recur={"every": "day", "n": 1}, due_rule="каждый день")
    twice = mk(dela, "Тренировка", due_date=str(d), recur={"every": "week", "n": 1, "days": [2, 4]}, due_rule="по вт и чт")
    r = ops(dela, "sasha", {"op": "task.done", "id": daily["id"]})[0]
    assert r["ok"], r
    # Прошлая неделя и позапрошлая — строками книги задним числом (как если бы выполнял тогда)
    for back in (3, 10, 11):
        at = dt.datetime.combine(monday - dt.timedelta(days=back), dt.time(9)).isoformat() + "+03:00"
        conn.execute("INSERT INTO tasks.done_log (task_id, owner_id, at, kind) VALUES (%s, 'sasha', %s, 'recur')", (daily["id"], at))
    # Нерегулярное: два сделано, цель и чужое — не в счёт
    for t in ("Позвонить", "Написать"):
        ops(dela, "sasha", {"op": "task.done", "id": mk(dela, t)["id"]})
    goal = mk(dela, "Цель-состояние", goal=True)
    ops(dela, "sasha", {"op": "task.done", "id": goal["id"]})
    ops(dela, "natasha", {"op": "task.done", "id": mk(dela, "Чужое", user="natasha")["id"]})
    v = store.view(dela, "sasha", "rhythm")
    assert v["today"] == str(d) and v["monday"] == str(monday)
    x = v["tasks"][str(daily["id"])]
    assert x["week"] == [str(d)] and x["weeks"] == [1, 1, 2, 0], x
    assert v["tasks"][str(twice["id"])] == {"week": [], "weeks": [0, 0, 0, 0]}
    assert v["irregular"] == {"week": 2, "last": 0}
    # Чужой ритм — пустой
    assert store.view(dela, "natasha", "rhythm")["tasks"] == {}
    assert "rhythm" in store.FEATURES


def test_rhythm_day_param(dela):
    v = store.view(dela, "sasha", "rhythm", day="2026-12-03")
    assert v["monday"] == "2026-11-30" and v["today"] == "2026-12-03"
