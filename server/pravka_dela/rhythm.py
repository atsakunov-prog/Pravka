"""Ритм: регулярное и нерегулярное (01.12.2026, вид rhythm, флаг rhythm).

Владелец: «есть серия дел, которые я делаю каждый день — завтрак, зарядка… они переходят изо дня в день, и мне регулярно
туда нужно добавлять дела — фортепиано, с ребёнком две пьесы до середины месяца. Давай корзину куда-то денем» и «есть
регулярные дела — каждый день, два раза в неделю, как борьба, раз в неделю — и нерегулярные. В нерегулярных бывает рост,
а без регулярных нельзя жить. Должен быть баланс».

Регулярное — дело с повтором (recur, todo.py): у него свои дни, выполнение переносит срок, книга выполнений (done_log,
dela_0037) помнит каждый раз. Нерегулярное — всё остальное. Новой сущности нет: корзина ежедневного — те же дела с
повтором, веб собирает их в «Распорядок» на «Сегодня» и на странице «Ритм» (todo-web: rhythm.ts, ui/Rhythm.tsx).
Практика дерева (цель с ритмом, «БЖЖ два раза в неделю») — смысл; регулярное дело под ней — то, что отмечается.

Здесь — только счёт по книге выполнений, которого у веба нет (в синке книги нет):
- по каждому своему открытому делу с повтором — дни выполнений за эту неделю и число раз за каждую из четырёх недель;
- нерегулярное — сколько сделано на этой неделе и на прошлой (дела без повтора, только вид task, не цели).
Неделя — с понедельника по Москве.
"""

from __future__ import annotations

import datetime as dt

WEEKS = 4


def view_rhythm(conn, user: str, err, day=None, **_) -> dict:
    today = conn.execute("SELECT crm.today() AS d").fetchone()["d"]
    if day:
        try:
            today = dt.date.fromisoformat(str(day)[:10])
        except ValueError:
            raise err("ритм: day — дата ГГГГ-ММ-ДД") from None
    monday = today - dt.timedelta(days=today.isoweekday() - 1)
    since = monday - dt.timedelta(weeks=WEEKS - 1)
    regular = conn.execute(
        "SELECT t.id, t.num FROM tasks.tasks t WHERE t.owner_id = %s AND t.status = 'open' AND t.recur IS NOT NULL "
        "AND t.kind = 'task'", (user,)).fetchall()
    ids = [r["id"] for r in regular]
    tasks: dict[str, dict] = {str(i): {"week": [], "weeks": [0] * WEEKS} for i in ids}
    if ids:
        for r in conn.execute(
                "SELECT task_id, (at AT TIME ZONE 'Europe/Moscow')::date AS d FROM tasks.done_log "
                "WHERE owner_id = %s AND task_id = ANY(%s) AND (at AT TIME ZONE 'Europe/Moscow')::date >= %s "
                "AND (at AT TIME ZONE 'Europe/Moscow')::date <= %s ORDER BY at",
                (user, ids, since, today)).fetchall():
            x = tasks[str(r["task_id"])]
            w = (monday - (r["d"] - dt.timedelta(days=r["d"].isoweekday() - 1))).days // 7  # 0 — эта неделя
            if 0 <= w < WEEKS:
                x["weeks"][w] += 1
            if w == 0 and r["d"].isoformat() not in x["week"]:
                x["week"].append(r["d"].isoformat())
    # Границы недель — полночь по Москве (timestamp AT TIME ZONE — момент той полуночи).
    irr = conn.execute(
        "WITH b AS (SELECT %(m)s::date::timestamp AT TIME ZONE 'Europe/Moscow' AS mon, "
        "                  (%(t)s::date + 1)::timestamp AT TIME ZONE 'Europe/Moscow' AS till) "
        "SELECT count(*) FILTER (WHERE l.at >= b.mon) AS week, count(*) FILTER (WHERE l.at < b.mon) AS last "
        "FROM b, tasks.done_log l JOIN tasks.tasks t ON t.id = l.task_id LEFT JOIN tasks.krug k ON k.id = t.id "
        "WHERE l.owner_id = %(u)s AND l.kind = 'done' AND l.task_kind = 'task' AND t.recur IS NULL "
        "AND NOT coalesce(k.goal, false) AND l.at >= b.mon - interval '7 days' AND l.at < b.till",
        {"u": user, "m": monday, "t": today}).fetchone()
    return {"today": today, "monday": monday, "tasks": tasks,
            "irregular": {"week": irr["week"] or 0, "last": irr["last"] or 0}}


def register(views: dict, err) -> None:
    views["rhythm"] = lambda conn, user, **p: view_rhythm(conn, user, err, **p)
