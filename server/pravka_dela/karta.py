"""Карта клиентов (11.12.2026, dela_0041; веб — #/clients и #/clients/<клиент> в /t).

Владелец: «с партнёром сделать карту наших клиентов: плитки по текущим проектам — общая ситуация (Sonnet 5.5), что
надо сделать (открытое и ждём), счета, последние встречи и содержание; открываешь — наш CRM, но не мега-сложный, а
упрощённый. Сначала простое, потом усложняем». Поэтому здесь нет новой правды: плитка и карточка — срез того, что уже
лежит в Делах (клиент — проект kind client, сделки, дела, оплаты, хронология, встречи). Новое одно — «общая ситуация»
словами Sonnet (crm.situations).

Кто видит. Карта — владельцу и партнёрам (crm.is_partner: флаг партнёра вместе с clients = all и деньгами, команда
partner). Владелец про доступ: «встречи с расшифровкой и итогами плюс рабочие переписки, без семьи, семейных и личных
чатов; партнёр по бизнесу должен знать всё». Значит, партнёру — рабочие встречи клиента с итогом и
договорённостями (crm.partner_meetings, мимо RLS «встречи только владельцу») и сводка, собранная и из рабочей
переписки дайджеста (её пункты лежат на карточке клиента приватными; записи, где есть кто-то из семьи, в сводку не
идут). Сырые пункты переписки и «Только тебе» партнёру не показываются: хронология в карточке — по обычным правам.

Сводка. Вход — словами (facts): клиент, сделки, открытые дела (наши и «ждём»), сделанное за 30 дней, счета, рабочие
встречи за 120 дней с итогами, переписка и звонки за 60 дней. Расшифровки целиком не кладём: итог встречи сделан из
неё же, а расшифровка — десятки тысяч токенов на клиента. Sonnet 5.5 без размышлений, глубина low, ответ — по схеме
(text, pulse). Раз в сутки (05:30 по Москве) — пачкой Message Batches (−50 %), и только клиенты, у которых вход
поменялся (facts_md5): тихий клиент не стоит ни цента. Кэша нет: общий префикс — только правила (меньше порога кэша),
у каждого клиента свой вход. Траты — в книгу (llm.account, задача karta).
"""

from __future__ import annotations

import datetime as dt
import hashlib
import json
import logging
import re
import time
from typing import Any

from psycopg.types.json import Jsonb

from . import db, guard, llm, store
from .meetings import MSK

log = logging.getLogger("dela.karta")

STATE_KEY = "karta"
TASK = "karta"
MODEL = "claude-sonnet-5-5"
EFFORT = "low"
MAX_TOKENS = 1500
SLOT_HOUR, SLOT_MIN = 5, 30          # каждый день 05:30 по Москве: к утру сводки свежие
LATE = dt.timedelta(hours=8)          # комп спал в слот — догоняем в тот же день
BATCH_MAX_AGE = 6 * 3600
RETRY_GAP = 900
LIVE_DAYS = 45                        # клиент на карте: живая сделка или хоть что-то за полтора месяца
PM = "crm.partner_meetings"           # рабочие встречи клиента партнёру (dela_0041); проба на копии подставляет свою

# Сколько всего класть в вход сводки (замер 11.12.2026: самый тяжёлый клиент — около 7 тыс. токенов).
OURS_MAX, WAIT_MAX, DONE_MAX, MEET_MAX, TOUCH_MAX = 25, 15, 12, 8, 30
MEET_DAYS, TOUCH_DAYS, DONE_DAYS = 120, 60, 30
TILE_TOP = 3                          # дел на плитке в каждой группе
TILE_MEETINGS = 2
CARD_MEETINGS = 6
CARD_TIMELINE = 12

RULES = """Ты пишешь «общую ситуацию» по клиенту консалтинговой фирмы «Знакомый финансист» (ЗФ: управленческая
отчётность, косткаттинг, банковский advisory, M&A, сопровождение). Читают двое партнёров: основатель (ведёт
сделки и отношения) и операционный директор. Это плитка на карте клиентов: прочитать за десять секунд перед
созвоном и понять, где мы с этим клиентом.

Как писать text:
- 2–4 коротких предложения, до 450 знаков. Что мы сейчас делаем для клиента, где это стоит, что главное дальше и
  за кем мяч. Есть риск — тишина больше месяца, давние просрочки, давно ждём ответа, счёт не оплачен — назови его.
- Только факты из входа: не выдумывай сумм, имён, сроков и договорённостей. Нет данных — так и скажи коротко.
- Даты числами («до 15.12», «встреча 09.12»), не «вчера» и не «на прошлой неделе»: текст живёт несколько дней.
- Название клиента не повторяй — оно уже на плитке. Без вступлений, без канцелярита и оценок людей.
- Пиши просто, как партнёр партнёру. Имена — как во входе.

pulse — одним словом, для цвета плитки:
- moving — за две недели было движение (встреча, звонок, сделанные дела) и понятен следующий шаг;
- waiting — главное сейчас ждём от клиента или третьих лиц;
- stuck — тишина больше месяца, или главное просрочено, или нет следующего шага."""

SCHEMA = {"type": "object", "additionalProperties": False, "required": ["text", "pulse"],
          "properties": {"text": {"type": "string"},
                         "pulse": {"type": "string", "enum": ["moving", "waiting", "stuck"]}}}

STAGE = {"lead": "лид", "proposal": "КП", "mandate": "мандат", "active": "в работе", "closing": "закрытие",
         "archive": "архив"}
OUTCOME = {"won": "выиграли", "lost": "проиграли", "paused": "заморожено"}
# Пункт дайджеста начинается шапкой сводки («Telegram, пт 11.12, 15:00 · ночь: …») — дата уже есть в строке входа.
DIGEST_HEAD = re.compile(r"^Telegram, [а-я]{2} \d\d\.\d\d, \d\d:\d\d(?: · [а-я]+)?: ")
KIND = {"call": "звонок", "meeting": "встреча", "zoom": "zoom", "telegram": "переписка", "email": "почта",
        "whatsapp": "whatsapp", "note": "заметка"}

# Клиент на карте: не в архиве и живой — сделка не в архиве, или за LIVE_DAYS дней дело заведено или закрыто, контакт
# хронологии (без упоминаний) или рабочая встреча. Встречи — через crm.partner_meetings: у партнёра RLS встреч пустой.
LIVE = """p.kind = 'client' AND p.archived_at IS NULL AND (
    EXISTS (SELECT 1 FROM crm.deals d WHERE d.project_id = p.id AND d.stage <> 'archive')
    OR EXISTS (SELECT 1 FROM tasks.tasks t WHERE t.project_id = p.id
               AND greatest(t.created_at, t.completed_at) >= now() - make_interval(days => %(days)s))
    OR EXISTS (SELECT 1 FROM crm.interactions i WHERE i.project_id = p.id AND i.deleted_at IS NULL AND NOT i.mention
               AND i.at >= now() - make_interval(days => %(days)s))
    OR EXISTS (SELECT 1 FROM {pm}(p.id, 1) m WHERE m.started_at >= now() - make_interval(days => %(days)s)))"""


def live() -> str:
    return LIVE.replace("{pm}", PM)


# ── Кто смотрит ─────────────────────────────────────────────────────────


def is_partner(conn, user: str) -> bool:
    return bool(conn.execute("SELECT crm.is_partner(%s) AS x", (user,)).fetchone()["x"])


def _need(conn, user: str) -> None:
    if not is_partner(conn, user):
        raise store.OpError("карта клиентов открыта только владельцу и партнёрам ЗФ")


def _money(conn, user: str) -> bool:
    return bool(conn.execute("SELECT crm.money_ok(%s) AS x", (user,)).fetchone()["x"])


# ── Срез клиента: общее для плитки, карточки и входа сводки ─────────────


def _tasks(conn, pid, limit: int | None = None) -> tuple[list[dict], list[dict]]:
    """Открытые дела клиента (все сделки и без сделки): наши — и то, что ждём от других (ball waiting). Сверху —
    «ждут от меня», потом по сроку, без срока — свежие первыми."""
    rows = conn.execute(
        "SELECT t.id, t.num, t.title, t.ball, t.owed, t.due_date, t.created_at, t.waiting_since, t.deal_id, "
        "  u.name AS who, coalesce(pe.short, pe.name) AS person "
        "FROM tasks.v_tasks t LEFT JOIN crm.users u ON u.id = t.owner_id LEFT JOIN crm.people pe ON pe.id = t.person_id "
        "WHERE t.project_id = %s AND t.status = 'open' AND NOT t.goal AND t.kind = 'task' "
        "ORDER BY t.owed DESC, t.due_date NULLS LAST, t.created_at DESC", (pid,)).fetchall()
    ours = [dict(r) for r in rows if r["ball"] != "waiting"]
    wait = [dict(r) for r in rows if r["ball"] == "waiting"]
    return (ours[:limit], wait[:limit]) if limit else (ours, wait)


def _counts(conn, pid, today: dt.date) -> dict:
    r = conn.execute(
        "SELECT count(*) FILTER (WHERE ball IS DISTINCT FROM 'waiting') AS ours, "
        "       count(*) FILTER (WHERE ball IS DISTINCT FROM 'waiting' AND due_date < %s) AS overdue, "
        "       count(*) FILTER (WHERE ball = 'waiting') AS waiting "
        "FROM tasks.v_tasks WHERE project_id = %s AND status = 'open' AND NOT goal AND kind = 'task'", (today, pid)).fetchone()
    return dict(r)


def _deals(conn, pid, closed_days: int = 0) -> list[dict]:
    """Сделки клиента: живые, и закрытые за closed_days дней (для входа сводки). Деньги прячет crm.v_deals."""
    return [dict(r) for r in conn.execute(
        "SELECT d.id, d.name, d.stage, d.outcome, d.closed_on, d.deal_type, d.description, d.fee_kop, d.fee_kind, "
        "  d.retainer_kop, d.success_pct, coalesce(pe.short, pe.name) AS lead "
        "FROM crm.v_deals d LEFT JOIN crm.people pe ON pe.id = d.lead_person_id "
        "WHERE d.project_id = %s AND (d.stage <> 'archive' OR d.closed_on >= crm.today() - %s) "
        "ORDER BY d.stage = 'archive', d.name", (pid, closed_days)).fetchall()]


def _payments(conn, pid) -> list[dict]:
    """Счета и оплаты клиента (все сделки), кроме отменённых. Тем, кому деньги не открыты, политика отдаёт пусто."""
    return [dict(r) for r in conn.execute(
        "SELECT pm.id, pm.deal_id, d.name AS deal_name, pm.kind, pm.title, pm.amount_kop, pm.due_on, pm.invoiced_on, "
        "  pm.paid_on, pm.sent_to, pm.note "
        "FROM crm.payments pm JOIN crm.deals d ON d.id = pm.deal_id "
        "WHERE d.project_id = %s AND pm.cancelled_at IS NULL "
        "ORDER BY pm.paid_on IS NOT NULL, coalesce(pm.paid_on, pm.invoiced_on, pm.due_on, pm.created_at::date) DESC", (pid,)).fetchall()]


def money_sum(pays: list[dict], today: dt.date) -> dict:
    """Счета на плитке: выставлено и не оплачено (из них просрочено — срок оплаты или, без него, 14 дней со счёта),
    ждём без счёта, последняя оплата."""
    open_ = [p for p in pays if p["invoiced_on"] and not p["paid_on"]]
    late = [p for p in open_ if (p["due_on"] or p["invoiced_on"] + dt.timedelta(days=14)) < today]
    planned = [p for p in pays if not p["invoiced_on"] and not p["paid_on"]]
    paid = sorted((p for p in pays if p["paid_on"]), key=lambda p: p["paid_on"], reverse=True)
    return {"invoiced_kop": sum(p["amount_kop"] for p in open_), "invoiced_n": len(open_), "late_n": len(late),
            "planned_kop": sum(p["amount_kop"] for p in planned), "planned_n": len(planned),
            "paid_last": {"on": paid[0]["paid_on"], "kop": paid[0]["amount_kop"]} if paid else None}


def _meetings(conn, pid, n: int) -> list[dict]:
    out = []
    for r in conn.execute(f"SELECT * FROM {PM}(%s, %s)", (pid, n)).fetchall():
        ag = [x if isinstance(x, str) else json.dumps(x, ensure_ascii=False) for x in (r["agreements"] or [])]
        out.append({"id": r["id"], "at": r["started_at"], "title": r["title"], "duration_min": r["duration_min"],
                    "kind": r["kind"], "summary": r["summary"] or "", "agreements": ag})
    return out


def _situation(conn, pid) -> dict | None:
    r = conn.execute("SELECT text, pulse, made_at FROM crm.situations WHERE project_id = %s", (pid,)).fetchone()
    return {"text": r["text"], "pulse": r["pulse"], "at": r["made_at"]} if r else None


def _fresh(conn, pid) -> dt.datetime | None:
    """Когда с клиентом что-то было (видно смотрящему): дело заведено или закрыто, контакт, рабочая встреча."""
    return conn.execute(
        "SELECT greatest("
        " (SELECT max(greatest(t.created_at, t.completed_at)) FROM tasks.tasks t WHERE t.project_id = %(p)s),"
        " (SELECT max(i.at) FROM crm.interactions i WHERE i.project_id = %(p)s AND i.deleted_at IS NULL AND NOT i.mention),"
        f" (SELECT max(m.started_at) FROM {PM}(%(p)s, 1) m)) AS at", {"p": pid}).fetchone()["at"]


def _short(t: str, n: int) -> str:
    t = " ".join((t or "").split())
    return t if len(t) <= n else t[: n - 1].rstrip() + "…"


def _task_row(t: dict) -> dict:
    return {"id": t["id"], "num": t["num"], "title": t["title"], "due_date": t["due_date"], "who": t["who"],
            "person": t["person"], "owed": t["owed"], "since": t["waiting_since"] or t["created_at"]}


# ── Виды ────────────────────────────────────────────────────────────────


def view_karta(conn, user, **_):
    """Плитки: живые клиенты, свежие сверху. На плитке — сделки, общая ситуация, наши дела и «ждём» (счётом и тремя
    первыми), счета, две последние рабочие встречи с итогом."""
    _need(conn, user)
    today = conn.execute("SELECT crm.today() AS d").fetchone()["d"]
    money = _money(conn, user)
    rows = conn.execute(f"SELECT p.id, p.name FROM crm.projects p WHERE {live()}", {"days": LIVE_DAYS}).fetchall()
    tiles = []
    for p in rows:
        pid = p["id"]
        ours, wait = _tasks(conn, pid, TILE_TOP)
        n = _counts(conn, pid, today)
        tiles.append({
            "id": pid, "name": p["name"],
            "deals": [{"id": d["id"], "name": d["name"], "stage": d["stage"], "lead": d["lead"]} for d in _deals(conn, pid)],
            "situation": _situation(conn, pid),
            "ours": {"n": n["ours"], "overdue": n["overdue"], "top": [_task_row(t) for t in ours]},
            "waiting": {"n": n["waiting"], "top": [_task_row(t) for t in wait]},
            "money": money_sum(_payments(conn, pid), today) if money else None,
            "meetings": [{**m, "summary": _short(m["summary"], 280), "agreements": m["agreements"][:2]}
                         for m in _meetings(conn, pid, TILE_MEETINGS)],
            "fresh": _fresh(conn, pid),
        })
    epoch = dt.datetime(2000, 1, 1, tzinfo=dt.timezone.utc)
    tiles.sort(key=lambda x: (x["fresh"] or epoch), reverse=True)
    return {"clients": tiles, "money": money, "today": today}


def view_karta_client(conn, user, project_id=None, **_):
    """Карточка клиента — CRM попроще: общая ситуация, сделки словами, все открытые дела (наши и «ждём»), сделанное за
    месяц, счета, рабочие встречи с итогами и договорённостями, хронология без встреч, люди с контактами."""
    _need(conn, user)
    if not project_id:
        raise store.OpError("нужен project_id")
    p = conn.execute("SELECT p.id, p.name, p.note, p.folder_url, p.status, o.name AS org FROM crm.projects p "
                     "LEFT JOIN crm.orgs o ON o.id = p.org_id WHERE p.id = %s AND p.kind = 'client'", (project_id,)).fetchone()
    if not p:
        raise store.OpError("нет такого клиента или он не виден")
    today = conn.execute("SELECT crm.today() AS d").fetchone()["d"]
    money = _money(conn, user)
    ours, wait = _tasks(conn, project_id)
    done = conn.execute(
        "SELECT t.id, t.num, t.title, t.completed_at, u.name AS who FROM tasks.v_tasks t LEFT JOIN crm.users u ON u.id = t.owner_id "
        "WHERE t.project_id = %s AND t.status = 'done' AND NOT t.goal AND t.kind = 'task' "
        "AND t.completed_at >= now() - make_interval(days => %s) ORDER BY t.completed_at DESC LIMIT 10",
        (project_id, DONE_DAYS)).fetchall()
    pays = _payments(conn, project_id) if money else []
    timeline = conn.execute(
        "SELECT i.id, i.at, i.kind, i.summary, i.next_step, d.name AS deal_name FROM crm.v_interactions i "
        "LEFT JOIN crm.deals d ON d.id = i.deal_id WHERE i.project_id = %s AND i.deleted_at IS NULL AND NOT i.mention "
        "AND i.source <> 'meeting' ORDER BY i.at DESC LIMIT %s", (project_id, CARD_TIMELINE)).fetchall()
    people = conn.execute(
        "SELECT pe.id, pe.name, pe.role, pe.phones, pe.telegram_username, pe.emails FROM crm.v_people pe "
        "WHERE pe.archived_at IS NULL AND pe.user_id IS NULL AND ("
        " (pe.org_id IS NOT NULL AND pe.org_id = (SELECT org_id FROM crm.projects WHERE id = %(p)s))"
        " OR EXISTS (SELECT 1 FROM crm.deals d WHERE d.project_id = %(p)s AND d.stage <> 'archive' AND pe.id = ANY (d.person_ids))"
        ") ORDER BY pe.name LIMIT 12", {"p": project_id}).fetchall()
    deals = _deals(conn, project_id)
    return {
        "project": dict(p),
        "situation": _situation(conn, project_id),
        "deals": deals,
        "ours": [_task_row(t) for t in ours],
        "waiting": [_task_row(t) for t in wait],
        "done": [dict(r) for r in done],
        "money": money,
        "payments": pays,
        "money_sum": money_sum(pays, today) if money else None,
        "meetings": _meetings(conn, project_id, CARD_MEETINGS),
        "timeline": [dict(r) for r in timeline],
        "people": [dict(r) for r in people],
        "today": today,
    }


store.VIEWS.update({"karta": view_karta, "karta_client": view_karta_client})


# ── Вход сводки ─────────────────────────────────────────────────────────


def _d(v, today: dt.date) -> str:
    if v is None:
        return "—"
    if isinstance(v, dt.datetime):
        v = v.astimezone(MSK).date()
    return v.strftime("%d.%m") if v.year == today.year else v.strftime("%d.%m.%Y")


def _rub(kop) -> str:
    return f"{round((kop or 0) / 100):,}".replace(",", " ") + " ₽"


def _facts(conn, pid) -> str:
    """Срез клиента словами — вход Sonnet. Читается служебным пользователем (видит всё), поэтому семья отсекается здесь:
    записи хронологии, где среди людей кто-то из семьи владельца (crm.users.family, кроме него самого), не идут.
    «Только тебе» (crm.insights) не идёт вовсе. Сегодняшней даты во входе нет — иначе он менялся бы каждый день и
    сводка переписывалась бы впустую; модель пишет даты числами."""
    today = conn.execute("SELECT crm.today() AS d").fetchone()["d"]
    p = conn.execute("SELECT p.name, p.note, o.name AS org FROM crm.projects p LEFT JOIN crm.orgs o ON o.id = p.org_id "
                     "WHERE p.id = %s", (pid,)).fetchone()
    fam = [r["person_id"] for r in conn.execute(
        "SELECT person_id FROM crm.users WHERE family AND role <> 'owner' AND person_id IS NOT NULL").fetchall()]
    out = [f"КЛИЕНТ: {p['name']}" + (f" (компания: {p['org']})" if p["org"] and p["org"] != p["name"] else "")]
    if p["note"]:
        out.append("О КЛИЕНТЕ: " + _short(p["note"], 600))

    deals = _deals(conn, pid, 120)
    out.append("\nСДЕЛКИ (проекты ЗФ у клиента):" if deals else "\nСДЕЛОК НЕТ — только отношения и дела.")
    for d in deals:
        bits = [STAGE.get(d["stage"], d["stage"])]
        if d["stage"] == "archive":
            bits.append(OUTCOME.get(d["outcome"] or "", "закрыта") + (f" {_d(d['closed_on'], today)}" if d["closed_on"] else ""))
        if d["deal_type"]:
            bits.append(d["deal_type"])
        if d["lead"]:
            bits.append("ведёт " + d["lead"])
        if d["fee_kop"]:
            bits.append("гонорар " + _rub(d["fee_kop"]))
        if d["retainer_kop"]:
            bits.append("в месяц " + _rub(d["retainer_kop"]))
        if d["success_pct"]:
            bits.append(f"успех {d['success_pct']:g} %")
        line = f"- «{d['name']}»: " + ", ".join(bits)
        if d["description"]:
            line += ". Суть: " + _short(d["description"], 400)
        out.append(line)

    ours, wait = _tasks(conn, pid)
    if ours:
        out.append(f"\nДЕЛА — ДЕЛАЕМ МЫ (открыто {len(ours)}" + (f", показаны первые {OURS_MAX}" if len(ours) > OURS_MAX else "") + "):")
        for t in ours[:OURS_MAX]:
            tail = [x for x in (t["who"], f"срок {_d(t['due_date'], today)}" + (" — просрочено" if t["due_date"] and t["due_date"] < today else "")
                                if t["due_date"] else None, "ждут от нас" if t["owed"] else None,
                                f"с {t['person']}" if t["person"] else None, f"заведено {_d(t['created_at'], today)}") if x]
            out.append(f"- {_short(t['title'], 160)} · " + " · ".join(tail))
    if wait:
        out.append(f"\nЖДЁМ ОТ ДРУГИХ (открыто {len(wait)}" + (f", показаны первые {WAIT_MAX}" if len(wait) > WAIT_MAX else "") + "):")
        for t in wait[:WAIT_MAX]:
            out.append(f"- {_short(t['title'], 160)} · от {t['person'] or 'кого-то'} · ждём с {_d(t['waiting_since'] or t['created_at'], today)}")
    if not ours and not wait:
        out.append("\nОТКРЫТЫХ ДЕЛ НЕТ.")

    done = conn.execute(
        "SELECT t.title, t.completed_at FROM tasks.v_tasks t WHERE t.project_id = %s AND t.status = 'done' AND NOT t.goal "
        "AND t.kind = 'task' AND t.completed_at >= now() - make_interval(days => %s) ORDER BY t.completed_at DESC LIMIT %s",
        (pid, DONE_DAYS, DONE_MAX)).fetchall()
    if done:
        out.append(f"\nСДЕЛАНО ЗА {DONE_DAYS} ДНЕЙ:")
        out += [f"- {_d(t['completed_at'], today)} {_short(t['title'], 140)}" for t in done]

    pays = _payments(conn, pid)
    if pays:
        out.append("\nСЧЕТА И ОПЛАТЫ:")
        for x in pays[:10]:
            st = (f"оплачен {_d(x['paid_on'], today)}" if x["paid_on"] else
                  f"счёт {_d(x['invoiced_on'], today)}, не оплачен" + (f", срок {_d(x['due_on'], today)}" if x["due_on"] else "")
                  if x["invoiced_on"] else "ждём, счёта ещё нет" + (f", к {_d(x['due_on'], today)}" if x["due_on"] else ""))
            out.append(f"- {_rub(x['amount_kop'])} · {x['title'] or x['deal_name']} · {st}")

    ms = [m for m in _meetings(conn, pid, MEET_MAX)
          if m["at"] >= dt.datetime.now(dt.timezone.utc) - dt.timedelta(days=MEET_DAYS)]
    if ms:
        out.append(f"\nВСТРЕЧИ (рабочие, свежие сверху, за {MEET_DAYS} дней):")
        for m in ms:
            line = f"- {_d(m['at'], today)} «{m['title']}»" + (f", {m['duration_min']} мин" if m["duration_min"] else "")
            if m["summary"]:
                line += ". Итог: " + _short(m["summary"], 900)
            if m["agreements"]:
                line += " Договорились: " + "; ".join(_short(a, 160) for a in m["agreements"][:6])
            out.append(line)

    touches = conn.execute(
        "SELECT i.at, i.kind, i.summary, i.next_step FROM crm.interactions i "
        "WHERE i.project_id = %s AND i.deleted_at IS NULL AND NOT i.mention AND i.source <> 'meeting' "
        "AND i.at >= now() - make_interval(days => %s) AND NOT (i.person_ids && %s::uuid[]) "
        "ORDER BY i.at DESC LIMIT %s", (pid, TOUCH_DAYS, fam, TOUCH_MAX)).fetchall()
    if touches:
        out.append(f"\nПЕРЕПИСКА, ЗВОНКИ, ЗАМЕТКИ (за {TOUCH_DAYS} дней, свежие сверху):")
        for i in touches:
            line = f"- {_d(i['at'], today)} {KIND.get(i['kind'], i['kind'])}: {_short(DIGEST_HEAD.sub('', i['summary']), 320)}"
            if i["next_step"]:
                line += f" → дальше: {_short(i['next_step'], 160)}"
            out.append(line)
    return "\n".join(out)


def facts(url: str, pid) -> str:
    with db.session(url, "system", via="claude") as conn:
        return _facts(conn, pid)


def md5(text: str) -> str:
    return hashlib.md5(text.encode("utf-8")).hexdigest()


def tokens(text: str) -> int:
    """Прикидка токенов русского текста (≈ 2,6 знака на токен у Claude) — для --dry и журнала."""
    return round(len(text) / 2.6)


def pick(url: str, only: list[str] | None = None) -> list[dict]:
    """Живые клиенты (LIVE); only — по части имени или алиасу."""
    with db.session(url, "system", via="claude") as conn:
        rows = conn.execute(f"SELECT p.id, p.name, p.aliases FROM crm.projects p WHERE {live()} ORDER BY p.name",
                            {"days": LIVE_DAYS}).fetchall()
    if not only:
        return [dict(r) for r in rows]
    want = [w.strip().lower() for w in only if w.strip()]
    return [dict(r) for r in rows
            if any(w in r["name"].lower() or any(w in (a or "").lower() for a in (r["aliases"] or [])) for w in want)]


# ── Claude ──────────────────────────────────────────────────────────────


def params(f: str) -> dict:
    # Sonnet 5.5 без размышлений — between_tools (thinking у него не выключается; правило 6 карты).
    return {"model": MODEL, "max_tokens": MAX_TOKENS, "system": RULES, "thinking": {"type": "between_tools"},
            "output_config": {"effort": EFFORT, "format": {"type": "json_schema", "schema": SCHEMA}},
            "messages": [{"role": "user", "content": f}]}


def parse(msg) -> dict:
    if getattr(msg, "stop_reason", None) in ("refusal", "max_tokens"):
        raise RuntimeError(f"сводка оборвана ({msg.stop_reason})")
    data = json.loads(next((b.text for b in msg.content if getattr(b, "type", "") == "text"), "") or "{}")
    text = " ".join(str(data.get("text") or "").split())
    if not text:
        raise RuntimeError("пустая сводка")
    pulse = data.get("pulse") if data.get("pulse") in ("moving", "waiting", "stuck") else None
    return {"text": text[:1200], "pulse": pulse}


def _store(url: str, pid: str, got: dict, h: str, usd: float, model: str) -> None:
    with db.session(url, "system", "svc:karta", "claude") as conn:
        conn.execute(
            "INSERT INTO crm.situations (project_id, text, pulse, facts_md5, model, usd, made_at) "
            "VALUES (%s, %s, %s, %s, %s, %s, now()) ON CONFLICT (project_id) DO UPDATE SET text = EXCLUDED.text, "
            "pulse = EXCLUDED.pulse, facts_md5 = EXCLUDED.facts_md5, model = EXCLUDED.model, usd = EXCLUDED.usd, made_at = now()",
            (pid, got["text"], got["pulse"], h, model, round(usd, 6)))


def _state(url: str) -> dict:
    with db.session(url, "system", via="claude") as conn:
        row = conn.execute("SELECT value FROM crm.state WHERE key = %s", (STATE_KEY,)).fetchone()
    return dict(row["value"]) if row else {}


def _save(url: str, value: dict) -> None:
    with db.session(url, "system", "svc:karta", "claude") as conn:
        conn.execute("INSERT INTO crm.state (key, value) VALUES (%s, %s) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value",
                     (STATE_KEY, Jsonb(value)))


def changed(url: str, only: list[str] | None = None, force: bool = False, limit: int | None = None) -> list[dict]:
    """Клиенты, чью сводку пора писать: вход поменялся (или сводки нет; force — все)."""
    clients = pick(url, only)
    with db.session(url, "system", via="claude") as conn:
        old = {str(r["project_id"]): r["facts_md5"] for r in conn.execute("SELECT project_id, facts_md5 FROM crm.situations").fetchall()}
    out = []
    for c in clients:
        f = facts(url, c["id"])
        h = md5(f)
        if force or old.get(str(c["id"])) != h:
            out.append({"id": str(c["id"]), "name": c["name"], "facts": f, "md5": h})
        if limit and len(out) >= limit:
            break
    return out


def send(url: str, key: str, proxy: str | None, only: list[str] | None = None, batch: bool = True,
         force: bool = False, limit: int | None = None, client=None, state: dict | None = None,
         now: dt.datetime | None = None) -> dict:
    """Собрать входы и отправить: пачкой (как ночью) или сразу (batch=False — проба на одном-двух клиентах)."""
    now = now or dt.datetime.now(dt.timezone.utc)
    st = state if state is not None else _state(url)
    day = now.astimezone(MSK).date().isoformat()
    todo = changed(url, only, force, limit)
    if not todo:
        if batch:
            _save(url, {**st, "day": day, "last": {"day": day, "skipped": "входы не менялись"}})
        return {"sent": 0}
    if client is None:
        client = guard.client(url, key, proxy, TASK)  # защита от петли (аудит №12)
    if not batch:
        from .parse import FALLBACK_BETA

        usage, done, errors = {}, [], []
        for c in todo:
            msg = client.beta.messages.create(**params(c["facts"]), betas=[FALLBACK_BETA], fallbacks="default")
            u = llm.usage_of(msg, MODEL)
            usd = llm.cost(u, MODEL, url)
            usage = llm.add_usage(usage, u)
            try:
                got = parse(msg)
            except (RuntimeError, ValueError) as e:
                errors.append({"name": c["name"], "error": str(e)[:200]})
                continue
            _store(url, c["id"], got, c["md5"], usd, u.get("model") or MODEL)
            done.append({"name": c["name"], **got, "usd": round(usd, 4), "in": u.get("input"), "out": u.get("output")})
        usd_all = llm.cost(usage, MODEL, url)
        llm.account(url, TASK, usd_all, usage.get("model") or MODEL, usage=usage, batch=False, calls=len(todo))
        return {"direct": True, "done": done, "errors": errors, "usd": round(usd_all, 4)}
    try:
        b = client.messages.batches.create(requests=[{"custom_id": c["id"], "params": params(c["facts"])} for c in todo])
    except guard.Stopped:
        raise
    except Exception as e:  # noqa: BLE001 — отказ Anthropic или сеть: день не отмечен, попытка через RETRY_GAP
        why = guard.reason(e)
        _save(url, {**st, "retry_at": now.timestamp() + RETRY_GAP, "last": {"day": day, "error": why}})
        log.warning("карта клиентов: пачка не ушла — %s", why)
        return {"error": why}
    _save(url, {**st, "day": day, "batch": {"id": b.id, "at": time.time(), "day": day,
                                            "md5": {c["id"]: c["md5"] for c in todo}}})
    log.info("карта клиентов: %d сводок — пачкой %s", len(todo), b.id)
    return {"sent": len(todo), "batch": b.id}


def collect(url: str, st: dict, client) -> dict | None:
    """Досмотреть пачку: готова — сводки в crm.situations, траты одной строкой книги (со скидкой пачки)."""
    b = st["batch"]
    info = client.messages.batches.retrieve(b["id"])
    if info.processing_status != "ended":
        if time.time() - b["at"] < BATCH_MAX_AGE:
            return None
        try:
            client.messages.batches.cancel(b["id"])
        except Exception:  # noqa: BLE001
            pass
        _save(url, {**st, "batch": None, "last": {"day": b["day"], "error": "пачка застряла"}})
        log.warning("карта клиентов: пачка %s застряла — до завтра", b["id"])
        return {"error": True}
    usage, ok, bad = {}, 0, 0
    for res in client.messages.batches.results(b["id"]):
        if res.result.type != "succeeded":
            bad += 1
            continue
        msg = res.result.message
        u = llm.usage_of(msg, MODEL)
        usage = llm.add_usage(usage, u)
        try:
            got = parse(msg)
        except (RuntimeError, ValueError) as e:
            bad += 1
            log.warning("карта клиентов: %s — %s", res.custom_id, e)
            continue
        h = (b.get("md5") or {}).get(res.custom_id) or ""
        _store(url, res.custom_id, got, h, llm.cost(u, MODEL, url) * 0.5, u.get("model") or MODEL)
        ok += 1
    usd = llm.cost(usage, MODEL, url) * 0.5
    llm.account(url, TASK, usd, usage.get("model") or MODEL, usage=usage, batch=True, calls=ok + bad)
    out = {"day": b["day"], "ok": ok, "bad": bad, "usd": round(usd, 4)}
    _save(url, {**st, "batch": None, "last": out})
    log.info("карта клиентов: %d сводок, %d не вышло, $%.3f", ok, bad, usd)
    return out


def slot(now: dt.datetime) -> dt.datetime:
    t = now.astimezone(MSK).replace(hour=SLOT_HOUR, minute=SLOT_MIN, second=0, microsecond=0)
    return t if t <= now.astimezone(MSK) else t - dt.timedelta(days=1)


def tick(url: str, key: str, proxy: str | None, now: dt.datetime | None = None, client=None) -> dict | None:
    """Тик раз в минуту (из serve): досмотреть пачку или, в свой слот раз в сутки, отправить новую."""
    now = now or dt.datetime.now(dt.timezone.utc)
    st = _state(url)
    if st.get("batch"):
        return collect(url, st, client or guard.client(url, key, proxy, TASK))
    s = slot(now)
    if not key or st.get("day") == s.date().isoformat() or now.astimezone(MSK) - s > LATE:
        return None
    if now.timestamp() < float(st.get("retry_at") or 0):
        return None
    return send(url, key, proxy, client=client, state=st, now=now)


def summary(url: str) -> dict[str, Any]:
    """Что с картой — для check и журнала: сводок, когда последняя, последний прогон."""
    with db.session(url, "system", via="claude") as conn:
        r = conn.execute("SELECT count(*) AS n, max(made_at) AS at, sum(usd) AS usd FROM crm.situations").fetchone()
    return {"situations": r["n"], "last": r["at"], "usd_stored": float(r["usd"] or 0), "state": _state(url).get("last")}
