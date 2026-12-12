"""Карта клиентов (dela_0041, karta.py): партнёр по бизнесу, плитки и карточка, рабочие встречи партнёру, «общая
ситуация» ночной пачкой Sonnet.

Имена и суммы выдуманные: репозиторий публичный.
"""

from __future__ import annotations

import datetime as dt
import json
from types import SimpleNamespace as NS

import psycopg
import pytest

from pravka_dela import karta, store
from pravka_dela import db as dela_db
from pravka_dela.meetings import MSK
from test_dela_crm import deal, ops, team  # noqa: F401  (фикстура и помощники)
from test_dela_schema import as_, dela, project, task  # noqa: F401


def partner(url, user="natasha", on=True):
    with dela_db.session(url, "system", "test") as c:
        c.execute("UPDATE crm.users SET partner = %s WHERE id = %s", (on, user))


def meeting(url, ref, pid, at, minutes=40, chars=1000, sphere="work", **kw):
    with dela_db.session(url, "sasha", "svc:test") as c:
        return c.execute(
            "INSERT INTO crm.meetings (ref, started_at, duration_min, owner_id, sphere, project_id, title, summary, agreements, chars_n, "
            "archived_at) VALUES (%s, %s, %s, 'sasha', %s, %s, %s, %s, %s, %s, %s) RETURNING id",
            (ref, at, minutes, sphere, pid, kw.get("title", "Встреча " + ref), kw.get("summary", "итог " + ref),
             json.dumps(kw.get("agreements", []), ensure_ascii=False), chars, kw.get("archived_at"))).fetchone()["id"]


def ago(days: float) -> dt.datetime:
    return dt.datetime.now(dt.timezone.utc) - dt.timedelta(days=days)


@pytest.fixture()
def client(team):
    """Клиент «Сигма» с живой сделкой, нашими делами и «ждём», двумя рабочими встречами (одна — с двойником короче),
    домашней и убранной встречей; рядом — клиент без жизни и личный проект."""
    url = team["url"]
    p = project(url, "sasha", "Сигма")
    d = deal(url, "sasha", p, "Сигма: модель", stage="active")
    task(url, "sasha", "Сигма: прислать модель", project_id=p, deal_id=d["id"], due_date=dt.date.today() - dt.timedelta(days=2))
    task(url, "sasha", "Сигма: цифры за квартал", project_id=p, ball="waiting", person_id=team["alena"])
    meeting(url, "s1", p, ago(1), chars=9000, summary="Обсудили модель и сроки", agreements=["Модель — к пятнице"])
    meeting(url, "s1z", p, ago(1) + dt.timedelta(minutes=2), chars=2000, summary="двойник короче")
    meeting(url, "s2", p, ago(20), summary="Первая встреча")
    meeting(url, "s3", p, ago(3), sphere="home", summary="личное — не показывать")
    meeting(url, "s4", p, ago(4), summary="убранная", archived_at=ago(0))
    quiet = project(url, "sasha", "Тихий клиент")  # ни сделки, ни дел, ни встреч — не на карте
    project(url, "sasha", "Дом", kind="personal", sphere="home")
    return {**team, "p": p, "deal": d, "quiet": quiet}


def test_partner_flag_only_owner_command(team):
    url = team["url"]
    with pytest.raises(psycopg.errors.RaiseException, match="партнёрство меняет только владелец"):
        with as_(url, "natasha") as c:
            c.execute("UPDATE crm.users SET partner = true WHERE id = 'natasha'")
    partner(url)
    with dela_db.session(url, "system", "test") as c:
        ok = {r["id"]: r["p"] for r in c.execute("SELECT id, crm.is_partner(id) AS p FROM crm.users").fetchall()}
    assert ok["sasha"] and ok["natasha"] and not ok["alena"] and not ok["marianna"]
    # Флаг без всех клиентов и денег не действует: партнёр — тот, кто и так видит всех клиентов и деньги.
    with dela_db.session(url, "system", "test") as c:
        c.execute("UPDATE crm.users SET sees_money = false WHERE id = 'natasha'")
        assert not c.execute("SELECT crm.is_partner('natasha') AS p").fetchone()["p"]


def test_map_for_owner_and_partner_only(client):
    url = client["url"]
    for who in ("natasha", "alena", "marianna"):  # партнёр без флага — тоже нет
        with pytest.raises(store.OpError, match="только владельцу и партнёрам"):
            store.view(url, who, "karta")
        with pytest.raises(store.OpError):
            store.view(url, who, "karta_client", project_id=str(client["p"]))
    partner(url)
    for who in ("sasha", "natasha"):
        v = store.view(url, who, "karta")
        names = [t["name"] for t in v["clients"]]
        assert names == ["Сигма"], (who, names)  # тихий клиент и личный проект — не на карте
        t = v["clients"][0]
        assert [d["name"] for d in t["deals"]] == ["Сигма: модель"]
        assert t["ours"]["n"] == 1 and t["ours"]["overdue"] == 1 and t["waiting"]["n"] == 1
        assert [m["title"] for m in t["meetings"]] == ["Встреча s1", "Встреча s2"]  # без двойника, домашней и убранной
        assert v["money"] is True and t["money"]["invoiced_n"] == 0 and t["situation"] is None
    # Рабочие встречи — партнёру только функцией: сама таблица встреч ей по-прежнему пуста.
    with as_(url, "natasha") as c:
        assert c.execute("SELECT count(*) AS n FROM crm.meetings").fetchone()["n"] == 0
    with as_(url, "alena") as c:
        assert c.execute("SELECT count(*) AS n FROM crm.partner_meetings(%s, 10)", (client["p"],)).fetchone()["n"] == 0


def test_partner_same_map_as_owner(client):
    """Клиент, у которого свежее только в пунктах дайджеста (они всегда private), — на карте и у партнёра (dela_0042):
    живость и свежесть считают функции мимо RLS, а сами пункты партнёру по-прежнему закрыты."""
    url = client["url"]
    partner(url)
    old = project(url, "sasha", "Давний клиент")
    with dela_db.session(url, "system", "test") as c:
        c.execute("INSERT INTO crm.interactions (at, kind, summary, project_id, person_ids, source, owner_id, private) VALUES "
                  "(now() - interval '3 days', 'telegram', 'клиент прислал договор', %s, '{}', 'digest', 'sasha', true),"
                  "(now() - interval '100 days', 'telegram', 'давняя переписка', %s, '{}', 'digest', 'sasha', true)",
                  (client["quiet"], old))
    fresh = {}
    for who in ("sasha", "natasha"):
        v = store.view(url, who, "karta")
        assert [t["name"] for t in v["clients"]] == ["Сигма", "Тихий клиент"], who  # давний — не на карте
        fresh[who] = v["clients"][1]["fresh"]
    assert fresh["sasha"] == fresh["natasha"] and dt.datetime.fromisoformat(fresh["natasha"]) < ago(2.9)
    with as_(url, "natasha") as c:
        assert c.execute("SELECT count(*) AS n FROM crm.interactions WHERE project_id = %s",
                         (client["quiet"],)).fetchone()["n"] == 0
    with as_(url, "alena") as c:  # не партнёр — функции молчат
        r = c.execute("SELECT crm.karta_live(%s, 45) AS l, crm.karta_fresh(%s) AS f",
                      (client["p"], client["p"])).fetchone()
        assert r["l"] is False and r["f"] is None


def test_card_invoice_and_paid(client):
    url = client["url"]
    partner(url)
    card = store.view(url, "natasha", "karta_client", project_id=str(client["p"]))
    assert card["project"]["name"] == "Сигма" and card["money"] is True
    assert [t["title"] for t in card["ours"]] == ["Сигма: прислать модель"]
    assert [t["title"] for t in card["waiting"]] == ["Сигма: цифры за квартал"]
    assert [m["summary"] for m in card["meetings"]] == ["Обсудили модель и сроки", "Первая встреча"]
    assert card["meetings"][0]["agreements"] == ["Модель — к пятнице"]
    # Партнёр выставляет счёт с карточки — он ложится в сделку; «Оплачен» — датой.
    today = card["today"]
    old = (dt.date.fromisoformat(str(today)) - dt.timedelta(days=20)).isoformat()
    r = ops(url, "natasha", {"op": "payment.create", "data": {"deal_id": client["deal"]["id"], "kind": "stage", "amount_kop": 12000000,
                                                              "invoiced_on": old, "title": "этап 1"}},
            {"op": "payment.create", "data": {"deal_id": client["deal"]["id"], "kind": "stage", "amount_kop": 5000000,
                                              "invoiced_on": str(today)}})
    assert all(x["ok"] for x in r), r
    s = store.view(url, "natasha", "karta_client", project_id=str(client["p"]))["money_sum"]
    assert (s["invoiced_kop"], s["invoiced_n"], s["late_n"]) == (17000000, 2, 1)  # без срока — 14 дней со счёта
    r = ops(url, "natasha", {"op": "payment.set", "id": r[0]["row"]["id"], "set": {"paid_on": str(today)}})
    assert r[0]["ok"], r
    s = store.view(url, "sasha", "karta", )["clients"][0]["money"]
    assert (s["invoiced_kop"], s["late_n"]) == (5000000, 0) and s["paid_last"]["kop"] == 12000000


def test_facts_skip_family_and_insights(client):
    url = client["url"]
    with dela_db.session(url, "system", "test") as c:
        fam = c.execute("INSERT INTO crm.people (name, owner_id) VALUES ('Родственница', 'sasha') RETURNING id").fetchone()["id"]
        c.execute("UPDATE crm.users SET person_id = %s, family = true WHERE id = 'marianna'", (fam,))
        c.execute("INSERT INTO crm.interactions (at, kind, summary, project_id, person_ids, source, owner_id, private) VALUES "
                  "(now() - interval '1 day', 'telegram', 'Telegram, пт 11.12, 15:00 · ночь: клиент прислал выписку', %s, '{}', 'digest', 'sasha', true),"
                  "(now() - interval '1 day', 'telegram', 'семейное про ужин', %s, %s, 'digest', 'sasha', true)",
                  (client["p"], client["p"], [fam]))
    f = karta.facts(url, client["p"])
    assert "КЛИЕНТ: Сигма" in f and "Сигма: прислать модель" in f and "просрочено" in f and "Сигма: цифры за квартал" in f
    assert "Обсудили модель и сроки" in f and "Модель — к пятнице" in f and "двойник короче" not in f
    assert "личное — не показывать" not in f and "убранная" not in f
    assert "клиент прислал выписку" in f and "Telegram, пт" not in f  # шапка сводки дайджеста срезана
    assert "семейное" not in f
    assert str(dt.date.today().year) not in f.split("\n")[0]


class FakeBatches:
    def __init__(self, answers: dict):
        self.answers, self.sent, self.status = answers, [], "in_progress"
        self.usage = NS(input_tokens=4000, output_tokens=200, cache_creation_input_tokens=0, cache_read_input_tokens=0,
                        cache_creation=None)

    def create(self, requests):
        self.sent.append(requests)
        return NS(id=f"msgbatch_{len(self.sent)}")

    def retrieve(self, bid):
        return NS(processing_status=self.status)

    def cancel(self, bid):
        self.status = "canceled"

    def results(self, bid):
        for r in self.sent[-1]:
            a = self.answers.get(r["custom_id"])
            if a is None:
                yield NS(custom_id=r["custom_id"], result=NS(type="errored"))
                continue
            msg = NS(content=[NS(type="text", text=json.dumps(a, ensure_ascii=False))], usage=self.usage,
                     model="claude-sonnet-5-5", stop_reason="end_turn")
            yield NS(custom_id=r["custom_id"], result=NS(type="succeeded", message=msg))


def test_night_batch_only_changed_clients(client):
    url = client["url"]
    partner(url)
    pid = str(client["p"])
    b = FakeBatches({pid: {"text": "  Модель — у нас, просрочена на два дня.\nЦифры ждём от юриста. ", "pulse": "moving"}})
    cl = NS(messages=NS(batches=b))
    at = karta.slot(dt.datetime.now(MSK))
    assert (at.hour, at.minute) == (5, 30)
    assert karta.tick(url, "key", None, at - dt.timedelta(minutes=1), cl) is None and not b.sent  # до слота — тишина
    out = karta.tick(url, "key", None, at, cl)
    assert out and out["sent"] == 1 and len(b.sent) == 1
    p = b.sent[0][0]["params"]
    assert p["model"] == "claude-sonnet-5-5" and p["thinking"] == {"type": "between_tools"}
    assert p["output_config"]["effort"] == "low" and p["output_config"]["format"]["schema"]["properties"]["pulse"]["enum"] == ["moving", "waiting", "stuck"]
    assert karta.tick(url, "key", None, at, cl) is None  # пачка в работе
    b.status = "ended"
    got = karta.tick(url, "key", None, at, cl)
    assert got["ok"] == 1 and got["bad"] == 0
    s = store.view(url, "natasha", "karta")["clients"][0]["situation"]
    assert s["text"] == "Модель — у нас, просрочена на два дня. Цифры ждём от юриста." and s["pulse"] == "moving"
    # Траты — в книге Дел, пачкой со скидкой.
    with dela_db.session(url, "system", "test") as c:
        row = c.execute("SELECT * FROM crm.claude_spend WHERE service = 'dela' AND task = 'karta'").fetchone()
    assert row and row["batch_calls"] == 1 and float(row["usd"]) == round((4000 * 2 + 200 * 10) / 1e6 / 2, 6)
    # Назавтра вход не менялся — пачка не уходит; поменялся — уходит одна.
    nxt = at + dt.timedelta(days=1)
    assert karta.tick(url, "key", None, nxt, cl) == {"sent": 0} and len(b.sent) == 1
    task(url, "natasha", "Сигма: новое дело", project_id=client["p"])
    out = karta.tick(url, "key", None, nxt + dt.timedelta(days=1), cl)
    assert out["sent"] == 1 and [r["custom_id"] for r in b.sent[-1]] == [pid]
    # Команде таблица сводок пуста.
    with as_(url, "alena") as c:
        assert c.execute("SELECT count(*) AS n FROM crm.situations").fetchone()["n"] == 0
