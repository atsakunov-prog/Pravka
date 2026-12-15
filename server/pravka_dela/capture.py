"""Захват — «сказал → легло → вернётся» (шаг 0 петли этапа 4, 15.10.2026).

Владелец 15.10.2026: «Приоритет номер один в петле — захват за три секунды, которому я доверяю. Сегодня я хотел
„напомни в 12 в Контуре отправить счёт“ и не знал, куда: в календарь нельзя — Засечка примет за встречу; в Дела —
утонет среди остального. Сказал Алисе. Значит, у нас этого нет, даже если технически есть». Договор (loop\\README.md,
шаг 0): одна точка входа — Саша не выбирает, куда класть; система раскладывает в корзину («Сейчас», «Сегодня»,
напоминание, «потом», заметка, идея, сделано) и за секунду подтверждает одной строкой, куда легло и когда вернётся;
не угадала — поправка одним касанием.

Одна дверь — сервер: «сказать», «Д», «З» и строка веба шлют фразу одной операцией capture.say (обычная очередь
/api/ops: op_id, без связи — ждёт в очереди телефона). Здесь:
- rule — правило ($0, миллисекунды): одна мысль формы «напомни …», «когда приеду …», «идея …», «Иван сказал …»,
  «заметка по X: …», «позвонил Ольге», «Иван прислал сверку», «… на неделе», «сегодня …», голое «купить магний». Не
  узнало — молчит (None), и фраза уходит модели;
- модель — тот же разбор надиктовки (Свод prompt.raznoska) с блоком КОРЗИНЫ (with_capture) в фоне на сервере (tick),
  итог — видом capture?ref. Корзину по полям ответа выбирает код (from_model), не модель; правило сильнее модели;
- apply — корзина в операции Дел (дело, напоминание kind 'remind', «потом» back_on, заметка в хронологию, идея
  crm.ideas, сделанное task.did); line и chips — строка подтверждения и до трёх кнопок поправки; move — поправка
  одним касанием (capture.move): «Это дело», «Время ▾», «Сегодня», «В «Сейчас»», «Потом», «Идея», «Заметка»,
  «Не закрывать», «Отменить».
Телефон и веб только рисуют строку и кнопки, которые отдал сервер («одна правда — сервер», правило 14).

Почему операция, а не свой путь /api/capture: закрытый список путей посредника на Aeza пропускает api/ops и
api/view/<имя>, новый путь снаружи был бы 404 (правка nginx — только скриптом владельца).
"""

from __future__ import annotations

import calendar
import datetime as dt
import json
import logging
import re
import threading
import time
import uuid
from pathlib import Path

from psycopg.types.json import Jsonb

from . import db, guard, llm, people, remind, when

log = logging.getLogger("dela.capture")

MSK = remind.MSK
MAX_INPUT = 4000
RULE_WORDS_MAX = 25        # длиннее — не «одна мысль», правило молчит
BARE_WORDS_MAX = 12        # голое дело («купить магний») — не длиннее
UNDO_MIN = 10              # «Отменить» в пилюле и меню «Д» — 10 минут, дальше — в самом деле
DEFAULT_EVENING = (19, 0)  # «напомни …» без времени — сегодня 19:00
LATE_HOUR = 18             # после 18:00 — завтра 9:00
MORNING = (9, 0)
WAKE = threading.Event()   # capture.say с ждущей наговоркой будит фоновый разбор (__main__.capture_loop)
SYNC_GRACE_MIN = 5         # наговорку строки веба (say_now) фоновый цикл не трогает 5 минут — её разбирает сам запрос
REF_PREFIX = "capture:"
ROUTE = "capture"
CAPTURE_KEY = "prompt.raznoska_capture"
PROMPTS = Path(__file__).resolve().parents[1] / "contract" / "prompts"

WD_ACC = ["понедельник", "вторник", "среду", "четверг", "пятницу", "субботу", "воскресенье"]
WD_SHORT = ["пн", "вт", "ср", "чт", "пт", "сб", "вс"]
MONTHS_GEN = ["января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября",
              "ноября", "декабря"]
MONTHS_LOC = ["январе", "феврале", "марте", "апреле", "мае", "июне", "июле", "августе", "сентябре", "октябре",
              "ноябре", "декабре"]


class CaptureError(Exception):
    """Захват не сложился — словами для человека."""


# ── Время и дни словами ─────────────────────────────────────────────────


def _hm(at: dt.datetime) -> str:
    return f"{at.hour}:{at.minute:02d}"


def _v(day: dt.date) -> str:
    return "во" if day.weekday() == 1 else "в"


def when_say(at: dt.datetime, now: dt.datetime) -> str:
    """Миг напоминания словами: «сегодня в 12:00», «завтра в 9:00», «во вторник 20.10 в 9:00», «23 октября в 9:00».
    День недели — с датой (проверка 16.10.2026: «напомни 20 октября …» давало «во вторник в 9:00» — какой вторник?)."""
    at = at.astimezone(MSK)
    today = now.astimezone(MSK).date()
    n = (at.date() - today).days
    if n == 0:
        return f"сегодня в {_hm(at)}"
    if n == 1:
        return f"завтра в {_hm(at)}"
    if n == 2:
        return f"послезавтра в {_hm(at)}"
    if 2 < n <= 6:
        return f"{_v(at.date())} {WD_ACC[at.weekday()]} {_ddmm(at.date(), today)} в {_hm(at)}"
    if n < 0:
        return f"{at.day} {MONTHS_GEN[at.month - 1]} в {_hm(at)}" if n < -1 else f"вчера в {_hm(at)}"
    return f"{at.day} {MONTHS_GEN[at.month - 1]} в {_hm(at)}"


def _ddmm(d: dt.date, today: dt.date) -> str:
    return d.strftime("%d.%m") + ("" if d.year == today.year else d.strftime(".%y"))


def day_on(d: dt.date, today: dt.date) -> str:
    """«На …»: «На сегодня», «На завтра», «На пятницу 16.10», «На 23 октября»."""
    n = (d - today).days
    if n == 0:
        return "На сегодня"
    if n == 1:
        return "На завтра"
    if n == 2:
        return "На послезавтра"
    if 2 < n < 14:
        return f"На {WD_ACC[d.weekday()]} {_ddmm(d, today)}"
    return f"На {d.day} {MONTHS_GEN[d.month - 1]}" + ("" if d.year == today.year else f" {d.year}")


def back_say(d: dt.date, today: dt.date) -> str:
    """Когда вернётся «потом»: «верну в пятницу 16.10», «верну в понедельник 19.10», «верну 11 января»."""
    n = (d - today).days
    if n <= 0:
        return "верну сегодня"
    if n < 14:  # и завтра — днём недели с датой: «верну в пятницу 16.10» читается без счёта
        return f"верну {_v(d)} {WD_ACC[d.weekday()]} {_ddmm(d, today)}"
    return f"верну {d.day} {MONTHS_GEN[d.month - 1]}" + ("" if d.year == today.year else f" {d.year}")


def back_chip(d: dt.date, today: dt.date) -> str:
    """Метка дела «потом» в списках: «↩ пт 16.10»."""
    return f"↩ {WD_SHORT[d.weekday()]} {_ddmm(d, today)}"


# ── «Потом»: день возврата правилом (spec-0 §2.3.1) ───────────────────────


def _workday(d: dt.date) -> dt.date:
    return d + dt.timedelta(days=(7 - d.weekday()) % 7) if d.weekday() >= 5 else d


def next_workday(today: dt.date) -> dt.date:
    return _workday(today + dt.timedelta(days=1))


def next_monday(today: dt.date) -> dt.date:
    return today + dt.timedelta(days=7 - today.weekday())


BACK_SOON = ("потом", "позже", "когда-нибудь", "когда нибудь", "не срочно", "на следующей неделе", "на след неделе")
BACK_WEEK = ("на неделе", "на этой неделе")


def default_back(today: dt.date, said: str = "") -> dt.date:
    """День возврата дела «потом» по сказанному. Ничего — следующий рабочий день; «на неделе» — середина недели или
    следующий понедельник; «потом», «на следующей неделе» — понедельник; «через месяц» — +месяц (рабочий день);
    «в январе» — первый рабочий день месяца (у января — после каникул)."""
    s = " ".join(str(said or "").lower().replace("ё", "е").split())
    if not s:
        return next_workday(today)
    if s in BACK_WEEK:
        wd = today.weekday()
        return today + dt.timedelta(days=2 - wd) if wd <= 1 else today + dt.timedelta(days=1) if wd <= 3 else next_monday(today)
    if s in BACK_SOON:
        return next_monday(today)
    if s == "через месяц":
        y, m = (today.year + (today.month == 12), today.month % 12 + 1)
        return _workday(dt.date(y, m, min(today.day, calendar.monthrange(y, m)[1])))
    m = re.fullmatch(r"в (\S+)", s)
    if m and m.group(1) in MONTHS_LOC:
        month = MONTHS_LOC.index(m.group(1)) + 1
        if month == today.month:
            return next_workday(today)
        year = today.year + (month < today.month)
        return _workday(dt.date(year, 1, 9)) if month == 1 else _workday(dt.date(year, month, 1))
    return next_workday(today)


# ── Имена в падежах (для строк: «у Ивана Тестова», «с Иваном Тестовым») ────────

_HUSH = "гкхжшщч"


def _gender(name: str) -> str:
    ws = people.words(name)
    for w in ws:
        g = people.name_gender(w)
        if g:
            return g
    for w in ws:
        if re.search(r"(ова|ева|ина|ына|ская|цкая)$", w):
            return "f"
    last = ws[0] if ws else ""
    return "f" if last.endswith(("а", "я")) and not people.name_gender(last) == "m" else "m"


def _gen_word(w: str, g: str) -> str:
    lw = w.lower()
    if len(lw) < 2 or not re.fullmatch(r"[а-яё-]+", lw):
        return w
    if g == "f":
        if lw.endswith(("ова", "ева", "ина", "ына")):
            return w[:-1] + "ой"
        if lw.endswith(("ская", "цкая")):
            return w[:-2] + "ой"
        if lw.endswith("ия") or lw.endswith("я"):
            return w[:-1] + "и"
        if lw.endswith("а"):
            return w[:-1] + ("и" if lw[-2] in _HUSH else "ы")
        return w
    if lw.endswith(("ский", "цкий")):
        return w[:-2] + "ого"
    if lw.endswith(("й", "ь")):
        return w[:-1] + "я"
    if lw.endswith("а"):
        return w[:-1] + ("и" if lw[-2] in _HUSH else "ы")
    if lw.endswith("я"):
        return w[:-1] + "и"
    if lw[-1] in "бвгджзклмнпрстфхцчшщ":
        return w + "а"
    return w


def _ins_word(w: str, g: str) -> str:
    lw = w.lower()
    if len(lw) < 2 or not re.fullmatch(r"[а-яё-]+", lw):
        return w
    if g == "f":
        if lw.endswith(("ова", "ева", "ина", "ына")):
            return w[:-1] + "ой"
        if lw.endswith(("ская", "цкая")):
            return w[:-2] + "ой"
        if lw.endswith("ия"):
            return w[:-1] + "ей"
        if lw.endswith("я"):
            return w[:-1] + "ей"
        if lw.endswith("а"):
            return w[:-1] + ("ей" if lw[-2] in "жшщчц" else "ой")
        return w
    if lw.endswith(("ский", "цкий")):
        return w[:-2] + "им"
    if lw.endswith(("ов", "ев", "ин", "ын")):
        return w + "ым"
    if lw.endswith("ий"):
        return w[:-1] + "ем"
    if lw.endswith(("й", "ь")):
        return w[:-1] + "ем"
    if lw.endswith("а"):
        return w[:-1] + ("ей" if lw[-2] in "жшщчц" else "ой")
    if lw.endswith("я"):
        return w[:-1] + "ей"
    if lw[-1] in "жшщчц":
        return w + "ем"
    if lw[-1] in "бвгдзклмнпрстфх":
        return w + "ом"
    return w


def genitive(name: str) -> str:
    """«Иван Тестов» → «Ивана Тестова», «Ольга Тестова» → «Ольги Тестовой». Непонятное — как есть."""
    g = _gender(name)
    return " ".join(_gen_word(w, g) for w in str(name or "").split())


def instrumental(name: str) -> str:
    """«Иван Тестов» → «Иваном Тестовым»."""
    g = _gender(name)
    return " ".join(_ins_word(w, g) for w in str(name or "").split())


# ── Слова фразы ─────────────────────────────────────────────────────────

_EDGE = ",.;:!?«»\"()…“”'"


def _n(w: str) -> str:
    return w.lower().replace("ё", "е")


def tokens(text: str) -> list[dict]:
    """Слова фразы: как сказано (w), нижним регистром (n) и кончается ли запятой, двоеточием или тире (comma)."""
    out: list[dict] = []
    for raw in str(text or "").split():
        w = raw.strip(_EDGE)
        if not w or w in ("-", "—", "–"):
            if out:
                out[-1]["comma"] = True
            continue
        tail = raw.rstrip("»\")”")
        out.append({"w": w, "n": _n(w), "comma": tail.endswith((",", ":", "—", ";"))})
    return out


def _words_of(tt: list[dict]) -> list[str]:
    return [t["n"] for t in tt]


def _text(tt: list[dict]) -> str:
    """Слова обратно в текст с запятыми, как сказано (заметка, идея): «в январе, но может сдвинуться», а не «в январе но»."""
    return " ".join(t["w"] + ("," if t["comma"] and i < len(tt) - 1 else "") for i, t in enumerate(tt))


# Неопределённая форма: на -ть, -ться, -чь и известные на -ти. Существительные на -ть и -ость — не глаголы.
_TI = frozenset("""идти пойти прийти зайти найти уйти выйти дойти войти сойти обойти пройти перейти подойти отойти
прийти отнести принести занести вынести перенести привезти отвезти увезти вывезти завезти провести вести нести везти
спасти расти""".split())
_NOT_VERB = frozenset("""мать путь сеть часть власть тетрадь печать кровать смерть плоть нить нефть треть четверть
пять шесть девять десять двадцать тридцать память мазь суть ртуть грусть опять пусть хоть чуть ведь будь есть
стать""".split()) - {"стать"}


def is_inf(n: str) -> bool:
    if len(n) < 4 or n in _NOT_VERB or n.endswith("ость"):
        return False
    return n.endswith(("ть", "ться", "тись", "чь", "чься")) or n in _TI


# Глаголы повестки и ожидания первым — не «моё»: «обсудить с…», «спросить…», «жду…» — правилом Пв (повестка, с
# человеком) или моделью.
AGENDA_FIRST = frozenset({"обсудить", "спросить", "поднять", "ждать", "дождаться"})
AGENDA_WITH = {"уточнить": "у", "получить": "от", "узнать": "у"}
# Повестка — правилом Пв (отладка 16.10.2026, запись 19: «не хватает тега, который бы добавлял в повестку… ключевые
# слова: запиши в повестку, не забыть обсудить»). Повестка — дело с ball agenda и человеком (правило 17), новой
# сущности нет: правило только узнаёт слова Саши и называет её словом «повестка».
AGENDA_HEADS = tuple(tuple(x.split()) for x in ("запиши в повестку", "запиши на повестку", "добавь в повестку",
                                                 "поставь в повестку", "занеси в повестку", "внеси в повестку",
                                                 "в повестку", "на повестку"))
AGENDA_MEET = tuple(tuple(x.split()) for x in ("при следующей встрече с", "при встрече с", "когда увижусь с",
                                                "когда увижу"))
AGENDA_VERBS = frozenset({"обсудить", "обговорить", "проговорить", "поговорить", "переговорить", "перетереть",
                          "поднять", "спросить"})
LEAD_FILLER = ("пожалуйста", "надо", "нужно", "мне", "бы", "что", "чтобы", "давай")
PREPS = frozenset({"в", "во", "на", "к", "ко", "до", "с", "со", "у", "по", "о", "об", "за", "из", "от", "для", "при",
                   "около", "про", "без", "через"})
BAD_EDGE = frozenset({"напомни", "напомнить", "мне", "пожалуйста", "сделать", "надо", "нужно", "давай", "поставь",
                      "поставить", "и", "это", "его", "ее", "уже", "срок"})

TRIGGERS = (("не", "дай", "мне", "забыть"), ("не", "дай", "забыть"), ("пни", "меня"), ("поставь", "напоминание"),
            ("напомни",), ("напомнить",), ("напомните",), ("напоминалка",), ("напоминание",))
# «Напомни про оплату аренды» — без глагола: напоминание с названием «Про оплату аренды» (проверка 16.10.2026: форма
# частая, а уходила модели — 5–10 с и платно).
ABOUT = frozenset({"про", "о", "об", "обо"})
# Глагол приезда — как сказать Саше в строке: «когда буду в Москве» → «Напомню, когда будешь в Москве».
ARRIVE_YOU = {"приеду": "приедешь", "приедем": "приедете", "буду": "будешь", "будем": "будете", "доберусь": "доберёшься",
              "доберемся": "доберётесь", "окажусь": "окажешься", "вернусь": "вернёшься", "вернемся": "вернётесь",
              "появлюсь": "появишься", "приду": "придёшь", "придем": "придёте", "зайду": "зайдёшь"}
ARRIVE = frozenset(ARRIVE_YOU)
ARRIVE_PREPS = frozenset({"на", "в", "во", "до", "к", "ко"})
HOME = frozenset({"домой", "дома", "дом", "домах"})
NOW_WORDS = (("в", "сейчас"), ("первым", "делом"), ("в", "первую", "очередь"))
IDEA_HEAD = (("есть", "идея"), ("запиши", "идею"), ("мысль", "на", "будущее"), ("идея", "на", "будущее"), ("идея",))
IDEA_TO = frozenset({"для", "про", "к", "ко", "по"})  # «идея для Ивана: …» — адрес идеи
NOTE_HEAD = ("заметка", "заметку", "запиши", "запомни")
DONE_HEAD = ("сделано", "готово", "сделал", "сделала")
SPEECH = frozenset({"сказал", "сказала", "говорит", "говорил", "говорила", "считает", "думает", "пишет", "написал",
                    "написала", "обещал", "обещала", "просил", "просила", "хочет", "предложил", "предложила",
                    "рассказал", "рассказала", "жалуется", "сообщил", "сообщила", "сказали", "говорят"})
# Глагол — уже смысл: «Иван просил прислать модель» — ждут от меня, «Иван хочет скидку» — его ожидание, «обещал отчёт» —
# жду от него. Правило с ними молчит всегда, корзину выбирает модель (проверка 16.10.2026).
SPEECH_TASK = frozenset({"обещал", "обещала", "просил", "просила", "хочет", "предложил", "предложила"})
_PAST_BASE = ("позвонил", "перезвонил", "написал", "ответил", "отправил", "скинул", "переслал", "передал", "оплатил",
              "заплатил", "поговорил", "отписал", "набрал")
_PAST_REFL = ("созвонил", "встретил")
DID_PAST = frozenset([b + e for b in _PAST_BASE for e in ("", "а", "и")]
                     + [b + e for b in _PAST_REFL for e in ("ся", "ась", "ись")])
SENT_PAST = frozenset([b + e for b in ("прислал", "отправил", "ответил", "подписал", "оплатил", "скинул", "перевел",
                                        "переслал", "вернул") for e in ("", "а", "и")] + ["перевела"])

# «Сказать / передать / напомнить Ивану, что …» (отладка 16.10.2026, записи 6–7; переделка по замечаниям проверяющего,
# eve-review.md, вместо коммитов 565783ca и fedf0ea9). После глагола сообщения, адресата и «что / чтобы» идёт
# содержание — то, что сказать, а не срок дела. Правило искало «когда» и «потом» по краям ВСЕЙ фразы и вырезало день из
# содержания: «сказать Ивану, что Ольга уезжает на следующей неделе» ложилось «Потом: сказать Ивану что Ольга уезжает ·
# верну в понедельник», «передать Ольге, что договор подпишут через неделю» — сроком через неделю, и этих слов в названии
# уже не было. Ветка узкая (проверяющий: первая версия ловила «написать отчёт, чтобы сдать в пятницу» и теряла срок):
# только когда СРАЗУ за глаголом — адресат (человек справочника в дательном или роль: «бухгалтеру»), а «что / чтобы» —
# сразу за ним (между ними — разве что «когда»: «сказать Ивану завтра, что …»). «Написать» и «ответить» — только с
# человеком справочника: «написать отчёт», «ответить на письмо» — обычные дела. «Чтобы» после прямого дополнения
# («передать Ольге документы, чтобы она подписала в пятницу») — цель, а не содержание: правило прежнее, срок и человек
# берутся, как раньше. Дательный впереди («Ивану сказать, что …») — по-прежнему модели.
SAY_TO = frozenset({"сказать", "передать", "напомнить", "написать", "сообщить", "предупредить", "ответить", "объяснить",
                    "рассказать"})
SAY_PERSON_ONLY = frozenset({"написать", "ответить"})
SAY_ACC = frozenset({"предупредить"})   # «предупредить Ивана, что …» — адресат в винительном
CLAUSE = frozenset({"что", "чтобы"})
SELF = frozenset({"мне", "себе", "себя", "меня"})
SAY_VERB_WITHIN = 5   # глагол сообщения — в первых пяти словах после вводных («завтра сказать Ивану …», «надо …»)
SAY_GAP = 6           # между адресатом и «что» — не длиннее «когда» в шесть слов («на следующей неделе в 12»)
DAT_END = ("у", "ю", "е", "и", "ой", "ей")   # Ивану, Игорю, Ольге, Марии, Тестовой
ACC_END = ("а", "я", "у", "ю")               # Ивана, Игоря, Ольгу, Марию
# Роль вместо имени — в дательном («сказать бухгалтеру») и, для «предупредить», в винительном.
SAY_ROLES = frozenset("""бухгалтеру бухгалтерше бухгалтерии юристу юристам директору гендиректору финдиректору финдиру
руководителю начальнику секретарю менеджеру помощнику помощнице ассистенту водителю курьеру нотариусу врачу клиенту
клиентам партнеру партнерам подрядчику поставщику арендодателю команде коллегам всем маме папе жене мужу сыну дочке
дочери брату сестре бабушке дедушке няне учителю учительнице тренеру""".split())
SAY_ROLES_ACC = frozenset("""бухгалтера бухгалтершу бухгалтерию юриста юристов директора гендиректора финдиректора
руководителя начальника секретаря менеджера помощника помощницу ассистента водителя курьера нотариуса врача клиента
клиентов партнера партнеров подрядчика поставщика арендодателя команду коллег всех маму папу жену мужа сына дочку дочь
брата сестру бабушку дедушку няню учителя учительницу тренера""".split())
# Иной день внутри «что …» — по вопросу 2 Саши (16.10.2026, ответ «а»): не позже дня, когда вернулось бы «потом», — дело
# на сегодня (успеть сказать до него), позже — «потом», как было; слова остаются в названии. «До / к <день>» внутри
# «что / чтобы …» — срок дела (проверяющий: «оставлять сроком»). Голый час без дня («в 3 экземплярах») — не день.
SAY_DAY_WORD = re.compile(r"сегодня|завтра|недел|понедельник|вторник|сред[уаеы]|четверг|пятниц|суббот|воскресен|выходн|"
                          r"\b(?:пн|вт|ср|чт|пт|сб|вс)\b|"
                          r"конц[уае]|через|январ|феврал|март|апрел|ма[йяе]|июн|июл|август|сентябр|октябр|ноябр|декабр|"
                          r"\d{1,2}[./]\d{1,2}|\d{4}-\d{2}-\d{2}")
DEADLINE_PREPS = frozenset({"до", "к", "ко"})
# Кто во фразе говорит («Иван сказал, что …») — его заметку отсев «содержание дела» не режет никогда (проверяющий:
# «Иван сказал, что бюджет утвердят в январе — передать Ольге» — заметка у Ивана настоящая).
SAID_BY = (SPEECH - SPEECH_TASK) | frozenset({"передал", "передала", "передали", "ответил", "ответила", "ответили",
                                               "предупредил", "предупредила", "объяснил", "объяснила", "сообщили",
                                               "написали", "рассказали", "говорили"})


# Вложенность (правило 27; поезд 16.10.2026 — вагоны 2 и 4 вместе): «вынь / вынуть … из …», «вложи / положи / переложи
# … в …», «для этого …», «до этого …», «внутри / внутрь дела (этого, него, #N, «…»)», «это шаг к …», «к делу про / о …
# (или «…»)», «для дела про …», «в рамках дела / этого», «это часть того / этого дела» — правка существующего дела или
# дело внутри дела, а не новое дело в куче («Вынуть это из сверки» делом «потом») и не заметка. Правило с ними молчит:
# строка веба отдаёт их Claude (ask.run: into у changes и create — строкой, с 16.10.2026), «Д» — модели. Повелительное «вложи / положи / вынь»
# — команда всегда; неопределённое «вынуть / вложить / переложить / засунуть» — только с «из / в / внутрь» дальше (иначе
# «вынуть» — обычное дело). Одиночные «внутри», «в рамках», «к делу», «для дела», «часть того» — не вложенность:
# «проверить, что внутри коробки», «в рамках проекта Ромашка отправить КП», «купить бумагу для дела», «приступить к делу
# завтра», «часть того счёта оплатить» правило берёт как обычно (проверка вагона 4: иначе они шли платной модели за
# 3–13 с вместо 0,1 с). Родитель по названию голосом — вагон B (train\logic\PLAN.md §2).
#
# Вагон B (16.10.2026, тяжёлая полоса, правка 06; train\logic\PLAN.md §2.1): признаки «дело внутри названного дела»
# голосом — «для X сначала …», «сначала a, потом b», «это часть X», «внутри X: a, b» — правило тоже не берёт: модель
# отметит inside, родителя по словам найдёт сервер (nest.resolve). Одиночные «в рамках проекта», «для Пети» —
# по-прежнему правилом (плоско), а если у хвоста «для / к / по / в рамках X» есть уверенное дело — кнопка «В «X»».
_NEST_OBJ = r"(?:дела|этого|этому|него|нее|них|#\d+)"
NEST_SAID = re.compile(
    r"(?:^|[\s,.:;!(«\"])(?:"
    r"(?:(?:вынь|выньте|вложи|вложите|положи|положите|переложи|переложите|засунь|засуньте)"
    r"|(?:вынуть|вложить|переложить|засунуть)(?=.*\s(?:из|в|во|внутрь)\s)"
    r"|для\s+этого|до\s+этого|шаг\w*\s+к"
    r"|внутр[иь]\s+" + _NEST_OBJ + r"|в\s+рамках\s+(?:дела|этого)"
    r"|(?:к\s+делу|для\s+дела)\s+(?:про|о|об|#\d+)"
    r"|часть\s+(?:(?:того|этого)\s+дела|дела\s+(?:про|о|об))"
    r"|для\s+\S.*?\s+сначала|сначала\s+\S.*?\s+потом|это\s+част[ьи]"
    r")(?=$|[\s,.:;!)»\"])"
    r"|(?:внутр[иь]|к\s+делу|для\s+дела|часть\s+(?:(?:того|этого)\s+)?дела)\s*[«\"]"
    r"|внутр[иь]\s+[^:«\"]{2,80}:"
    r")")

# Правка УЖЕ заведённого дела словами вложенности (вагон B, PLAN §2.1 и §1.4 п. 7): «вынь звонок в банк из сверки»,
# «положи звонок в банк в дело про сверку», «переложи …», «это шаг к закрытию сделки с Альфой» — не новое дело. Из «Д»,
# «сказать» и «З» такая фраза идёт строкой Claude (ask.run со scope «Сегодня» — там видны все открытые дела), а не
# моделью захвата: та знает только новые дела. Повелительное «вынь / вложи / положи / переложи / засунь» — команда
# всегда (как в NEST_SAID). Неопределённое «вынуть … из», «вложить / переложить / засунуть / положить … в» — только
# когда куда (откуда) — дело: «в дело …», «в «…»», «из дела …», «внутрь» или то, что nest.rank узнаёт среди открытых
# дел. «Положить ключи в сейф», «вложить деньги в фонд» — обычные дела (правило, иначе модель захвата). Первым словом
# после вводных («надо», «пожалуйста»); «это шаг к …», «это часть …» — тоже правка.
EDIT_HEAD = frozenset({"вынь", "выньте", "вложи", "вложите", "положи", "положите", "переложи", "переложите", "засунь",
                       "засуньте"})
EDIT_INF = {"вынуть": ("из",), "вложить": ("в", "во"), "переложить": ("в", "во"), "засунуть": ("в", "во"),
            "положить": ("в", "во")}
EDIT_LEAD = frozenset({"надо", "нужно", "пожалуйста", "давай", "мне", "бы", "это", "его", "ее", "их"})
_INTO_TASK = re.compile(r"\s(?:в|во|из)\s+(?:дел[оауе]\b|[«\"]|#\d)")


def edit_said(text: str, conn=None, user: str | None = None) -> bool:
    """Фраза — правка существующего дела словами вложенности (EDIT_HEAD, EDIT_INF, «это шаг к …»): из «Д», «сказать»
    и «З» её разбирает строка Claude (`_edit_by_ask`), правило захвата молчит. conn и user — для «… в Y»: узнаёт ли
    nest.rank Y среди открытых дел; без них — только явное «в дело / в «…» / внутрь»."""
    s = _n(" ".join(str(text or "").split()))
    tt = tokens(s)
    i = 0
    while i < len(tt) and tt[i]["n"] in EDIT_LEAD - {"это"}:
        i += 1
    if i + 2 < len(tt) and tt[i]["n"] == "это" and (tt[i + 1]["n"].startswith("шаг") and tt[i + 2]["n"] in ("к", "ко")
                                                    or tt[i + 1]["n"] in ("часть", "части")):
        return True
    while i < len(tt) and tt[i]["n"] in EDIT_LEAD:
        i += 1
    if i >= len(tt):
        return False
    w, rest = tt[i]["n"], [t["n"] for t in tt[i + 1:]]
    if w in EDIT_HEAD:
        return True
    preps = EDIT_INF.get(w)
    if not preps or len(rest) < 2:
        return False
    if (w != "вынуть" and "внутрь" in rest) or _INTO_TASK.search(" " + s + " "):
        return True
    cut = max((k for k, x in enumerate(rest) if x in preps), default=None)
    if cut is None or cut + 1 >= len(rest) or conn is None or user is None:
        return False
    from . import nest

    return bool(nest.rank(conn, user, " ".join(rest[cut + 1:]))["cands"])


def nest_said(text: str) -> bool:
    """Фраза про вложенность (NEST_SAID): правилу захвата её не брать."""
    return bool(NEST_SAID.search(_n(" ".join(str(text or "").split()))))


def one_thought(text: str) -> bool:
    """Одна мысль: одно предложение без «;», «а потом», двух глаголов и вопроса, не длиннее RULE_WORDS_MAX слов."""
    s = " ".join(str(text or "").split()).rstrip(".!")
    if not s or len(s.split()) > RULE_WORDS_MAX:
        return False
    if re.search(r"[;?\n]", s) or re.search(r"(?<!\d)[.!](?!\d)", s):
        return False
    low = _n(s)
    if re.search(r"(?:^|[\s,])(?:а потом|и потом|а еще|и еще|а также|плюс ко всему)(?:$|[\s,])", low):
        return False
    tt = tokens(s)
    # Слова «напомнить», «не дай забыть» — не глагол дела (проверка 16.10.2026: «не дай мне забыть купить подарок Ольге»
    # считалось двумя мыслями, и правило его не узнавало никогда).
    trig = _find_trigger(tt)
    skip = set(range(*trig)) if trig else set()
    # «не забыть обсудить …», «не забыть купить …» — «забыть» после «не» не глагол дела (_strip_lead его и снимает; до
    # мелочей 16.10.2026 такая фраза считалась двумя мыслями и всегда уходила модели).
    verbs = [i for i, t in enumerate(tt) if i not in skip and is_inf(t["n"])
             and not (i > 0 and tt[i - 1]["n"] in ("чтобы", "что"))
             and not (t["n"] == "забыть" and i > 0 and tt[i - 1]["n"] == "не")]
    return len(verbs) <= 1


# ── Справочник одной фразы: люди и клиенты ──────────────────────────────


class Ctx:
    """Что нужно правилу и раскладке на одну фразу: кто говорит, сейчас, люди (одно чтение who_rows), клиенты, места."""

    def __init__(self, conn, user: str, now: dt.datetime):
        self.conn, self.user = conn, user
        self.now = now.astimezone(MSK)
        self.today = self.now.date()
        self._rows = None
        self._projects = None
        self._places = None
        self._digest = None
        self._who: dict[str, dict] = {}
        self._task_client: dict[str, str | None] = {}

    @property
    def rows(self):
        if self._rows is None:
            self._rows = people.who_rows(self.conn)
            self._name_stems = {people.stem(w) for p in self._rows
                                for n in [p["name"], p["short"] or "", *(p["aliases"] or [])] for w in people.words(n)}
        return self._rows

    @property
    def places(self) -> list[str]:
        if self._places is None:
            self._places = remind.places_of(self.conn, self.user)
        return self._places

    def who(self, q: str) -> dict:
        if q not in self._who:
            self._who[q] = people.who(self.conn, q=q, limit=8, rows=self.rows)
        return self._who[q]

    def maybe_name(self, n: str) -> bool:
        """Слово может быть именем: основа есть среди имён справочника или это имя вообще (дёшево, до who)."""
        _ = self.rows
        return len(n) >= 2 and (people.stem(n) in self._name_stems or people.is_first(n))

    def person(self, words: list[str]) -> dict | None:
        """Человек по слову или паре слов: {"person": {id, name, short}} — уверенно; {"twins": [...]} — тёзки (двое и
        больше рядом); None — не человек."""
        if not words or not all(self.maybe_name(w) for w in words[:1]):
            return None
        w = self.who(" ".join(words))
        if w["sure"] and w["best"] and w["best"]["score"] >= people.SURE:
            b = w["best"]
            return {"person": {"id": str(b["id"]), "name": b["name"], "short": b.get("short") or b["name"]}}
        c = [x for x in w["candidates"] if x["score"] >= 0.6]
        close = [x for x in c if c and c[0]["score"] - x["score"] < people.GAP]
        if len(close) >= 2:
            return {"twins": [{"id": str(x["id"]), "name": x["name"], "short": x.get("short") or x["name"],
                               "org": x.get("org")} for x in close[:3]]}
        return None

    def find_person(self, tt: list[dict]) -> tuple[dict | None, int, int]:
        """Первый узнанный человек в словах: (итог, с, по). Пара слов («Ивану Тестову») сильнее одного."""
        for i in range(len(tt)):
            n = tt[i]["n"]
            if not self.maybe_name(n):
                continue
            if i + 1 < len(tt) and not tt[i]["comma"]:
                got = self.person([n, tt[i + 1]["n"]])
                if got and "person" in got:
                    return got, i, i + 2
            got = self.person([n])
            if got:
                return got, i, i + 1
        return None, -1, -1

    @property
    def projects(self) -> list[dict]:
        if self._projects is None:
            self._projects = self.conn.execute(
                "SELECT id, name, aliases, kind FROM crm.projects WHERE archived_at IS NULL ORDER BY name, id").fetchall()
        return self._projects

    def project(self, words: list[str], only: str | None = None) -> dict | None:
        """Клиент или проект по основе слова («Ромашке» = «ООО Ромашка»): ровно один живой — он, иначе None."""
        hit: dict[str, dict] = {}
        for p in self.projects:
            if only and p["kind"] != only:
                continue
            keys = {k for n in [p["name"], *(p["aliases"] or [])] for k in people.words(n)
                    if k not in people.GENERIC and len(k) >= 3}
            if any(people.same(w, k) for w in words if len(w) >= 3 for k in keys):
                hit[str(p["id"])] = p
        return next(iter(hit.values())) if len(hit) == 1 else None

    @property
    def digest(self) -> dict:
        if self._digest is None:
            from . import digest_crm

            self._digest = digest_crm.load(self.conn, self.user)
        return self._digest

    def client_of(self, person_id: str) -> str | None:
        """Единственный клиент человека — одна правда с дайджестом и звонками (digest_crm._person_clients)."""
        from . import digest_crm

        got = digest_crm._person_clients(self.digest, str(person_id))
        return got[0] if len(got) == 1 else None

    def task_client(self, person_id: str) -> str | None:
        """Клиент дела по человеку (`people.task_client`, запись 5): то же, что client_of, плюс единственный клиент его
        открытых дел; семья, команда, владелец — никого. На фразу — один раз на человека."""
        key = str(person_id)
        if key not in self._task_client:
            self._task_client[key] = people.task_client(self.conn, self.user, key, self.digest)
        return self._task_client[key]


# ── Правило ─────────────────────────────────────────────────────────────


def _cap(s: str) -> str:
    s = s.strip()
    return s[:1].upper() + s[1:] if s else s


def _lowfirst(title: str, ctx: Ctx | None = None) -> str:
    """«Что» в строке — с маленькой буквы, если первое слово не имя («Иван: прислать…» и «Ромашке…» — как есть)."""
    t = str(title or "").strip()
    if not t:
        return t
    head = t.split()[0].strip(_EDGE)
    if (re.match(r"^[^:]{1,40}:", t) or (ctx and (ctx.maybe_name(_n(head)) or ctx.project([_n(head)]))) or head.isupper()
            or (head[:1].isupper() and people.is_first(_n(head)))):  # «Иван хочет скидку» — имя с большой и без справочника
        return t
    return t[:1].lower() + t[1:]


def _strip_lead(tt: list[dict]) -> list[dict]:
    """«мне», «надо», «что», «чтобы», «не забыть», «пожалуйста» в начале — не слова дела."""
    while tt:
        if tt[0]["n"] in LEAD_FILLER:
            tt = tt[1:]
        elif len(tt) > 1 and tt[0]["n"] == "не" and tt[1]["n"] in ("забыть", "забудь"):
            tt = tt[2:]
        else:
            break
    return tt


def _verb_start(tt: list[dict]) -> int | None:
    """Где глагол дела: 0 — первым словом; 2–3 — после короткого оборота с предлогом («в Контуре отправить»)."""
    if not tt:
        return None
    if is_inf(tt[0]["n"]):
        return 0
    if tt[0]["n"] in PREPS:
        for k in (2, 3):
            if k < len(tt) and is_inf(tt[k]["n"]) and not any(t["comma"] for t in tt[:k]):
                return k
    return None


def _title(tt: list[dict]) -> str:
    """Название — слова Саши: оборот с предлогом перед глаголом — за глагол («в Контуре отправить счёт» → «Отправить
    счёт в Контуре»), первая буква заглавная."""
    tt = _strip_lead(list(tt))
    k = _verb_start(tt)
    if k:
        tt = tt[k:] + tt[:k]
    return _cap(" ".join(t["w"] for t in tt))


def _addressee(tt: list[dict], i: int, verb: str, ctx: Ctx) -> tuple[int, str | None] | None:
    """Адресат сразу за глаголом сообщения: (где кончается, id человека или None — роль или тёзки); не адресат — None.
    Человек справочника — в дательном («Ивану», «Ольге Тестовой»; у «предупредить» — в винительном: «Ивана»), иначе
    роль («бухгалтеру»). У «написать» и «ответить» — только человек: «написать отчёт», «ответить на письмо» — дела."""
    if i >= len(tt):
        return None
    n = tt[i]["n"]
    ends = ACC_END if verb in SAY_ACC else DAT_END
    if n.endswith(ends) and ctx.maybe_name(n):
        if i + 1 < len(tt) and not tt[i]["comma"] and tt[i + 1]["n"].endswith(ends):
            got = ctx.person([n, tt[i + 1]["n"]])
            if got and "person" in got:
                return i + 2, got["person"]["id"]
        got = ctx.person([n])
        if got:
            return i + 1, got["person"]["id"] if "person" in got else None
    if verb not in SAY_PERSON_ONLY and n in (SAY_ROLES_ACC if verb in SAY_ACC else SAY_ROLES):
        return i + 1, None
    return None


def _time_only(tt: list[dict], now: dt.datetime) -> bool:
    """Слова между адресатом и «что» — только «когда» («завтра», «на неделе», «в сейчас»): без предмета и без цели."""
    words = _words_of(tt)
    if not words or len(words) > SAY_GAP or any(t["comma"] for t in tt[:-1]):
        return False
    if _when_try(words, now):
        return True
    seqs = [tuple(s.split()) for s in BACK_SOON + BACK_WEEK + ("через месяц",)] + [("в", m) for m in MONTHS_LOC]
    return tuple(words) in set(seqs) | {("когда-нибудь",)} | set(NOW_WORDS)


def _said_clause(tt: list[dict], ctx: Ctx, within: int = SAY_VERB_WITHIN) -> dict | None:
    """«сказать Ивану, что …»: {verb — где глагол, at — где «что / чтобы», person — кому (id или None)}; иначе None.
    Глагол сообщения (SAY_TO) — в первых `within` словах после вводных («мне», «надо», «не забыть»): так ловится и
    «завтра сказать Ивану, что …». Сразу за ним — адресат (`_addressee`), за адресатом — «что / чтобы» (запятая не
    нужна: распознавание её часто не ставит) или «когда» и потом «что». «Напомнить мне / себе, что …» — не «сказать
    другому»; содержание пустое — тоже нет."""
    lead = _strip_lead(list(tt))
    off = len(tt) - len(lead)
    v = next((i for i, t in enumerate(lead[:within]) if t["n"] in SAY_TO), None)
    if v is None:
        return None
    v += off
    if v + 1 >= len(tt) or tt[v + 1]["n"] in SELF:
        return None
    got = _addressee(tt, v + 1, tt[v]["n"], ctx)
    if not got:
        return None
    j, person = got
    at = next((k for k in range(j, min(len(tt), j + SAY_GAP + 1)) if tt[k]["n"] in CLAUSE), None)
    if at is None or at + 1 >= len(tt) or (at > j and not _time_only(tt[j:at], ctx.now)):
        return None
    return {"verb": v, "at": at, "person": person}


def _said_day(body: list[dict], now: dt.datetime) -> tuple[dt.date, bool] | None:
    """День внутри «что …»: (день, сказан ли он сроком «до / к …»); нет дня — None. Первый слева кусок «когда» с
    названным днём (голый час — не день: «в 3 экземплярах»); прошедший — не день."""
    words = _words_of(body)
    for a in range(len(words)):
        for k in range(min(5, len(words) - a), 0, -1):
            chunk = words[a:a + k]
            if any(t["comma"] for t in body[a:a + k - 1]) or not SAY_DAY_WORD.search(" ".join(chunk)):
                continue
            got = _when_try(chunk, now)
            if not got:
                continue
            s = got["set"]
            d = s.get("due_date") or (remind.at_of(s["remind_at"]).date().isoformat() if s.get("remind_at") else None)
            if not d or dt.date.fromisoformat(d) < now.date():
                continue
            return dt.date.fromisoformat(d), chunk[0] in DEADLINE_PREPS or bool(got.get("by_deadline"))
    return None


def _said_title(head_title: str, body: list[dict]) -> str:
    """«Сказать Ивану» + «что Ольга уезжает на следующей неделе» → «Сказать Ивану, что Ольга уезжает на следующей
    неделе»: содержание — слово в слово, с запятыми."""
    return f"{head_title}, {_text(body)}"


def _agenda(tt: list[dict]) -> bool:
    if not tt:
        return False
    n = tt[0]["n"]
    if n in AGENDA_FIRST:
        return True
    return n in AGENDA_WITH and len(tt) > 1 and tt[1]["n"] == AGENDA_WITH[n]


def _match(tt: list[dict], i: int, seq: tuple) -> bool:
    return tuple(t["n"] for t in tt[i:i + len(seq)]) == seq


def _when_try(words: list[str], now: dt.datetime) -> dict | None:
    """Кусок фразы — «когда» (свой разбор when.local, без модели и без мест). Не кончается предлогом и пустым словом:
    «в 12 в» — не время, а «в 12» и висячее «в» от «в Контуре»."""
    if not words or words[-1] in PREPS or words[-1] in BAD_EDGE or words[0] in BAD_EDGE - {"мне"}:
        return None
    try:
        got = when.local(" ".join(words), now, [], False)
    except when.WhenError:
        return None
    if not got:
        return None
    s = got["set"]
    if s.get("remind_place") or not (s.get("due_date") or s.get("remind_at")):
        return None
    return got


def _when_edges(tt: list[dict], lo: int, hi: int, now: dt.datetime, at_start: bool = True,
                at_end: bool = True) -> list[tuple[int, int, dict]]:
    """Самые длинные куски «когда» в начале и в конце отрезка [lo, hi): [(с, по, разбор)]."""
    found = []
    if at_start:
        for k in range(min(7, hi - lo), 0, -1):
            if any(t["comma"] for t in tt[lo:lo + k - 1]):
                continue
            got = _when_try(_words_of(tt[lo:lo + k]), now)
            if got:
                found.append((lo, lo + k, got))
                break
    if at_end:
        for k in range(min(7, hi - lo), 0, -1):
            a = hi - k
            if found and a < found[0][1]:
                continue
            if any(t["comma"] for t in tt[a:hi - 1]):
                continue
            got = _when_try(_words_of(tt[a:hi]), now)
            if got:
                found.append((a, hi, got))
                break
    return found


def _remind_at(got: dict | None, now: dt.datetime) -> dt.datetime:
    """Миг напоминания из «когда»: время — оно; срок «к 15:00» — его час; только день — 9:00 (сегодня — как без
    времени); ничего — сегодня 19:00, после 18:00 — завтра 9:00."""
    today = now.date()
    if got:
        s = got["set"]
        if s.get("remind_at"):
            return remind.at_of(s["remind_at"])
        d = dt.date.fromisoformat(s["due_date"]) if s.get("due_date") else None
        if d and s.get("due_time"):
            h, m = map(int, s["due_time"].split(":"))
            return dt.datetime(d.year, d.month, d.day, h, m, tzinfo=MSK)
        if d and d != today:
            return dt.datetime(d.year, d.month, d.day, *MORNING, tzinfo=MSK)
    if now.hour < LATE_HOUR:
        return dt.datetime(today.year, today.month, today.day, *DEFAULT_EVENING, tzinfo=MSK)
    if got:  # «напомни сегодня …» вечером — сегодня же, через час
        return (now + dt.timedelta(hours=1)).replace(second=0, microsecond=0)
    d = today + dt.timedelta(days=1)
    return dt.datetime(d.year, d.month, d.day, *MORNING, tzinfo=MSK)


def _nominative(word: str, prep: str | None) -> str:
    """Место, как его сказали («на дачу», «на даче», «в офисе»), — именем места («дача», «офис»)."""
    w = _n(word)
    if w in HOME:
        return "дом"
    if w.endswith("у"):
        return w[:-1] + "а"
    if w.endswith("ю"):
        return w[:-1] + "я"
    if w.endswith("е") and len(w) > 3:
        return w[:-1] + "а" if prep == "на" else w[:-1]
    return w


def _place_words(place: str, prep: str | None) -> str:
    """«домой», «на дачу», «в офис» — куда приедешь, для строки."""
    p = _n(place)
    if p in HOME or remind.is_home(place):
        return "домой"
    acc = p[:-1] + "у" if p.endswith("а") else p[:-1] + "ю" if p.endswith("я") else p
    return f"{prep or 'в'} {acc}"


def _find_place(tt: list[dict], places: list[str], after_trigger: int | None) -> dict | None:
    """«когда приеду домой», «как буду на даче», «по приезде в офис», «напомни дома …» — где и как сказано.
    Кусок — в начале фразы, после запятой или после «напомни»; кончается концом фразы, запятой или «напомни».
    После глагола приезда место — только «домой» / «дома» или предлог и слово: «когда буду свободен», «когда освобожусь»
    — не место, правило молчит, разбирает модель (проверка 16.10.2026: «свободен» ложилось местом напоминания)."""
    starts = {0} | {i + 1 for i, t in enumerate(tt) if t["comma"]} | ({after_trigger} if after_trigger is not None else set())
    for i in sorted(starts):
        j = i
        if j < len(tt) and tt[j]["n"] in ("когда", "как"):
            j += 1
            if j < len(tt) and tt[j]["n"] == "только":
                j += 1
        verb = None
        if j < len(tt) and tt[j]["n"] in ARRIVE:
            verb = ARRIVE_YOU[tt[j]["n"]]
            j += 1
        elif j + 1 < len(tt) and tt[j]["n"] == "по" and tt[j + 1]["n"] in ("приезде", "приезду"):
            j += 2
        elif i == after_trigger and j < len(tt):
            # «напомни дома …», «напомни на даче …» — только «дома» или место, которое телефон знает.
            if tt[j]["n"] in HOME:
                return {"start": i, "end": j + 1, "word": tt[j]["w"], "prep": None, "known": True}
            if tt[j]["n"] in ARRIVE_PREPS and j + 1 < len(tt):
                named = remind.match_place(_nominative(tt[j + 1]["w"], tt[j]["n"]), places)
                if named:
                    return {"start": i, "end": j + 2, "word": tt[j + 1]["w"], "prep": tt[j]["n"], "known": True}
            continue
        else:
            continue
        if j < len(tt) and tt[j]["n"] in HOME:
            return {"start": i, "end": j + 1, "word": tt[j]["w"], "prep": None, "verb": verb}
        if j + 1 < len(tt) and tt[j]["n"] in ARRIVE_PREPS and not tt[j]["comma"]:
            return {"start": i, "end": j + 2, "word": tt[j + 1]["w"], "prep": tt[j]["n"], "verb": verb}
    return None


def _find_trigger(tt: list[dict]) -> tuple[int, int] | None:
    """«напомни», «не дай забыть», «пни меня» — в начале фразы или после запятой; (с, по) вместе с «мне»."""
    for i in range(len(tt)):
        if i and not tt[i - 1]["comma"]:
            continue
        for tr in TRIGGERS:
            if _match(tt, i, tr):
                j = i + len(tr)
                if j < len(tt) and tt[j]["n"] == "мне":
                    j += 1
                return i, j
    return None


def _rest_ok(tt: list[dict]) -> bool:
    """После «напомни» и «когда» — дело с глагола (или с короткого оборота перед ним); «напомни Наташе …» — не нам."""
    tt = _strip_lead(list(tt))
    return bool(tt) and _verb_start(tt) is not None and not _agenda(tt)


def _about(tt: list[dict]) -> str | None:
    """«(напомни) про оплату аренды» — без глагола: название напоминания «Про оплату аренды». Иначе None."""
    tt = _strip_lead(list(tt))
    if len(tt) < 2 or tt[0]["n"] not in ABOUT or any(is_inf(t["n"]) for t in tt):
        return None
    return _cap(_text(tt))


def _remind_title(rest: list[dict]) -> str | None:
    """Название напоминания: дело с глагола или «про X»; иначе — не узнало (None)."""
    if _rest_ok(rest):
        return _title(rest)
    return _about(rest)


def _rule_remind(tt: list[dict], ctx: Ctx) -> dict | None:
    """Н1 «напомни + когда» и Н2 «напомни + место». «Напомни сказать Ивану, что встреча в пятницу» — миг и место
    только вне «что …» (`_said_clause`), содержание — в название слово в слово: «в пятницу» — что сказать, а не когда
    напомнить (было: «напомню в пт 9:00: сказать Ивану что встреча»); человек — кому сказать."""
    trig = _find_trigger(tt)
    said = _said_clause(tt, ctx)
    cut = said["at"] if said else len(tt)
    place = _find_place(tt, ctx.places, trig[1] if trig else None)
    if place and place["start"] >= cut:
        place = None   # «сказать Ивану, что когда приеду домой, позвоню» — место из содержания, не напоминания
    if not trig and not place:
        return None
    skip: set[int] = set(range(*trig)) if trig else set()

    def parts() -> tuple[str | None, list[dict], list[dict]]:
        """Название, голова (до «что») и содержание: голова — правилом, содержание — слово в слово."""
        idx = [i for i in range(len(tt)) if i not in skip]
        head, body = [tt[i] for i in idx if i < cut], [tt[i] for i in idx if i >= cut]
        title = _remind_title(head)
        return (_said_title(title, body) if title and body else title), head, body

    if place:
        skip |= set(range(place["start"], place["end"]))
        title, head, body = parts()
        if not title:
            return None
        word, prep = place["word"], place["prep"]
        named = (remind.match_place(_nominative(word, prep), ctx.places) or remind.match_place(_n(word), ctx.places)
                 or (remind.match_place("дом", ctx.places) if _n(word) in HOME else ""))
        if named:
            item = {"bucket": "place", "title": title, "fields": {"kind": "remind", "remind_place": named},
                    "place_words": _place_words(named, prep)}
        else:
            # Места нет у телефона — как сказано («к маме», «в Москве»), без выдуманного именительного падежа (проверка
            # 16.10.2026: «когда приеду к маме» давало место «мам», «в Москве» — «москв»), и честно: телефон его не знает.
            where = f"{prep} {word}" if prep else word
            if _n(word) not in HOME and ctx.maybe_name(_n(word)):
                return None  # «когда приеду к Ивану» — человек, а не место: модели
            item = {"bucket": "place", "title": title, "fields": {"kind": "remind", "remind_place": where},
                    "place_words": where, "place_verb": place.get("verb") or "приедешь",
                    "warn": f"место «{where}» телефон не знает: добавь его в автопилоте"}
        # Человек и клиент — как у дела (сквозной тест 15.10.2026: «… договор для Ромашки» ложилось без клиента, а
        # «… отправить Ивану договор» — без Ивана, и «отправил договор Ивану» потом не гасило напоминание).
        return _said_people(item, head, body, ctx)
    lo, hi = trig
    after = _when_edges(tt, hi, cut if cut > hi else len(tt), ctx.now, at_start=True, at_end=True)
    before = _when_edges(tt, 0, min(lo, cut), ctx.now, at_start=True, at_end=False) if min(lo, cut) > 0 else []
    chunks = after + before
    got = None
    if len(chunks) >= 2:
        merged = sorted(chunks, key=lambda ch: ch[0])[:2]
        both = _when_try([t["n"] for a, b, _ in merged for t in tt[a:b]], ctx.now)
        got = both or max(chunks, key=lambda ch: ch[1] - ch[0])[2]
        used = merged if both else [max(chunks, key=lambda ch: ch[1] - ch[0])]
    elif chunks:
        got, used = chunks[0][2], chunks[:1]
    else:
        used = []
    for a, b, _ in used:
        skip |= set(range(a, b))
    title, head, body = parts()
    if not title:
        return None
    at = _remind_at(got, ctx.now)
    return _said_people({"bucket": "remind", "title": title, "fields": {"kind": "remind", "remind_at": remind.iso(at)}},
                        head, body, ctx)


def _rule_idea(tt: list[dict], ctx: Ctx) -> dict | None:
    """И: «идея: …», «есть идея …», «мысль на будущее …» — идея у клиента и человека из слов. И «Ромашка: идея — …»
    («Иван: идея …»): кому — первыми словами до двоеточия или тире (сквозной тест 15.10.2026: эта форма уходила модели,
    5–6 с вместо доли секунды)."""
    to: list[dict] = []
    for start in [0] + [k + 1 for k in range(min(3, len(tt) - 1)) if tt[k]["comma"]][:1]:
        head = next((h for h in IDEA_HEAD if _match(tt, start, h)), None)
        if head:
            to, rest = tt[:start], tt[start + len(head):]
            break
    else:
        return None
    text = _text(rest).strip(" ,:-—")
    if not text:
        return None
    if to:
        # «X:» — клиент или человек; иначе это не адрес идеи, а начало мысли — модели.
        got = ctx.person(_words_of(to)[:2])
        proj = None if got and "person" in got else ctx.project(_words_of(to))
        if not proj and not (got and "person" in got):
            return None
        item = {"bucket": "idea", "text": text}
        if proj:
            item["project_id"] = str(proj["id"])
        else:
            item["person_id"] = got["person"]["id"]
            client = ctx.client_of(got["person"]["id"])
            if client:
                item["project_id"] = client
        return item
    # «идея для Ивана: показать модель», «идея по Ромашке — дашборд»: адрес — предлог и одно-два слова до двоеточия или
    # тире; узнан — снимаем его с текста (проверка 16.10.2026: текст выходил «для Ивана, показать модель»).
    if len(rest) >= 3 and rest[0]["n"] in IDEA_TO:
        k = next((k for k in (1, 2) if k < len(rest) - 1 and rest[k]["comma"]), None)
        if k:
            named = _words_of(rest[1:k + 1])
            got = ctx.person(named[:2])
            proj = None if got and "person" in got else ctx.project(named)
            body = _text(rest[k + 1:]).strip(" ,:-—")
            if body and (proj or (got and "person" in got)):
                item = {"bucket": "idea", "text": body}
                if proj:
                    item["project_id"] = str(proj["id"])
                else:
                    item["person_id"] = got["person"]["id"]
                    client = ctx.client_of(got["person"]["id"])
                    if client:
                        item["project_id"] = client
                return item
    words = _words_of(rest)
    proj = ctx.project(words)
    who, _, _ = ctx.find_person(rest)
    item = {"bucket": "idea", "text": text}
    if proj:
        item["project_id"] = str(proj["id"])
    if who and "person" in who:
        item["person_id"] = who["person"]["id"]
    return item


def _rule_note(tt: list[dict], ctx: Ctx) -> dict | None:
    """З2: «заметка по X: …» (и «запиши про X …»); X — человек или клиент."""
    if not tt or tt[0]["n"] not in NOTE_HEAD or len(tt) < 3 or tt[1]["n"] not in ("по", "про", "к", "для", "о", "об"):
        return None
    # X — до двоеточия (или запятой), не больше трёх слов.
    end = next((i for i in range(2, min(len(tt), 6)) if tt[i]["comma"]), None)
    if end is None:
        return None
    named = tt[2:end + 1]
    text = _text(tt[end + 1:]).strip(" ,:-—")
    if not text:
        return None
    item = {"bucket": "note", "text": _cap(text)}
    got = ctx.person(_words_of(named)[:2])
    if got and "person" in got:
        item.update(person_id=got["person"]["id"], person_said=" ".join(t["w"] for t in named))
        client = ctx.client_of(got["person"]["id"])
        if client:
            item["project_id"] = client
        return item
    if got and "twins" in got:
        item.update(twins=got["twins"], person_said=" ".join(t["w"] for t in named))
        return item
    proj = ctx.project(_words_of(named))
    if proj:
        item["project_id"] = str(proj["id"])
        return item
    return None


def _person_head(tt: list[dict], ctx: Ctx) -> tuple[dict | None, int]:
    """Человек первыми словами: (итог, сколько слов)."""
    if len(tt) >= 2:
        got = ctx.person(_words_of(tt[:2]))
        if got and "person" in got and not tt[0]["comma"]:
            return got, 2
    got = ctx.person(_words_of(tt[:1]))
    return (got, 1) if got else (None, 0)


def _task_clause(body: list[dict]) -> bool:
    """В словах человека — дело: часть фразы (начало или после запятой) начинается с глагола, хоть после «надо»
    («Ольга говорит, подпишут в среду, надо подготовить счёт»; «Иван сказал подготовить счёт»). Это факт и дело разом —
    модели (сквозной тест 15.10.2026: правило клало всю фразу заметкой, и счёт терялся)."""
    starts = [0] + [j + 1 for j, t in enumerate(body[:-1]) if t["comma"]]
    for j in starts:
        k = j
        while k < len(body) and body[k]["n"] in LEAD_FILLER:
            k += 1
        if k < len(body) and is_inf(body[k]["n"]):
            return True
    return False


def _rule_said(tt: list[dict], ctx: Ctx) -> dict | None:
    """З1 «Иван сказал, …» — заметка у человека; С2 «Иван прислал сверку» — сделано, ждал от него."""
    got, k = _person_head(tt, ctx)
    if not got or k >= len(tt):
        return None
    v = tt[k]["n"]
    said = " ".join(t["w"] for t in tt[:k])
    rest = tt[k + 1:]
    if v in SPEECH_TASK:
        # «Иван хочет скидку», «Иван обещал отчёт», «Ольга просила скидку» — по смыслу «жду от Ивана» или «ждёт от тебя»,
        # а не заметка; без глагола правило клало «Заметка у Ивана: скидку» (проверка 16.10.2026). Решает модель.
        return None
    if v in SPEECH:
        if v in SENT_PAST and not (tt[k]["comma"] or (rest and rest[0]["n"] == "что")):
            pass  # «Иван написал письмо» — не речь; ниже — как «прислал»
        else:
            body = rest[1:] if rest and rest[0]["n"] == "что" else rest
            if not body or _task_clause(body):
                return None
            text = _text(body).strip(" ,:-—")
            item = {"bucket": "note", "text": text, "summary": f"{_cap(said)}: {text}", "person_said": said}
            if "person" in got:
                item["person_id"] = got["person"]["id"]
                client = ctx.client_of(got["person"]["id"])
                if client:
                    item["project_id"] = client
            else:
                item["twins"] = got["twins"]
            return item
    if v in SENT_PAST and "person" in got and rest and rest[0]["n"] != "что":
        title = f"{_cap(said)}: {tt[k]['w'].lower()} " + " ".join(t["w"] for t in rest)
        return {"bucket": "did", "title": title.strip(), "said": " ".join(t["w"] for t in tt),
                "fields": {"ball": "waiting", "person_id": got["person"]["id"]}}
    return None


def _rule_did(tt: list[dict], ctx: Ctx) -> dict | None:
    """С1: «позвонил Ольге», «созвонился с Иваном по модели», «сделано, отправил договор» — сделал я."""
    prefixed = bool(tt) and tt[0]["n"] in DONE_HEAD and tt[0]["comma"]
    body = tt[1:] if prefixed else tt
    if not body or body[0]["n"] not in DID_PAST:
        if prefixed and body and _verb_start(body) is None:
            # «сделано, договор Ромашке» — без глагола: сделанным как сказано.
            return {"bucket": "did", "title": _cap(" ".join(t["w"] for t in body)), "said": " ".join(t["w"] for t in body),
                    "fields": {"ball": "mine"}}
        return None
    rest = body[1:]
    if rest and rest[0]["n"] in ("с", "со"):
        rest = rest[1:]
    # Дальше — только человек (одно-два слова) и «по <теме>»; иначе (без «сделано,») — модель.
    po = next((i for i, t in enumerate(rest) if t["n"] == "по"), len(rest))
    who_words = rest[:po]
    if not prefixed and not (1 <= len(who_words) <= 2):
        return None
    got = ctx.person(_words_of(who_words)[:2]) if who_words else None
    if not got and who_words:
        # «отправил договор Ивану» — предмет, потом человек (сквозной тест 15.10.2026: человек терялся, и обещание
        # «Отправить договор Ивану» оставалось открытым).
        got, _, _ = ctx.find_person(who_words)
    item = {"bucket": "did", "title": _cap(" ".join(t["w"] for t in body)), "said": " ".join(t["w"] for t in body),
            "fields": {"ball": "mine"}}
    if got and "person" in got:
        item["fields"]["person_id"] = got["person"]["id"]
    elif got and "twins" in got:
        item["twins"] = got["twins"]
    return item


def _back_words(tt: list[dict]) -> tuple[str, int, int] | None:
    """«потом», «на неделе», «через месяц», «в январе» — в начале или в конце: (как сказано, с, по)."""
    seqs = [tuple(s.split()) for s in BACK_SOON + BACK_WEEK + ("через месяц",)] + [("в", m) for m in MONTHS_LOC]
    seqs += [("когда-нибудь",)]
    for seq in sorted(seqs, key=len, reverse=True):
        if _match(tt, 0, seq):
            return " ".join(seq), 0, len(seq)
        a = len(tt) - len(seq)
        if a > 0 and _match(tt, a, seq):
            return " ".join(seq), a, len(tt)
    return None


def _now_words(tt: list[dict]) -> tuple[int, int] | None:
    for seq in NOW_WORDS:
        if _match(tt, 0, seq):
            return 0, len(seq)
        a = len(tt) - len(seq)
        if a > 0 and _match(tt, a, seq):
            return a, len(tt)
    return None


def _task_people(item: dict, rest: list[dict], ctx: Ctx) -> dict:
    """Человек и клиент дела по словам — только уверенно; тёзки — дело без человека (spec-0 §11, п. 6)."""
    who, _, _ = ctx.find_person(rest)
    if who and "person" in who:
        item["fields"]["person_id"] = who["person"]["id"]
    proj = ctx.project(_words_of(rest), only="client")
    if proj:
        item["fields"]["project_id"] = str(proj["id"])
    return item


def _said_people(item: dict, head: list[dict], body: list[dict], ctx: Ctx) -> dict:
    """Как `_task_people`, но у «сказать Ивану, что …» человек — только из головы (кому сказать, а не о ком), клиент —
    из головы, иначе по содержанию («передать Ивану, что Ромашка подписала договор»). Без содержания — ровно
    `_task_people`."""
    _task_people(item, head, ctx)
    return _body_client(item, body, ctx)


def _body_client(item: dict, body: list[dict], ctx: Ctx) -> dict:
    if body and "project_id" not in item["fields"]:
        proj = ctx.project(_words_of(body), only="client")
        if proj:
            item["fields"]["project_id"] = str(proj["id"])
    return item


def _rule_agenda(tt: list[dict], ctx: Ctx) -> dict | None:
    """Пв — повестка (мелочи 16.10.2026, запись 19): «запиши в повестку …», «в повестку с Ольгой: отпуск», «не забыть
    обсудить с Иваном фонды», «обсудить / обговорить / поговорить / поднять с Иваном …», «спросить Ивана …», «уточнить у
    Ивана …», «при (следующей) встрече с Ольгой …», «когда увижу Ивана, …» — дело в повестку (ball agenda) с этим
    человеком, $0. Молчит (модели): человека нет или он не узнан уверенно (тёзки), двое людей, слова времени, «потом» и
    «в сейчас» — так же, как модель решала раньше. Название — слова Саши («Обсудить с Иваном фонды»); без глагола —
    «Обсудить с Иваном: тема»."""
    base = _strip_lead(list(tt))
    head = next((h for h in AGENDA_HEADS if _match(base, 0, h)), None)
    meet = None if head else next((h for h in AGENDA_MEET if _match(base, 0, h)), None)
    if head or meet:
        rest = base[len(head or meet):]
    elif base and (base[0]["n"] in AGENDA_VERBS or (base[0]["n"] == "уточнить" and len(base) > 1 and base[1]["n"] == "у")):
        rest = base
    else:
        return None
    if not rest or _back_words(rest) or _now_words(rest) or _when_edges(rest, 0, len(rest), ctx.now):
        return None
    who, a, b = ctx.find_person(rest)
    if not who or "person" not in who:
        return None
    if ctx.find_person(rest[b:])[0]:
        return None  # двое — чья повестка, решит модель
    p = who["person"]
    if _verb_start(rest) == 0:
        title = _title(rest)
    else:
        cut = a - 1 if a > 0 and rest[a - 1]["n"] in _PERSON_PREPS else a
        topic = rest[:cut] + rest[b:]
        text = _text(topic).strip(" ,:-—")
        if not text:
            return None
        # «при встрече с Ольгой поднять бюджет» — «Поднять бюджет» (с кем — человек дела); без глагола — «Обсудить с
        # Ольгой: отпуск».
        title = _title(topic) if _verb_start(_strip_lead(topic)) == 0 else f"Обсудить с {instrumental(p['short'] or p['name'])}: {text}"
    item = {"bucket": "agenda", "form": "Пв", "title": title, "fields": {"ball": "agenda", "person_id": p["id"]}}
    proj = ctx.project(_words_of(rest), only="client")
    if proj:
        item["fields"]["project_id"] = str(proj["id"])
    return item


def _said_task(tt: list[dict], said: dict, ctx: Ctx) -> dict | None:
    """«сказать Ивану, что …»: форму, срок и человека (кому сказать) решает голова до «что» тем же правилом дела;
    содержание — в название слово в слово, его «потом» и «в сейчас» — то, что сказать. Голова не дело с глагола —
    None (модели). Человек — только из головы (кому, а не о ком: «сказать бухгалтеру, что Ольга уезжает» — без Ольги),
    клиент — из головы, иначе по всему содержанию. День внутри «что …» у голого дела (Г) — вопрос 2 Саши: «до / к
    <день>» — срок; иной день не позже возврата «потом» — дело на сегодня (успеть сказать до него, в тот же день —
    поздно); позже или нет дня — «потом», как было."""
    at = said["at"]
    head, body = tt[:at], tt[at:]
    item = _rule_task(head, ctx)   # в голове «что» нет — сюда второй раз не придёт
    if not item:
        return None
    item["title"] = _said_title(item["title"], body)
    fields = _body_client(item, body, ctx)["fields"]   # человек — уже из головы (`_rule_task`)
    if item.get("form") == "Г":
        got = _said_day(body, ctx.now)
        if got:
            d, deadline = got
            if deadline or d <= dt.date.fromisoformat(fields["back_on"]):
                due = d if deadline else ctx.today
                fields.pop("back_on", None)
                fields["due_date"] = due.isoformat()
                item.update(bucket="today" if due == ctx.today else "day", form="Д")
                if deadline:
                    item["by_deadline"] = True
    return item


def _rule_task(tt: list[dict], ctx: Ctx) -> dict | None:
    """П «… потом / на неделе», Д «сегодня … / в сейчас … / в пятницу …», Г голое «купить магний» — дело с глагола.
    «Сказать Ивану, что …» — голова до «что» отдельно (`_said_task`)."""
    said = _said_clause(tt, ctx)
    if said:
        return _said_task(tt, said, ctx)
    back = _back_words(tt)
    if back:
        said, a, b = back
        rest = tt[:a] + tt[b:]
        rest = _strip_lead(rest)
        if not rest or _verb_start(rest) != 0 or _agenda(rest):
            return None
        d = default_back(ctx.today, said)
        return _task_people({"bucket": "back", "title": _title(rest),
                             "fields": {"back_on": d.isoformat(), "back_said": said}}, rest, ctx)
    nw = _now_words(tt)
    if nw:
        rest = _strip_lead(tt[:nw[0]] + tt[nw[1]:])
        if not rest or _verb_start(rest) != 0 or _agenda(rest):
            return None
        return _task_people({"bucket": "now", "form": "Д", "title": _title(rest),
                             "fields": {"focus_on": ctx.today.isoformat()}}, rest, ctx)
    base = _strip_lead(list(tt))
    chunks = _when_edges(base, 0, len(base), ctx.now)
    if chunks:
        a, b, got = max(chunks, key=lambda c: c[1] - c[0])
        rest = base[:a] + base[b:]
        if not rest or _verb_start(rest) != 0 or _agenda(rest):
            return None
        s = got["set"]
        due = s.get("due_date") or (remind.at_of(s["remind_at"]).date().isoformat() if s.get("remind_at") else None)
        if not due:
            return None
        fields = {"due_date": due}
        if s.get("due_time") and not got.get("window"):
            fields["due_time"] = s["due_time"]
        item = {"bucket": "today" if due == ctx.today.isoformat() else "day", "form": "Д", "title": _title(rest),
                "fields": fields}
        if got.get("by_deadline"):
            item["by_deadline"] = True
        return _task_people(item, rest, ctx)
    if len(base) > BARE_WORDS_MAX or not base or _verb_start(base) != 0 or _agenda(base):
        return None
    return _task_people({"bucket": "back", "form": "Г", "title": _title(base),
                         "fields": {"back_on": next_workday(ctx.today).isoformat()}}, base, ctx)


def rule(conn, user: str, text: str, now: dt.datetime | None = None, ctx: Ctx | None = None) -> dict | None:
    """Правило ($0): одна мысль известной формы — {"form", "items": [одна корзина]}; иначе None (молчит — модели)."""
    s = " ".join(str(text or "").split())
    if not s or not one_thought(s) or nest_said(s) or edit_said(s, conn, user):
        return None
    ctx = ctx or Ctx(conn, user, now or dt.datetime.now(MSK))
    tt = tokens(s)
    if not tt:
        return None
    for form, fn in (("И", _rule_idea), ("З2", _rule_note), ("Н", _rule_remind), ("С1", _rule_did),
                     ("З1", _rule_said), ("Пв", _rule_agenda), ("П", _rule_task)):
        got = fn(tt, ctx)
        if got:
            if form == "З1" and got["bucket"] == "did":
                form = "С2"  # «Иван прислал сверку» — сделано, ждал от него
            return {"form": got.pop("form", form), "items": [got]}
    return None


def open_doubt(got: dict) -> str | None:
    """Строка веба при открытой карточке дела (`open_card` у capture.say — ставит только ask.rule_first; 16.10.2026,
    запись 14): правило узнало фразу, но она, скорее всего, про открытое дело — тогда молчим, и её разбирает Claude с
    карточкой. «Сделано, отправил» без человека — закрыть открытое, а не новое сделанное «Отправил»; дело одним словом
    («позвонить завтра», «сделать в пятницу», «напомни позвонить в 12») — срок или напоминание открытого, а не дело
    «Позвонить». Названный предмет или человек («купить хлеб», «позвонил Ивану») — обычная фраза, правило берёт. Сомнение
    — молчим: лишний вызов Claude дешевле неверного дела. Ответ — почему молчим, словами для журнала; None — берём."""
    for x in got.get("items") or []:
        if x.get("bucket") == "did" and not (x.get("fields") or {}).get("person_id") and not x.get("twins"):
            return "сделано без человека"
        if x.get("bucket") in TASK_BUCKETS and len(str(x.get("title") or "").split()) < 2:
            return "дело одним словом"
    return None


# ── Раскладка: корзина → операции, строка, кнопки ───────────────────────


TASK_BUCKETS = ("remind", "place", "now", "today", "day", "back", "task_remind", "waiting", "owed", "agenda", "inside")
# Дело, а не напоминание: в него можно вкладывать (вагон B); inside — дело внутри другого без своего срока.
DEED_BUCKETS = ("now", "today", "day", "back", "task_remind", "waiting", "owed", "agenda", "inside")
MAX_LINE = 160


def _short(s: str, n: int = 80) -> str:
    s = " ".join(str(s or "").split())
    return s if len(s) <= n else s[: n - 1] + "…"


def _person_row(conn, pid) -> dict | None:
    if not pid:
        return None
    return conn.execute("SELECT id, name, short FROM crm.people WHERE id = %s", (str(pid),)).fetchone()


def _project_row(conn, pid) -> dict | None:
    if not pid:
        return None
    return conn.execute("SELECT id, name, kind FROM crm.projects WHERE id = %s", (str(pid),)).fetchone()


_PERSON_PREPS = frozenset({"для", "у", "к", "ко", "с", "со", "от"})


def _without(body: str, p: dict | None) -> str:
    """Строка «Ждёт от тебя Иван Тестов: прислать Ивану модель» → «… : прислать модель»: человек уже назван в начале
    строки (сквозной тест 15.10.2026: «Ждёт от тебя Ольга …: подготовить договор для Ольги»). Только строка — название
    дела остаётся, как сказано. Ничего не осталось — как было."""
    if not p:
        return body
    keys = [k for k in people.words(f"{p['name']} {p.get('short') or ''}") if len(k) >= 3]
    words, out = body.split(), []
    for w in words:
        if any(people.same(_n(w.strip(_EDGE)), k) for k in keys):
            if out and _n(out[-1]) in _PERSON_PREPS:
                out.pop()
            continue
        out.append(w)
    return " ".join(out) if out else body


def _twin_short(item: dict) -> str:
    """Короткое имя тёзок («Иван») — для вопроса «какой Иван?»."""
    tw = item.get("twins") or []
    if not tw:
        return ""
    return str(tw[0].get("short") or str(tw[0].get("name") or "").split()[0] or "")


def _who_word(short: str) -> str:
    """«какой Иван», «какая Ольга» — именительным: падеж фразы («Ивану», «по Ивану») в вопросе не нужен."""
    return ("какая " if _gender(short) == "f" else "какой ") + short


def _who_of(short: str) -> str:
    """«у какого Ивана», «у какой Ольги»."""
    return ("у какой " if _gender(short) == "f" else "у какого ") + genitive(short)


def _has_person(item: dict) -> bool:
    return bool(item.get("person_id") or (item.get("fields") or {}).get("person_id"))


def _remind_what(conn, t: dict, what: str) -> str:
    """Что напомнить — без двойного двоеточия (проверка 16.10.2026: «Напомню, когда приедешь в офис: Наташа: прислать
    сверку»): напоминание о «жду» — «жду от Наташи Тестовой — прислать сверку», об «отбить» — «ждёт Наташа Тестова — …»,
    иначе «Наташа — прислать сверку». Без «Кто:» — как есть."""
    m = re.match(r"^([^:]{1,40}):\s*(.+)$", str(t.get("title") or ""))
    if not m:
        return what
    who, body = m.group(1).strip(), _lowfirst(m.group(2).strip())
    p = _person_row(conn, t.get("person_id"))
    if t.get("ball") == "waiting":
        return _short(f"жду от {genitive(p['name'] if p else who)} — {_without(body, p)}", 110)
    if t.get("owed"):
        return _short(f"ждёт {p['name'] if p else who} — {_without(body, p)}", 110)
    return _short(f"{who} — {body}", 110)


def _nested(item: dict) -> dict | None:
    """Дело легло внутрь другого (вагон B): nest записи — task, goal или new, и дело правда есть."""
    nest_ = item.get("nest") or {}
    if nest_.get("kind") in ("task", "goal", "new") and item.get("bucket") in DEED_BUCKETS and item.get("task"):
        return nest_
    return None


def _nest_tail(conn, item: dict, now: dt.datetime) -> str:
    """Когда дело внутри: « · на пятницу 16.10 · в 15:00», « · в «Сейчас» (2-е)» (с 18.10.2026 без «из 5»: предела нет), « · напомню завтра в 10:00»,
    « · жду от Ивана Тестова»; без своего срока — ничего (вернётся с родителем)."""
    b, t, today = item["bucket"], item.get("task") or {}, now.date()
    if b == "now":
        return " · на сегодня" if item.get("now_full") else f" · в «Сейчас» ({item.get('now_n') or 1}-е)"
    out = ""
    if t.get("due_date") and b in ("today", "day", "task_remind", "waiting", "owed", "agenda"):
        day = day_on(dt.date.fromisoformat(str(t["due_date"])[:10]), today)
        out = " · " + day[0].lower() + day[1:]
        if t.get("due_time"):
            out += f" · {'к' if item.get('by_deadline') else 'в'} {str(t['due_time'])[:5].lstrip('0') or '0:00'}"
    if t.get("remind_at"):
        out += f" · напомню {when_say(remind.at_of(t['remind_at']), now)}"
    elif t.get("remind_place"):
        out += f" · напомню, когда приедешь {_place_words(t['remind_place'], None)}"
    if b == "back" and t.get("back_on"):
        out += " · " + back_say(dt.date.fromisoformat(str(t["back_on"])[:10]), today)
    if b in ("waiting", "owed", "agenda"):
        p = _person_row(conn, t.get("person_id"))
        if p:
            out += {"waiting": f" · жду от {genitive(p['name'])}", "owed": f" · ждёт {p['name']}",
                    "agenda": f" · в повестку с {instrumental(p['name'])}"}[b]
    return out


def _nest_line(conn, item: dict, now: dt.datetime) -> str | None:
    """Строка дела внутри (§2.4): «Внутри «КП Ромашке»: собрать цифры · на пятницу 16.10»; «сначала X, потом Y» —
    «Позвонить Ивану → потом «Отправить Ивану договор»» (родитель сказан позже); цель — «Под целью «…»: …»."""
    nest_ = _nested(item)
    if not nest_:
        return None
    t = item["task"]
    what = _short(_lowfirst(t.get("title") or item.get("title") or ""), 100)
    where = _short(nest_.get("title") or "", 60)
    tail = _nest_tail(conn, item, now)
    if nest_["kind"] == "new" and nest_.get("after"):
        return f"{_cap(what)} → потом «{where}»{tail}"
    return f"{'Под целью' if nest_['kind'] == 'goal' else 'Внутри'} «{where}»: {what}{tail}"


def _nest_said(item: dict, line: str) -> str:
    """Дело стоит отдельно, хотя родителя сказали: неясно — «… — к какому делу?», не нашёл — «… — дела «сверка» не нашёл,
    завёл отдельно», отказ решателя — его словами."""
    nest_ = item.get("nest") or {}
    if item.get("bucket") not in DEED_BUCKETS:
        return line
    if nest_.get("kind") == "ask":
        return f"{line} — к какому делу?"
    if nest_.get("kind") == "none":
        err = nest_.get("error")
        if err:
            return f"{line} — {err}" + ("" if "отдельно" in err else " — завёл отдельно")
        return f"{line} — дела «{_short(nest_.get('said') or '', 40)}» не нашёл, завёл отдельно"
    return line


def line_of(conn, item: dict, now: dt.datetime) -> str:
    """Строка подтверждения корзины (spec-0 §2.5): «Напомню сегодня в 12:00: отправить счёт в Контуре». Обещает только
    то, что правда случится (проверка 16.10.2026): заметка — «в карточке» (у встречи телефон показывает только идеи),
    идея без адреса — «в списке «Идеи»», вопрос о похожих и тёзках — «в «Подскажи»» (он встаёт туда сразу). Клиента
    поставило правило по человеку (`client_auto`, запись 5) — в конце «· Клиент»: видно, к кому легло, и кнопка
    «Без клиента» рядом."""
    line = _nest_line(conn, item, now) or _nest_said(item, _line_of(conn, item, now))
    client = item.get("client_auto")
    if client and item["bucket"] in TASK_BUCKETS and str((item.get("task") or {}).get("project_id") or "") == str(client):
        pr = _project_row(conn, client)
        if pr:
            line += f" · {pr['name']}"
    return line


def _line_of(conn, item: dict, now: dt.datetime) -> str:
    today = now.date()
    b = item["bucket"]
    t = item.get("task") or {}
    what = _short(_lowfirst(t.get("title") or item.get("title") or item.get("text") or ""), 100)
    if b == "remind":
        return f"Напомню {when_say(remind.at_of(t['remind_at']), now)}: {_remind_what(conn, t, what)}"
    if b == "place":
        where = item.get("place_words") or _place_words(t.get("remind_place") or "", None)
        out = f"Напомню, когда {item.get('place_verb') or 'приедешь'} {where}: {_remind_what(conn, t, what)}"
        return out + (f" — но {item['warn']}" if item.get("warn") else "")
    if b == "now":
        if item.get("now_full"):
            return f"В «Сейчас» места нет — на сегодня: {what}"
        return f"В «Сейчас» ({item.get('now_n') or 1}-е): {what}"
    if b in ("today", "day"):
        d = dt.date.fromisoformat(str(t.get("due_date"))[:10])
        tail = ""
        if t.get("due_time"):
            tail = f" · {'к' if item.get('by_deadline') else 'в'} {str(t['due_time'])[:5].lstrip('0') or '0:00'}"
        # «Жду» и «Отбить» со сроком — чьё дело, видно в строке (сквозной тест 15.10.2026: «На завтра: Иван: прислать
        # отчёт» читалось как своё дело на завтра).
        p = _person_row(conn, t.get("person_id")) if (t.get("ball") == "waiting" or t.get("owed")) else None
        if p:
            body = _without(_lowfirst(re.sub(r"^[^:]{1,40}:\s*", "", t.get("title") or "")), p)
            day = day_on(d, today)
            day = day[0].lower() + day[1:]
            if t.get("ball") == "waiting":
                return f"Жду от {genitive(p['name'])}: {body} · {day}{tail}"
            return f"Ждёт от тебя {p['name']}: {body} · {day}{tail}"
        return f"{day_on(d, today)}: {what}{tail}"
    if b == "back":
        d = dt.date.fromisoformat(str(t.get("back_on"))[:10])
        return f"Потом: {what} · {back_say(d, today)}"
    if b == "task_remind":
        d = dt.date.fromisoformat(str(t.get("due_date"))[:10])
        at = remind.at_of(t["remind_at"]) if t.get("remind_at") else None
        return f"Дело {day_on(d, today)[0].lower() + day_on(d, today)[1:]}: {what}" + (f" · напомню {when_say(at, now)}" if at else "")
    if b in ("waiting", "owed", "agenda"):
        p = _person_row(conn, t.get("person_id"))
        name = p["name"] if p else ""
        body = _without(re.sub(r"^[^:]{1,40}:\s*", "", t.get("title") or ""), p)
        if b == "waiting":
            return f"Жду от {genitive(name)}: {_lowfirst(body)} · неделя без ответа — на виду" if name else f"Жду: {what}"
        if b == "owed":
            return f"Ждёт от тебя {name}: {_lowfirst(body)} · в «Отбить»" if name else f"Ждут от тебя: {what} · в «Отбить»"
        # Слово Саши — «повестка» (запись 19; до 16.10.2026 строка писала «При встрече с …», и повестку не узнавали).
        return f"В повестку с {instrumental(name)}: {_lowfirst(body)}" if name else f"В повестку: {what}"
    if b == "note":
        text = _short(item.get("text") or "", 100)
        if item.get("twins") and not item.get("person_id"):
            return f"Заметка: {_lowfirst(text)} — {_who_of(_twin_short(item))}? · вопрос в «Подскажи»"
        p = _person_row(conn, item.get("person_id"))
        pr = _project_row(conn, item.get("project_id"))
        to = genitive(p["name"]) if p else (pr["name"] if pr else "")
        return (f"Заметка у {to}: {_lowfirst(text)} · в карточке" if to
                else f"Заметка: {_lowfirst(text)} · ни к кому — не понял чья")
    if b == "idea":
        text = _short(item.get("text") or "", 100)
        pr = _project_row(conn, item.get("project_id"))
        p = _person_row(conn, item.get("person_id"))
        to = pr["name"] if pr else genitive(p["name"]) if p else ""
        return (f"Идея у {to}: {_lowfirst(text)} · покажу перед встречей" if to
                else f"Идея: {_lowfirst(text)} · в списке «Идеи»")
    if b == "did":
        d = item.get("did") or {}
        said = item.get("said") or item.get("title") or ""
        pid = (item.get("fields") or {}).get("person_id")
        twins = bool(item.get("twins")) and not pid
        p = _person_row(conn, pid)
        head = _n(said.split()[0]) if said.split() else ""
        named = p and any(people.same(head, w) for w in people.words(f"{p['name']} {p['short'] or ''}"))
        if twins:  # «Иван позвонил…» с тёзками — имя первым словом, большая буква остаётся
            named = any(people.same(head, w) for c in item["twins"] for w in people.words(f"{c['name']} {c.get('short') or ''}"))
        said = _short(said if named else _lowfirst(said), 80)
        if twins:
            return f"Сделано: {said} — {_who_word(_twin_short(item))}? · вопрос в «Подскажи»"
        return f"Сделано: {said} · {d.get('line') or 'записал сделанным'}"
    if b == "cancelled":
        was = re.sub(r"^Переложил:\s*", "", item.get("was_line") or what)
        return f"Отменил: {_short(was, 120)}"
    if b == "error":
        return f"Не разложил: {item.get('error')}"
    if b == "edit":  # правка строкой Claude («вынь …», «положи X в Y» из «Д»): ответ сервера и Claude
        return item.get("reply") or "Поправил"
    if b == "inside":  # дело внутри без своего срока, когда родитель не известен строке (не бывает: см. _nest_line)
        return f"Внутри: {what}"
    return what


TIME_OPTIONS = [{"label": "через час", "at": "hour"}, {"label": "вечером 19:00", "at": "evening"},
                {"label": "завтра 9:00", "at": "tomorrow"}, {"label": "в пн 9:00", "at": "monday"}]


def _who_chip(item: dict) -> dict:
    """Тёзки — одна кнопка «Какой Иван ▾» со списком (проверка 16.10.2026: в пилюле первой в строке стояла кнопка
    «Иван Петров», и одно касание клало заметку к случайному из тёзок)."""
    return {"label": _cap(_who_word(_twin_short(item))), "move": "person",
            "options": [{"label": _short(c["name"] + (f" ({c['org']})" if c.get("org") else ""), 40), "person_id": c["id"]}
                        for c in (item.get("twins") or [])[:3]]}


def _nest_chips(item: dict, base: list[dict]) -> list[dict]:
    """Кнопки вложенности (вагон B, PLAN §2.4) поверх обычных. Внутри уверенно — «Вынуть» (out) · «Другое ▾» (into, до
    четырёх похожих, at = id) · «Отменить»; новый родитель из этой же фразы — «Отдельно» (out) · «Отменить»; неясно —
    «В «A»» · «В «B»» (into:<id>) · «Отменить»; не нашёл — «Вложить в… ▾» (дела того же проекта) первой кнопкой;
    плоское дело правила с уверенным хвостом «для / к / по X» или с похожим открытым делом того же человека — «В «X»» /
    «Внутрь «…»» первой кнопкой. Телефон рисует их как есть (Capture.moveOp шлёт to и at)."""
    if item.get("bucket") not in DEED_BUCKETS or not item.get("task"):
        return base
    cancel = [c for c in base if c["move"] == "cancel"] or [{"label": "Отменить", "move": "cancel"}]
    first = [c for c in base if c["move"] != "cancel"][:1]
    nest_ = item.get("nest") or {}
    kind = nest_.get("kind")
    opts = lambda cs: [{"label": _short(c["title"], 40), "at": c["id"]} for c in cs[:NEAR_MAX]]  # noqa: E731
    if kind in ("task", "goal"):
        others = [c for c in nest_.get("cands") or [] if c["id"] != nest_.get("why_id")]
        return ([{"label": "Вынуть", "move": "out"}]
                + ([{"label": "Другое", "move": "into", "options": opts(others)}] if others else []) + cancel)
    if kind == "new":
        return [{"label": "Отдельно", "move": "out"}] + cancel
    if kind == "ask" and nest_.get("cands"):
        return [{"label": f"В «{_short(c['title'], 28)}»", "move": f"into:{c['id']}"} for c in nest_["cands"][:2]] + cancel
    if kind in ("none", "out") and nest_.get("cands"):
        return [{"label": "Вложить в…", "move": "into", "options": opts(nest_["cands"])}] + first + cancel
    hint = item.get("into_hint")
    if hint:
        return [{"label": f"{hint.get('word') or 'В'} «{_short(hint['title'], 28)}»", "move": f"into:{hint['id']}"}] + first + cancel
    return base


def chips_of(item: dict) -> list[dict]:
    """До трёх кнопок поправки одним касанием (spec-0 §2.6): подпись и куда переложить (capture.move). Первая — частая
    поправка: пилюля «Д» и «З» показывает в строке только её (у напоминания — «Время ▾»: «в 9», сказанное в 10:30, —
    это сегодня 21:00, а не завтра утром). Клиента поставило правило (`client_auto`) — вторая кнопка «Без клиента»
    (телефон берёт до трёх: первая частая, «Без клиента», «Отменить»)."""
    out = _nest_chips(item, _chips_of(item))
    if item.get("client_auto") and item["bucket"] in TASK_BUCKETS and item.get("task"):
        cancel = [c for c in out if c["move"] == "cancel"]
        out = [c for c in out if c["move"] != "cancel"][:1] + [{"label": "Без клиента", "move": "no_client"}] + cancel
    return out


def _chips_of(item: dict) -> list[dict]:
    b = item["bucket"]
    cancel = {"label": "Отменить", "move": "cancel"}
    if b == "remind":
        return [{"label": "Время", "move": "time", "options": TIME_OPTIONS}, {"label": "Это дело", "move": "task"}, cancel]
    if b == "place":
        return [{"label": "Время", "move": "time", "options": TIME_OPTIONS}, cancel]
    if b == "back":
        return [{"label": "Сегодня", "move": "today"}, {"label": "В «Сейчас»", "move": "now"}, cancel]
    if b in ("today", "day"):
        return [{"label": "В «Сейчас»", "move": "now"}, {"label": "Потом", "move": "back"}, cancel]
    if b == "now":
        return [{"label": "Сегодня", "move": "today"}, {"label": "Потом", "move": "back"}, cancel]
    if b == "task_remind":
        return [{"label": "Только напомнить", "move": "remind"}, cancel]
    if b == "note":
        if item.get("twins") and not item.get("person_id"):
            return [_who_chip(item), cancel]
        return [{"label": "Это дело", "move": "task"}, {"label": "Идея", "move": "idea"}, cancel]
    if b == "idea":
        return [{"label": "Это дело", "move": "task"}, {"label": "Заметка", "move": "note"}, cancel]
    if b == "did":
        if item.get("twins") and not _has_person(item):
            return [_who_chip(item), cancel]
        d = item.get("did") or {}
        return ([{"label": "Не закрывать", "move": "keep_open"}] if d.get("closed") else []) + [cancel]
    if b == "agenda":
        # «Просто дело» — повестка не то (запись 19): дело Саши «потом», не повестка человека.
        return [{"label": "Просто дело", "move": "mine"}, cancel]
    if b in ("waiting", "owed"):
        return [cancel]
    if b == "error":
        return [{"label": "Повторить", "move": "retry"}, {"label": "Дело потом", "move": "back_task"}]
    if b == "edit":  # правка строкой Claude из «Д»: «Отменить» — всё, что она поменяла, как было
        return [cancel] if item.get("undo") else []
    if b == "inside":
        return [cancel]
    return []


def short_of(item: dict, now: dt.datetime) -> str:
    """Корзина коротко — для строки «Разложил 3: …»: куда и что («сделано: позвонил Ольге · на завтра: подготовить
    договор»; проверка 16.10.2026: «Разложил 2: сделано · на завтра» не говорило, что именно).

    Отладка 16.10.2026, записи 6–7: «Разложил 2: потом — верну пн: сказать …, что … · заметка: …» читалось как «записал в
    карточку CRM, а не дело» — у «потом» не было слова «дело», у заметки — чья она. Теперь «дело «потом», верну пн: …» и
    «заметка (Иван Тестов): …» — имя карточки без склонения (`whose` кладёт `_apply_one`) в скобках: знак «·» в голове
    разделяет записи, и «заметка · Иван Тестов» читалась бы двумя записями (мелочь проверки к 565783ca). Первое слово
    заметки — имя или фамилия её человека — остаётся с большой. Однострочные строки (`line_of`) не меняются."""
    b, t, today = item["bucket"], item.get("task") or {}, now.date()
    nest_ = _nested(item)
    if nest_:  # «внутри «КП Ромашке»: собрать цифры» (вагон B)
        word = ("под целью «" if nest_["kind"] == "goal" else "внутри «") + _short(nest_.get("title") or "", 30) + "»"
        return f"{word}: {_short(_lowfirst(str(t.get('title') or item.get('title') or '').strip()), 40)}"
    if b == "edit":
        return "правка: " + _short(item.get("reply") or "", 60)
    title = str((item.get("said") if b == "did" else None) or t.get("title") or item.get("title") or item.get("text") or "")
    who = re.match(r"^([^:]{1,40}):", t.get("title") or "")
    if who and b in ("day", "waiting", "owed", "agenda"):
        title = title[who.end():]
    whose = str(item.get("whose") or "") if b == "note" else ""
    what = _short(title.strip() if _named_first(title, whose) else _lowfirst(title.strip()), 40)
    if b == "remind":
        word = "напоминание " + when_say(remind.at_of(t["remind_at"]), now)
    elif b == "place":
        word = "напоминание по месту"
    elif b == "back" and t.get("back_on"):
        d = dt.date.fromisoformat(str(t["back_on"])[:10])
        word = "дело «потом», " + (f"верну {WD_SHORT[d.weekday()]}" if 1 < (d - today).days < 7 else back_say(d, today))
    elif b == "note" and whose:
        word = f"заметка ({whose})"
    elif b in ("day", "task_remind") and t.get("due_date"):
        # Сквозной тест 15.10.2026: «Разложил 2: на день · жду» не говорил, когда и от кого, — а строка для того и есть.
        d = dt.date.fromisoformat(str(t["due_date"])[:10])
        word = day_on(d, today)
        word = word[0].lower() + word[1:]
        if b == "day" and who and t.get("ball") == "waiting":
            word = f"жду от {genitive(who.group(1).strip())} {word}"
        elif b == "task_remind":
            word = "дело " + word
    elif b == "agenda" and item.get("agenda_with"):
        # «в повестку с Иваном Тестовым: обсудить фонды» — имя карточки (кладёт `_apply_one`), в «что» не повторяется.
        p = item["agenda_with"]
        word = f"в повестку с {instrumental(p['name'])}"
        what = _short(_lowfirst(_without(title.strip(), p)), 40)
    elif b in ("waiting", "owed", "agenda") and who:
        name = who.group(1).strip()
        word = {"waiting": f"жду от {genitive(name)}", "owed": f"ждёт {name}",
                "agenda": f"в повестку с {instrumental(name)}"}[b]
    else:
        word = {"now": "в «Сейчас»", "today": "на сегодня", "day": "на день", "task_remind": "дело с напоминанием",
                "waiting": "жду", "owed": "ждут от тебя", "agenda": "в повестку", "note": "заметка", "idea": "идея",
                "did": "сделано", "cancelled": "отменено", "error": "не разложено"}.get(b, b)
    return f"{word}: {what}" if what and b not in ("cancelled", "error") else word


def _named_first(text: str, name: str) -> bool:
    """Первое слово текста — имя или фамилия человека (клиента) `name`: «Тестова подпишет…» у Ольги Тестовой."""
    parts = str(text or "").split()
    head = _n(parts[0].strip(_EDGE)) if parts else ""
    return bool(head and name) and any(people.same(head, w) or people.same_first(head, w) for w in people.words(name))


def _whose(conn, item: dict) -> str | None:
    """Чья заметка — имя карточки человека, иначе клиента: для «Разложил N» (`short_of`)."""
    row = _person_row(conn, item.get("person_id")) or _project_row(conn, item.get("project_id"))
    return row["name"] if row else None


def _snap(t: dict) -> dict:
    """Дело в итоге захвата — то, что нужно строке, кнопкам и телефону."""
    from . import store

    keys = ("id", "num", "title", "kind", "status", "due_date", "due_time", "remind_at", "remind_place", "focus_on",
            "back_on", "back_said", "person_id", "project_id", "deal_id", "ball", "owed")
    return store.jsonable({k: t.get(k) for k in keys})


def _task_fields(item: dict, source: str, ref: str) -> dict:
    title = (item.get("title") or "").strip()[:500]
    if not title:
        raise CaptureError("у дела нет названия")
    f = {k: v for k, v in (item.get("fields") or {}).items() if v not in (None, "")}
    return {"title": title, "source": source, "source_ref": REF_PREFIX + ref, **f}


def _apply_one(conn, user: str, item: dict, ref: str, source: str, ctx: Ctx, i: int) -> dict:
    from . import did, ideas, store

    b = item["bucket"]
    if b in TASK_BUCKETS:
        fields = _task_fields(item, source, ref)
        if b == "now":
            try:
                with conn.transaction():
                    t = store.op_task_create(conn, user, {"task": fields})["task"]
                n = conn.execute("SELECT count(*) AS n FROM tasks.tasks WHERE owner_id = %s AND status = 'open' "
                                 "AND focus_on = crm.today()", (user,)).fetchone()["n"]
                item["now_n"] = n
            except store.OpError:
                # «Сейчас» полно — на сегодня, и так и сказано.
                fields.pop("focus_on", None)
                fields["due_date"] = ctx.today.isoformat()
                t = store.op_task_create(conn, user, {"task": fields})["task"]
                item["now_full"] = True
        else:
            t = store.op_task_create(conn, user, {"task": fields})["task"]
        item["task"] = _snap(t)
        item["undo"] = [{"op": "task.cancel", "id": str(t["id"])}]
        p = _person_row(conn, t.get("person_id")) if b == "agenda" else None
        if p:
            item["agenda_with"] = {"name": p["name"], "short": p["short"]}  # «Разложил N: в повестку с …»
        return item
    if b == "note":
        data = {"at": ctx.now.isoformat(), "kind": "note", "summary": (item.get("summary") or item.get("text") or "")[:2000],
                "source": "raznoska", "source_ref": f"{REF_PREFIX}{ref}:{i}"}
        if item.get("person_id"):
            data["person_ids"] = [str(item["person_id"])]
        if item.get("project_id"):
            data["project_id"] = str(item["project_id"])
        row = store.op_interaction_add(conn, user, {"data": data})["row"]
        item["note_id"] = str(row["id"])
        item["undo"] = [{"op": "interaction.delete", "id": str(row["id"])}]
        if whose := _whose(conn, item):
            item["whose"] = whose
        return item
    if b == "idea":
        data = {"text": item["text"], "source": "web" if source == "web" else "voice", "source_ref": REF_PREFIX + ref}
        for k in ("project_id", "person_id", "deal_id"):
            if item.get(k):
                data[k] = str(item[k])
        if data.get("project_id") and not data.get("deal_id"):
            only = conn.execute("SELECT crm.only_deal(%s::uuid) AS d", (data["project_id"],)).fetchone()["d"]
            if only:
                data["deal_id"] = str(only)
                item["deal_id"] = str(only)
        row = ideas.op_idea_add(conn, user, {"idea": data}, store.OpError)["idea"]
        item["idea_id"] = str(row["id"])
        item["undo"] = [{"op": "idea.set", "id": str(row["id"]), "set": {"status": "dropped"}}]
        return item
    if b == "did":
        task = {"title": item["title"], "source": source, "source_ref": REF_PREFIX + ref, **(item.get("fields") or {})}
        got = did.op_task_did(conn, user, {"task": task, "said": item.get("said") or item["title"],
                                            "at": ctx.now.isoformat()}, store.OpError)
        item["task"] = _snap(got["task"])
        item["did"] = store.jsonable({k: v for k, v in got["did"].items() if k != "undo"})
        item["undo"] = store.jsonable(got["did"]["undo"])
        return item
    raise CaptureError(f"нет такой корзины: {b}")


ASK_KIND = "capture"  # вопрос «Какой Иван?» в «Подскажи» (dela_0032: kind capture)


def _ask_who(conn, user: str, item: dict, ref: str, i: int, now: dt.datetime) -> None:
    """Тёзки — запись без человека и вопрос в «Подскажи» с кнопками людей (как pick у «Нового»): кнопка под строкой живёт
    12 секунд пилюли, а вопрос дождётся (проверка 16.10.2026: не нажал — заметки не было ни в одной карточке, а «позвонил
    Ивану» при двух Иванах не закрывало «Позвонить Ивану»). Ответ — тем же capture.move person (store: kind capture);
    кнопка под строкой гасит вопрос, «Отменить» — тоже."""
    from . import did, store

    short = _twin_short(item)
    if item["bucket"] == "note":
        text = _short(item.get("text") or "", 120)
        ask_ = f"Заметка «{text}» — {_who_of(short)}?"
        title = f"Заметка: {text}"
        quote = item.get("person_said") and f"{item['person_said']}: {text}" or text
    else:
        said = _short(_cap(item.get("said") or item.get("title") or ""), 120)
        ask_ = f"«{said}» — {_who_word(short)}?"
        title = f"Сделано: {said}"
        quote = said
    from . import asks

    opts = [{"label": _short(c["name"] + (f" ({c['org']})" if c.get("org") else ""), 80), "person_id": c["id"]}
            for c in (item.get("twins") or [])[:3]]
    data = {"kind": ASK_KIND, "task_id": (item.get("task") or {}).get("id") if item["bucket"] == "did" else None,
            "source": "user", "for_user": user, "created_by": user, "quote": quote,
            "expires_at": dt.datetime.now(dt.timezone.utc) + store.SUGGESTION_TTL,
            # «said:» — фраза владельца: в счётчике автоматики — sources.said, не all (как вопросы did.py).
            "batch_ref": f"{did.SAID_PREFIX}capture-{ref}", "batch_title": f"Сказал · {now.astimezone(MSK):%d.%m}"}
    payload = {"ask": ask_, "title": title, "options": opts, "pick": True, "capture": {"ref": ref, "item": i}}
    # Срочность и предмет «Подскажи» (шаг 2 петли; поезд 16.10.2026): вопрос идёт мимо store.op_suggestion_create — штамп
    # здесь. Фраза самого Саши — вечер, как «это закрывает …?» did.py (ответ 3а); предмет — клиент сделанного дела, иначе
    # человек по имени тёзок (asks.about).
    asks.stamp(conn, data, payload, lambda p: store._names(conn, p, None))
    row = store._insert(conn, "tasks.suggestions", {**data, "payload": Jsonb(payload)})
    item["ask_id"] = str(row["id"])
    item["undo"] = [*(item.get("undo") or []),
                    {"op": "suggestion.decide", "id": str(row["id"]), "decision": "reject", "reason": "вернул"}]


def _close_ask(conn, user: str, item: dict, pid: str, skip: str | None) -> None:
    """Тёзку выбрали кнопкой под строкой — вопрос в «Подскажи» отвечен тем же (skip — его закрывает сам ответ вопроса)."""
    from . import store

    sid = item.get("ask_id")
    if not sid or sid == skip:
        return
    conn.execute("UPDATE tasks.suggestions SET status = 'accepted', reason = 'ответ кнопкой под строкой', decided_by = %s, "
                 "decided_at = now(), result = %s WHERE id = %s AND status = 'pending'",
                 (user, Jsonb(store.jsonable({"person_id": pid})), sid))


CLIENT_FREE = ("project_id", "deal_id", "why_auto", "why_id")  # что-то из этого есть — место дела уже названо


def _auto_client(item: dict, ctx: Ctx) -> dict:
    """Дело без проекта, без цели и без сделки, у человека один клиент — клиент ставится правилом ($0; отладка
    16.10.2026, запись 5, ответ Саши «а»): `people.task_client`. Только дело (напоминание — не дело и клиенту не
    нужно; сделанное пишет касание своим правилом, did.py). Видно в строке («· Клиент») и снимается кнопкой «Без
    клиента» (`client_auto` у записи). Приватность — обычная правила проектов: дело клиента видит команда с доступом к
    нему (поэтому только один клиент, и не у семьи и команды)."""
    f = item.get("fields") or {}
    if (item.get("bucket") not in TASK_BUCKETS or f.get("kind") == "remind" or not f.get("person_id")
            or any(f.get(k) for k in CLIENT_FREE)):
        return item
    client = ctx.task_client(str(f["person_id"]))
    if not client:
        return item
    return {**item, "fields": {**f, "project_id": client}, "client_auto": client}


def _create_order(items: list[dict]) -> list[int]:
    """Порядок записи: родитель «^k» — раньше своих детей («сначала X, потом Y» — Y раньше X), остальное — как сказано."""
    order: list[int] = []
    left = list(range(len(items)))
    while left:
        ready = [i for i in left if not ((items[i].get("nest") or {}).get("kind") == "new"
                                         and items[i]["nest"].get("at") in left)]
        ready = ready or left[:1]  # по кругу (from_model такого не отдаёт) — как сказано
        for i in ready:
            order.append(i)
            left.remove(i)
    return order


def _unnest(item: dict, ctx: Ctx, error: str) -> dict:
    """Родитель «^k» не лёг (ошибка записи) — дело ложится отдельно, почему — в строке."""
    nest_ = item.get("nest") or {}
    fields = {k: v for k, v in (item.get("fields") or {}).items() if k != "why_id"}
    item = {**item, "fields": fields, "nest": {"kind": "none", "said": nest_.get("said") or "", "error": error, "cands": []}}
    if item["bucket"] == "inside":
        item["bucket"] = "back"
        fields["back_on"] = default_back(ctx.today).isoformat()
    return item


HINT_PREPS = (("для",), ("к",), ("ко",), ("по",), ("в", "рамках"))


def _tail_hint(conn, user: str, item: dict, ctx: Ctx) -> dict | None:
    """Правило положило дело плоско, а хвост названия — «для / к / по / в рамках X» — уверенно узнаётся среди открытых
    дел (nest.rank): кнопка «В «X»» вместо одной из кнопок (вагон B, PLAN §2.4). «Купить подарок для Пети» — дела «Петя»
    нет, кнопки нет. Имена людей и клиентов из хвоста не ищем: «… для Ивана» — человек дела, «в рамках проекта Ромашка» —
    его клиент, а не родитель (иначе любое дело Ромашки стало бы «уверенным»)."""
    from . import nest

    tt = tokens(item.get("title") or "")
    for a in range(len(tt) - 1, 0, -1):
        prep = next((p for p in HINT_PREPS if _match(tt, a, p)), None)
        if not prep:
            continue
        said = " ".join(t["n"] for t in tt[a + len(prep):] if not ctx.person([t["n"]]) and not ctx.project([t["n"]]))
        got = nest.rank(conn, user, said, (item.get("task") or {}).get("project_id"),
                        (item.get("task") or {}).get("person_id"), str(item["task"]["id"]))
        return {"id": got["why_id"], "num": got["num"], "title": got["title"], "word": "В"} if got["sure"] else None
    return None


def _person_twin(conn, user: str, item: dict, ctx: Ctx) -> dict | None:
    """У человека дела уже есть открытое дело с теми же основами слов, не встречное (отладка 16.10, запись 5: дубль к
    делу того же человека): кнопка «Внутрь «…»» — новое встанет шагом внутрь того, проект и место — от него. Имя самого
    человека основой не считается: «Позвонить Ивану» и «Отправить Ивану договор» — не дубли. Решает nest.rank (только
    дела этого человека)."""
    from . import nest

    t = item.get("task") or {}
    pid = t.get("person_id")
    if not pid:
        return None
    p = _person_row(conn, pid)
    names = [w for w in people.words(f"{p['name']} {p.get('short') or ''}") if len(w) >= 3] if p else []
    said = " ".join(w for w in people.words(t.get("title") or "") if not any(people.same(w, x) for x in names))
    # Встречные дела — не дубли (правило 17): «Ждёт от тебя Иван: прислать модель» и «Иван: прислать модель» (жду от
    # него) — сквозной захвата, replay 16.10: такие пары давали «Внутрь «…»». «Позвонить Ольге» (ждёт от тебя) и
    # «позвонить Ольге на неделе» (своё) — один звонок: дубль.
    got = nest.rank(conn, user, said, None, None, str(t["id"]), only_person=str(pid), waiting=t.get("ball") == "waiting")
    if not got["sure"]:
        return None
    return {"id": got["why_id"], "num": got["num"], "title": got["title"], "word": "Внутрь"}


def _number_kids(conn, items: list[dict]) -> None:
    """Два и больше новых дела внутри одного родителя из одной фразы — места 1, 2, 3… по порядку (как «Раньше» /
    «Позже»): заведены одним запросом с одним временем, и без номеров порядок держался бы только на номерах дел."""
    from . import store

    by: dict[str, int] = {}
    for x in items:
        tid, why = (x.get("task") or {}).get("id"), (x.get("fields") or {}).get("why_id")
        if tid and why and (x.get("nest") or {}).get("kind") in ("task", "new"):
            by[str(why)] = by.get(str(why), 0) + 1
    for why, n in by.items():
        if n < 2:
            continue
        try:
            with conn.transaction():
                kids = conn.execute(
                    "SELECT t.id, t.pos FROM tasks.krug k JOIN tasks.tasks t ON t.id = k.id WHERE k.why_id = %s "
                    "AND k.kind = 'task' AND NOT k.goal AND t.status = 'open' ORDER BY t.pos NULLS LAST, t.created_at, t.num",
                    (why,)).fetchall()
                for k, row in enumerate(kids, 1):
                    if row["pos"] != k:
                        store._update(conn, "tasks.tasks", {"id": row["id"]}, {"pos": k})
        except Exception:  # noqa: BLE001 — места — удобство, не запись: дела уже легли
            log.exception("захват: места дел внутри")


def apply(conn, user: str, items: list[dict], ref: str, source: str, ctx: Ctx, hints: bool = False) -> list[dict]:
    """Корзины → записи в Делах, каждая своей точкой сохранения: упавшая не роняет соседей. У каждой — строка и кнопки.
    Родитель «^k» ложится раньше своих детей (вагон B); не лёг — дети отдельно. hints — фраза разложена правилом: у
    плоского дела ищется «В «X»» по хвосту названия (`_tail_hint`); «Внутрь «…»» к похожему делу того же человека —
    у любого плоского дела (`_person_twin`)."""
    from . import store

    items = [dict(x) for x in items]
    out: list = [None] * len(items)
    laid: dict[int, str] = {}
    for i in _create_order(items):
        item = items[i]
        nest_ = item.get("nest") or {}
        if nest_.get("kind") == "new":
            if nest_.get("at") not in laid:
                item = _unnest(item, ctx, f"«{nest_.get('title') or ''}» не легло — завёл отдельно")
            else:
                item["nest"] = {**nest_, "after": nest_["at"] > i}
        try:
            with conn.transaction():
                item = _auto_client(item, ctx)
                item = _apply_one(conn, user, item, ref, source, ctx, i)
                if item.get("twins") and not _has_person(item) and item["bucket"] in ("note", "did"):
                    _ask_who(conn, user, item, ref, i, ctx.now)
        except (store.OpError, CaptureError) as e:
            item = {"bucket": "error", "error": str(e), "title": item.get("title") or item.get("text"), "was": item}
        except store.PERMANENT as e:
            item = {"bucket": "error", "error": store._db_error(e), "title": item.get("title") or item.get("text"), "was": item}
        if item["bucket"] in DEED_BUCKETS and (item.get("task") or {}).get("id"):
            laid[i] = str(item["task"]["id"])
            if not (item.get("fields") or {}).get("why_id"):
                try:
                    with conn.transaction():
                        hint = (_tail_hint(conn, user, item, ctx) if hints else None) or _person_twin(conn, user, item, ctx)
                    if hint:
                        item["into_hint"] = hint
                except Exception:  # noqa: BLE001 — кнопка-подсказка, не запись: дело уже легло
                    log.exception("захват: подсказка «В «…»»")
        out[i] = item
    _number_kids(conn, out)
    for item in out:
        item["line"] = line_of(conn, item, ctx.now)
        item["chips"] = chips_of(item) if item["bucket"] != "error" else []
    return out


def head_of(items: list[dict], now: dt.datetime) -> str:
    """Одна строка на всю фразу: одна корзина — её строка; несколько — «Разложил 3: …»."""
    if not items:
        return "Ничего не разложил"
    if len(items) == 1:
        return items[0]["line"]
    # Все легли внутрь одного дела (вагон B, §2.4): «Завёл 3 внутри «КП Ромашке»: собрать цифры, согласовать, отправить».
    nests = [_nested(x) for x in items]
    if all(nests) and len({n.get("why_id") for n in nests}) == 1 and nests[0]["kind"] != "new":
        whats = ", ".join(_short(_lowfirst(str(x["task"].get("title") or "")), 40) for x in items)
        return f"Завёл {len(items)} внутри «{_short(nests[0].get('title') or '', 60)}»: {whats}"
    return f"Разложил {len(items)}: " + " · ".join(short_of(x, now) for x in items)


# ── Операции и вид ──────────────────────────────────────────────────────


FROM = ("say", "d", "z", "web", "pc")
LANES = ("rule", "auto")


def _clean_ref(v) -> str:
    s = "".join(ch for ch in str(v or "") if ch.isalnum() or ch in "-_")[:64]
    return s or str(uuid.uuid4())


def _said_now(op: dict, server_now: dt.datetime) -> dt.datetime:
    """«Сейчас» фразы — когда сказано (телефон без связи держит очередь): не позже сервера и не старше суток."""
    from . import store

    got = store._instant(op.get("said_at"))
    if got and server_now - dt.timedelta(days=1) <= got <= server_now + dt.timedelta(minutes=2):
        return got.astimezone(MSK)
    return server_now.astimezone(MSK)


def _result(row: dict) -> dict:
    """Итог захвата по строке наговорки — ответ операции, вида capture и повтора."""
    from . import store

    r = dict(row.get("capture_result") or {})
    status = {"rule": "done", "model": "done", "pending": "pending", "error": "error"}.get(row.get("capture"), "none")
    out = {"ref": row["id"][len(REF_PREFIX):] if str(row["id"]).startswith(REF_PREFIX) else row["id"], "status": status,
           "text": row.get("text"), **r}
    return store.jsonable(out)


def _source(frm: str) -> tuple[str, str]:
    """(источник дела, источник наговорки)."""
    return ("web", "web") if frm == "web" else ("voice", "phone")


def op_capture_say(conn, user, op):
    """capture.say {text, ref, lane, from, said_at, hint} — фраза в Дела одной дверью.

    Правило узнало — записано сразу, ответ — строка и кнопки. Нет: lane «rule» (телефон параллельно спрашивает свою
    развилку) — ничего не пишем, status «none»; lane «auto» — наговорка ждёт модели (pending), строка «Записал —
    раскладываю», фоновый разбор будится. Повтор с тем же ref — прежний итог. open_card — строка веба при открытой
    карточке дела (ask.rule_first): узнанное, что скорее про открытое дело, правило не берёт (open_doubt)."""
    from . import store

    text = " ".join(str(op.get("text") or "").split())
    if not text:
        raise store.OpError("захват: пусто — нечего раскладывать")
    if len(text) > MAX_INPUT:
        raise store.OpError(f"захват: длиннее {MAX_INPUT} знаков — раздели на части")
    ref = _clean_ref(op.get("ref"))
    did_ = REF_PREFIX + ref
    lane = op.get("lane") if op.get("lane") in LANES else "auto"
    frm = op.get("from") if op.get("from") in FROM else "say"
    have = conn.execute("SELECT * FROM tasks.dictations WHERE id = %s", (did_,)).fetchone()
    if have:
        return {"capture": _result(have)}
    helper = helper_of(conn, user)
    if helper:
        return _to_helper(conn, user, op, text, ref, lane, frm, helper)
    server_now = conn.execute("SELECT now() AS n").fetchone()["n"]
    now = _said_now(op, server_now)
    started = time.monotonic()
    ctx = Ctx(conn, user, now)
    got = rule(conn, user, text, now, ctx)
    if got is not None and op.get("open_card"):
        why = open_doubt(got)
        if why:
            log.info("правило при открытой карточке молчит (%s): %s", why, _short(text, 60))
            got = None
    source, dsource = _source(frm)
    hint = str(op.get("hint") or "")[:4000] or None
    if got is None and lane == "rule":
        return {"capture": {"ref": ref, "status": "none", "text": text}}
    store.op_dictation_add(conn, user, {"dictation": {"id": did_, "text": text, "source": dsource,
                                                       "at": now.isoformat()}})
    if got is None:
        res = {"by": None, "head": f"Записал «{_short(text, 40)}» — раскладываю", "items": [], "from": frm}
        conn.execute("UPDATE tasks.dictations SET capture = 'pending', capture_result = %s, capture_from = %s, "
                     "capture_hint = %s WHERE id = %s", (Jsonb(res), frm, hint, did_))
        WAKE.set()
        row = conn.execute("SELECT * FROM tasks.dictations WHERE id = %s", (did_,)).fetchone()
        return {"capture": _result(row)}
    items = apply(conn, user, got["items"], ref, source, ctx, hints=True)
    res = {"by": "rule", "form": got["form"], "ms": int((time.monotonic() - started) * 1000),
           "head": head_of(items, now), "items": items, "from": frm, "at": now.isoformat()}
    conn.execute("UPDATE tasks.dictations SET capture = 'rule', capture_result = %s, capture_from = %s, capture_hint = %s "
                 "WHERE id = %s", (Jsonb(store.jsonable(res)), frm, hint, did_))
    row = conn.execute("SELECT * FROM tasks.dictations WHERE id = %s", (did_,)).fetchone()
    log.info("захват правилом %s: %s → %s (%d мс)", got["form"], _short(text, 60), [x["bucket"] for x in items], res["ms"])
    return {"capture": _result(row)}


def view_capture(conn, user, ref=None, **_):
    """capture?ref= — итог захвата: телефон и веб спрашивают, пока модель раскладывает (pending → done / error)."""
    from . import store

    if not ref:
        raise store.OpError("нужен ref")
    row = conn.execute("SELECT * FROM tasks.dictations WHERE id = %s", (REF_PREFIX + _clean_ref(ref),)).fetchone()
    if not row:
        return {"capture": {"ref": ref, "status": "none"}}
    return {"capture": _result(row)}


# ── Поправка одним касанием ─────────────────────────────────────────────


def _at_option(code: str, now: dt.datetime) -> dt.datetime:
    today = now.date()
    if code == "hour":
        return (now + dt.timedelta(hours=1)).replace(second=0, microsecond=0)
    if code == "evening":
        d = today if now.hour < DEFAULT_EVENING[0] else today + dt.timedelta(days=1)
        return dt.datetime(d.year, d.month, d.day, *DEFAULT_EVENING, tzinfo=MSK)
    if code == "tomorrow":
        d = today + dt.timedelta(days=1)
        return dt.datetime(d.year, d.month, d.day, *MORNING, tzinfo=MSK)
    if code == "monday":
        d = next_monday(today)
        return dt.datetime(d.year, d.month, d.day, *MORNING, tzinfo=MSK)
    got = remind.local_iso(code)
    if got:
        return remind.at_of(got)
    raise CaptureError(f"время: не понял «{code}»")


def _run(conn, user, op: dict) -> dict:
    """Одна операция Дел внутри поправки — тем же обработчиком, что /api/ops; отказ — словами."""
    from . import store

    h = store.HANDLERS.get(op["op"])
    return h(conn, user, op)


def _set_task(conn, user, item: dict, set_: dict) -> dict:
    t = _run(conn, user, {"op": "task.set", "id": item["task"]["id"], "set": set_})["task"]
    item["task"] = _snap(t)
    return item


def _undo_all(conn, user, item: dict) -> None:
    for o in item.get("undo") or []:
        try:
            with conn.transaction():
                _run(conn, user, o)
        except Exception as e:  # noqa: BLE001 — уже отменено руками: дальше по списку
            log.info("захват: отмена %s — %s", o.get("op"), e)


def _bucket_of(t: dict, today: dt.date) -> str:
    """Корзина дела по его полям — после «Вынуть» / «В «X»» (дело могло получить срок родителя или потерять его)."""
    if t.get("kind") == "remind":
        return "remind" if t.get("remind_at") else "place"
    due = str(t.get("due_date") or "")[:10]
    if due and (t.get("remind_at") or t.get("remind_place")):
        return "task_remind"
    if str(t.get("focus_on") or "")[:10] == today.isoformat():
        return "now"
    if due:
        return "today" if due == today.isoformat() else "day"
    if t.get("ball") in ("waiting", "agenda"):
        return t["ball"]
    if t.get("owed"):
        return "owed"
    return "back" if t.get("back_on") else "inside"


def _move_nest(conn, user, item: dict, to: str, op: dict, ctx: Ctx) -> dict:
    """«Вынуть» / «Отдельно» (out) — why_id null; дело без срока и без «потом» — «потом» (вернётся само, а не потеряется
    плоским без дня). «В «X»», «Другое ▾», «Вложить в… ▾» (into с at, into:<id>) — why_id X (nest.resolve: своё, открытое,
    не напоминание, без петли) и срок от X, если своего нет (nest.step_due; «потом» тогда снимается) — §2.4."""
    from . import nest, store

    tid = str(item["task"]["id"])
    row = store.task_by(conn, tid)
    nest_ = item.get("nest") or {}
    pool = [*(nest_.get("cands") or []), *([item["into_hint"]] if item.get("into_hint") else [])]
    if to == "out":
        if not row.get("why_id") and not row.get("why_goal"):
            raise CaptureError("дело и так само по себе")
        set_ = {"why_id": None}
        if not row.get("due_date") and not row.get("back_on") and str(row.get("focus_on") or "")[:10] != ctx.today.isoformat():
            set_["back_on"] = default_back(ctx.today).isoformat()
        item = _set_task(conn, user, item, set_)
        was = {"id": nest_.get("why_id"), "num": nest_.get("num"), "title": nest_.get("title")} if nest_.get("why_id") else None
        cands = [c for c in [was, *pool] if c and c.get("id")]
        return {**item, "bucket": _bucket_of(item["task"], ctx.today), "into_hint": None,
                "nest": {"kind": "out", "said": nest_.get("said") or "", "cands": cands} if cands else None}
    target = str(op.get("at") or "") if to == "into" else to[len("into:"):]
    par = store.task_by(conn, target) if target else None
    if not par:
        raise CaptureError("такого дела нет или оно не видно — куда класть, не понял")
    got = nest.resolve(conn, user, f"#{par['num']}", [], {"id": tid})
    if not got.get("sure"):
        raise CaptureError(got.get("error") or "туда не положить")
    set_ = {"why_id": got["why_id"]}
    if not row.get("due_date") and nest.deed(par):
        due = nest.step_due(par, ctx.today)
        if due:
            set_.update(due_date=due.isoformat(), back_on=None, back_said=None)
    item = _set_task(conn, user, item, set_)
    cands = [c for c in pool if c.get("id") and str(c["id"]) != str(par["id"])]
    return {**item, "bucket": _bucket_of(item["task"], ctx.today), "into_hint": None,
            "nest": {"kind": got["kind"], "why_id": str(par["id"]), "num": par["num"], "title": par["title"],
                     "said": nest_.get("said") or "", "cands": cands}}


def _move(conn, user, item: dict, to: str, op: dict, ctx: Ctx, ref: str, source: str, i: int) -> dict:
    from . import did, store

    b = item["bucket"]
    today = ctx.today.isoformat()
    if to == "cancel":
        _undo_all(conn, user, item)
        return {**item, "bucket": "cancelled", "was_line": item.get("line"), "undo": []}
    if b in TASK_BUCKETS and item.get("task"):
        # Дело могли поправить мимо пилюли (кнопка уведомления «Через час», карточка): кнопка работает с ним, каким оно
        # стало, а не со снимком захвата (сквозной тест 15.10.2026: «Через час», потом «Это дело» — дело ложилось на
        # день прежнего напоминания, а напоминание — на сегодня).
        fresh = store.task_by(conn, str(item["task"]["id"]))
        if fresh:
            item = {**item, "task": _snap(fresh)}
            if fresh["status"] != "open":
                raise CaptureError("дело уже " + ("сделано" if fresh["status"] == "done" else "отменено")
                                   + " — поправь в самом деле")
        clear_back = {"back_on": None, "back_said": None}
        if to in ("out", "into") or to.startswith("into:"):
            return _move_nest(conn, user, item, to, op, ctx)
        if to == "no_client":  # клиента поставило правило по человеку (запись 5) — снять одним касанием
            if not item.get("client_auto"):
                raise CaptureError("клиента ставил не захват — поправь в самом деле")
            set_ = {"project_id": None}
            if item["task"].get("deal_id"):
                set_["deal_id"] = None
            item = _set_task(conn, user, item, set_)
            return {**item, "client_auto": None}
        if to == "mine":  # «Просто дело»: повестка не то — дело Саши «потом» (запись 19)
            d = default_back(ctx.today, "")
            item = _set_task(conn, user, item, {"kind": "task", "ball": "mine", "back_on": d.isoformat(), "back_said": None})
            return {**item, "bucket": "back" if not item["task"].get("due_date") else "day", "agenda_with": None}
        if to == "time":
            at = _at_option(str(op.get("at") or "hour"), ctx.now)
            item = _set_task(conn, user, item, {"remind_at": remind.iso(at), "remind_place": None})
            return {**item, "bucket": "remind" if item["task"].get("kind") == "remind" else "task_remind"}
        if to == "task":  # напоминание → дело на день напоминания, напоминание остаётся
            at = remind.at_of(item["task"]["remind_at"]) if item["task"].get("remind_at") else ctx.now
            item = _set_task(conn, user, item, {"kind": "task", "due_date": at.date().isoformat()})
            return {**item, "bucket": "task_remind"}
        if to == "remind":  # дело с напоминанием → только напомнить
            item = _set_task(conn, user, item, {"kind": "remind", "due_date": None, "due_time": None, **clear_back})
            return {**item, "bucket": "remind" if item["task"].get("remind_at") else "place"}
        if to == "today":
            item = _set_task(conn, user, item, {"kind": "task", "due_date": today, "focus_on": None, **clear_back})
            return {**item, "bucket": "today", "now_full": False}
        if to == "now":
            item = _set_task(conn, user, item, {"kind": "task", "focus_on": today, **clear_back})
            n = conn.execute("SELECT count(*) AS n FROM tasks.tasks WHERE owner_id = %s AND status = 'open' "
                             "AND focus_on = crm.today()", (user,)).fetchone()["n"]
            return {**item, "bucket": "now", "now_n": n, "now_full": False}
        if to == "back":
            d = default_back(ctx.today, "")
            item = _set_task(conn, user, item, {"kind": "task", "due_date": None, "due_time": None, "focus_on": None,
                                                "back_on": d.isoformat(), "back_said": None})
            return {**item, "bucket": "back"}
    if to == "person" and b in ("note", "did"):
        pid = str(op.get("person_id") or "")
        if not any(c["id"] == pid for c in item.get("twins") or []):
            raise CaptureError("такого человека в вопросе не было")
        _close_ask(conn, user, item, pid, op.get("_ask"))
        undo = [o for o in item.get("undo") or [] if o.get("id") != item.get("ask_id")]
        if b == "note":
            client = ctx.client_of(pid)
            set_ = {"person_ids": [pid], **({"project_id": client} if client else {})}
            _run(conn, user, {"op": "interaction.set", "id": item["note_id"], "set": set_})
            item = {**item, "person_id": pid, **({"project_id": client} if client else {}), "twins": None,
                    "undo": undo, "ask_id": None}
            return {**item, "whose": _whose(conn, item)}
        # Сделанное: прежнее дело-основу (без человека) — отменить, и то же сказанное — заново с человеком: закроет его
        # обещание и запишет касание (как если бы тёзок не было).
        _undo_all(conn, user, {**item, "undo": undo})
        new = {"bucket": "did", "title": item.get("title"), "said": item.get("said"),
               "fields": {**(item.get("fields") or {}), "person_id": pid}}
        got = _apply_one(conn, user, new, ref, source, ctx, i)
        return {**got, "twins": None, "ask_id": None}
    if b == "note":
        if to in ("task", "idea"):
            _undo_all(conn, user, item)
            if to == "idea":
                new = {"bucket": "idea", "text": item.get("text"), "project_id": item.get("project_id"),
                       "person_id": item.get("person_id")}
            else:
                p = _person_row(conn, item.get("person_id"))
                who_ = (p["short"] or p["name"]) if p else ""
                new = {"bucket": "waiting" if p else "back",
                       "title": f"{who_}: {item.get('text')}" if p else _cap(item.get("text") or ""),
                       "fields": {"ball": "waiting", "person_id": str(p["id"]),
                                  **({"project_id": item["project_id"]} if item.get("project_id") else {})} if p
                       else {"back_on": default_back(ctx.today).isoformat()}}
            return _apply_one(conn, user, new, ref, source, ctx, i)
    if b == "idea" and to in ("task", "note"):
        if to == "note":
            _undo_all(conn, user, item)
            new = {"bucket": "note", "text": item.get("text"), "project_id": item.get("project_id"),
                   "person_id": item.get("person_id")}
            return _apply_one(conn, user, new, ref, source, ctx, i)
        new = {"bucket": "back", "title": _cap(item.get("text") or ""),
               "fields": {"back_on": default_back(ctx.today).isoformat(),
                          **{k: item[k] for k in ("project_id", "person_id") if item.get(k)}}}
        got = _apply_one(conn, user, new, ref, source, ctx, i)
        _run(conn, user, {"op": "idea.set", "id": item["idea_id"], "set": {"status": "used", "task_id": got["task"]["id"]}})
        got["undo"] = [*got["undo"], {"op": "idea.set", "id": item["idea_id"], "set": {"status": "open", "task_id": None}}]
        return got
    if b == "did" and to == "keep_open":
        d = item.get("did") or {}
        if not d.get("closed"):
            raise CaptureError("закрытого дела нет — нечего возвращать")
        _run(conn, user, {"op": "task.reopen", "id": str(d["closed"])})
        if d.get("comment"):
            try:
                with conn.transaction():
                    _run(conn, user, {"op": "comment.delete", "id": str(d["comment"])})
            except store.OpError:
                pass
        word = did.TOUCH_WORD.get(d.get("touch_kind") or "", "касание")
        left = {"звонок": "записан", "встреча": "записана"}.get(word, "записано")
        d = {**d, "closed": None, "line": f"«{d.get('closed_title')}» оставил открытым · {word} {left}"}
        undo = [o for o in item.get("undo") or [] if o["op"] not in ("task.reopen", "comment.delete")]
        return {**item, "did": d, "undo": undo}
    raise CaptureError(f"так переложить нельзя: {b} → {to}")


def op_capture_move(conn, user, op):
    """capture.move {ref, item, to, at?, person_id?} — поправка одной кнопкой; ответ — новый итог и строка."""
    from . import store

    ref = _clean_ref(op.get("ref"))
    row = conn.execute("SELECT * FROM tasks.dictations WHERE id = %s FOR UPDATE", (REF_PREFIX + ref,)).fetchone()
    if not row or not row.get("capture"):
        raise store.OpError("захват: нет такой записи или она не твоя")
    res = dict(row["capture_result"] or {})
    to = str(op.get("to") or "")
    server_now = conn.execute("SELECT now() AS n").fetchone()["n"]
    ctx = Ctx(conn, user, server_now)
    source = "web" if res.get("from") == "web" else "voice"
    if row["capture"] == "error" or to in ("retry", "back_task"):
        if to == "retry":
            res = {**res, "error": None, "head": f"Записал «{_short(row['text'], 40)}» — раскладываю", "items": []}
            for k in ("sync_at", "tries", "retry_at", "last_error"):  # повтор — фоновому циклу, с чистого счёта
                res.pop(k, None)
            conn.execute("UPDATE tasks.dictations SET capture = 'pending', capture_result = %s WHERE id = %s",
                         (Jsonb(store.jsonable(res)), row["id"]))
            WAKE.set()
        elif to == "back_task":
            items = apply(conn, user, [{"bucket": "back", "title": _cap(_short(row["text"], 300)),
                                        "fields": {"back_on": default_back(ctx.today).isoformat()}}], ref, source, ctx)
            res = {**res, "by": res.get("by") or "button", "error": None, "head": head_of(items, ctx.now), "items": items}
            conn.execute("UPDATE tasks.dictations SET capture = 'model', capture_result = %s WHERE id = %s",
                         (Jsonb(store.jsonable(res)), row["id"]))
        else:
            raise store.OpError("захват не разложен — «Повторить» или «Дело потом»")
        row = conn.execute("SELECT * FROM tasks.dictations WHERE id = %s", (row["id"],)).fetchone()
        return {"capture": _result(row)}
    items = list(res.get("items") or [])
    i = op.get("item", 0)
    if not isinstance(i, int) or isinstance(i, bool) or not 0 <= i < len(items):
        raise store.OpError("захват: нет такой строки")
    try:
        with conn.transaction():
            item = _move(conn, user, dict(items[i]), to, op, ctx, ref, source, i)
    except CaptureError as e:
        raise store.OpError(str(e)) from None
    item["line"] = ("Переложил: " + line_of(conn, item, ctx.now)) if to not in ("cancel",) else line_of(conn, item, ctx.now)
    item["chips"] = chips_of(item)
    items[i] = store.jsonable(item)
    res = {**res, "items": items, "head": head_of(items, ctx.now) if len(items) > 1 else item["line"]}
    conn.execute("UPDATE tasks.dictations SET capture_result = %s WHERE id = %s", (Jsonb(store.jsonable(res)), row["id"]))
    row = conn.execute("SELECT * FROM tasks.dictations WHERE id = %s", (row["id"],)).fetchone()
    return {"capture": _result(row), "item": items[i]}


# ── Модель: то, что правило не узнало ───────────────────────────────────


def capture_block(url: str | None = None) -> str:
    """Блок КОРЗИНЫ: Свод prompt.raznoska_capture (правит владелец без выкладки), запас — файл контракта."""
    if url:
        try:
            with db.session(url, "system", via="capture") as conn:
                row = conn.execute("SELECT body FROM crm.svod WHERE owner_id = crm.owner_id() AND key = %s "
                                   "AND body IS NOT NULL", (CAPTURE_KEY,)).fetchone()
            if row and (row["body"] or "").strip():
                return row["body"]
        except Exception:  # noqa: BLE001
            log.exception("prompt.raznoska_capture из Свода — беру файл контракта")
    return (PROMPTS / "raznoska-capture.txt").read_text(encoding="utf-8")


def with_capture(text: str, block: str) -> str:
    """Блок КОРЗИНЫ — один раз: в правилах уже есть «КОРЗИНЫ» (владелец вписал сам) — не трогаем; иначе перед строкой с
    {TODAY} — в голове промпта под кэшем, как блок дерева (parse.with_tree)."""
    if "КОРЗИНЫ" in text or not block.strip():
        return text
    cut = text.find("{TODAY}")
    if cut < 0:
        return text.rstrip() + "\n\n" + block.strip()
    line = text.rfind("\n", 0, cut) + 1
    return text[:line] + block.strip() + "\n\n" + text[line:]


IDEA_WORD = re.compile(r"(?:^|[\s,.:;!(«])(?:идея|идею|идеи|мысль на будущее)(?:$|[\s,.:;!)»])", re.I)


# Только глаголы речи («сказал», «говорит»), не смысла («хочет», «обещал», «просил»): «Иван хочет скидку» — так и остаётся
# (сквозной тест 16.10.2026: модель отдала заметку «Иван хочет скидку», а срез оставил «скидку»).
_SAID_HEAD = re.compile(r"^(?P<who>[^\s,:]+(?:\s+[^\s,:]+)?)\s+(?P<v>" + "|".join(sorted(SPEECH - SPEECH_TASK, key=len, reverse=True))
                        + r")(?=[\s,:—–-])[\s,:—–-]*(?:что\b[\s,]*)?", re.I)


def _said_off(text: str, ctx: Ctx, person_id: str) -> tuple[str, str | None]:
    """«Иван сказал, что бюджет будет в январе» → («бюджет будет в январе», «Иван»): кто сказал — уже человек заметки,
    как у правила З1 (там же и запись хронологии «Иван: …»). Сквозной тест 15.10.2026: модель клала заметку целиком, и
    строка выходила «Заметка у Ивана Петрова: иван сказал, что …». Говорит не этот человек — текст как есть."""
    m = _SAID_HEAD.match(text)
    if not m:
        return text, None
    got = ctx.person([_n(w) for w in m.group("who").split()])
    if not got or "person" not in got or got["person"]["id"] != person_id:
        return text, None
    rest = text[m.end():].strip(" ,:-—")
    return (rest, m.group("who")) if rest else (text, None)


def _say_bodies(data: dict, ctx: Ctx) -> list[list[str]]:
    """Содержание «что …» дел модели, чьё название начинается с глагола сообщения и адресата («Сказать Ивану, что Ольга
    уезжает…»; тот же разбор, что у правила, — `_said_clause`, глагол первым словом): слова содержания каждого."""
    out = []
    for t in data.get("tasks") or []:
        tt = tokens(" ".join(str(t.get("title") or "").split()))
        said = _said_clause(tt, ctx, within=1)
        if said:
            out.append([w for x in tt[said["at"] + 1:] for w in people.words(x["w"])])
    return out


def _say_body_note(note: str, bodies: list[list[str]]) -> bool:
    """Заметка повторяет содержание одного из этих дел: не меньше трёх значимых слов (от трёх букв), и каждое по основе
    есть в его «что …». Порог — все слова, а не доля."""
    ws = [w for w in people.words(note) if len(w) >= 3]
    if len(ws) < 3:
        return False
    for body in bodies:
        stems = {people.stem(x) for x in body}
        if all(people.stem(w) in stems or any(people.same(w, x) for x in body) for w in ws):
            return True
    return False


def _speakers(text: str, ctx: Ctx) -> tuple[set[str], bool]:
    """Кто во фразе говорит: «Иван сказал, что …», «как сообщила Ольга Тестова», «Иван пишет…» — id карточек рядом с
    глаголом речи (SAID_BY: слово-два до него или после). Второе — глагол речи есть, а кто — не узнали (местоимение,
    тёзки, человека нет в справочнике): тогда отсев «содержание дела» не режет ничего."""
    tt = tokens(text)
    ids: set[str] = set()
    unknown = False
    for i, t in enumerate(tt):
        if t["n"] not in SAID_BY:
            continue
        found = False
        for a, b in ((i - 2, i), (i - 1, i), (i + 1, i + 3), (i + 1, i + 2)):
            if a < 0 or b > len(tt) or a >= b:
                continue
            got = ctx.person(_words_of(tt[a:b]))
            if got and "person" in got:
                ids.add(str(got["person"]["id"]))
                found = True
        unknown = unknown or not found
    return ids, unknown


def _model_date(s: str, today: dt.date) -> dt.date | None:
    try:
        d = dt.date.fromisoformat(str(s or "").strip()[:10])
    except ValueError:
        return None
    return d if today < d <= today + dt.timedelta(days=366) else None


NEAR_MAX = 4  # «Другое ▾» и «Вложить в… ▾» — до четырёх дел


def _near(conn, user: str, project_id=None, person_id=None, exclude: set | None = None, limit: int = NEAR_MAX) -> list[dict]:
    """Свои открытые дела того же проекта (нет проекта — того же человека), свежие первыми: варианты «Вложить в… ▾»,
    когда родителя по словам не нашли, и добор «Другое ▾» к похожим (nest.rank). Не цели и не напоминания."""
    if (not project_id and not person_id) or limit <= 0:
        return []
    col, val = ("project_id", project_id) if project_id else ("person_id", person_id)
    rows = conn.execute(
        f"SELECT id, num, title FROM tasks.v_tasks WHERE owner_id = %s AND status = 'open' AND kind = 'task' "
        f"AND NOT goal AND {col} = %s ORDER BY created_at DESC, num DESC LIMIT %s",
        (user, str(val), limit + len(exclude or ()))).fetchall()
    out = [{"id": str(r["id"]), "num": r["num"], "title": r["title"]} for r in rows if str(r["id"]) not in (exclude or set())]
    return out[:limit]


def _nest_of(inside: str, made: list[str], n: int, fields: dict, ctx: Ctx) -> dict | None:
    """inside дела из ответа модели → куда класть (nest.resolve глазами говорящего): {"kind": task | goal | new | ask
    | none | direction, "said", …}; «» и «-» — None (само по себе). У уверенного — why_id, title, num и cands («Другое ▾»:
    другие похожие и дела того же проекта); неясно — cands (два-три похожих, кнопки «В «…»»); не нашёл — error и cands
    того же проекта («Вложить в… ▾»)."""
    from . import nest

    got = nest.resolve(ctx.conn, ctx.user, inside, made,
                       {"id": made[n], "project_id": fields.get("project_id"), "person_id": fields.get("person_id")})
    kind = got.get("kind")
    if got.get("sure"):
        if kind in ("keep", "out"):
            return None
        if kind == "direction":
            return {"kind": "direction", "said": inside, "directions": got["directions"]}
        if kind == "new":
            return {"kind": "new", "said": inside, "why_id": got["why_id"]}
        others = [c for c in got.get("cands") or [] if c["id"] != got["why_id"]]
        more = _near(ctx.conn, ctx.user, fields.get("project_id"), fields.get("person_id"),
                     {got["why_id"], *(c["id"] for c in others)}, NEAR_MAX - len(others))
        return {"kind": kind, "said": inside, "why_id": got["why_id"], "num": got.get("num"), "title": got.get("title"),
                "cands": [{k: c[k] for k in ("id", "num", "title")} for c in others + more][:NEAR_MAX]}
    if got.get("cands"):
        return {"kind": "ask", "said": inside, "cands": [{k: c[k] for k in ("id", "num", "title")} for c in got["cands"]]}
    near = _near(ctx.conn, ctx.user, fields.get("project_id"), fields.get("person_id"))
    return {"kind": "none", "said": inside, "error": None if kind == "words" else got.get("error"), "cands": near}


def _model_task(s: dict, par: dict | None, ctx: Ctx, places: list[str]) -> dict:
    """Одно дело ответа модели → корзина. par — родитель (строка дела или поля нового родителя этого же ответа): сначала
    nest_fill, потом корзина (правило 27; вагон B). Без родителя — прежние корзины, слово в слово."""
    t, title, ball, today = s["t"], s["title"], s["ball"], ctx.today
    fields = dict(s["fields"])
    nest_ = s.get("nest")
    if t.get("done"):
        return {"bucket": "did", "title": title, "said": title,
                "fields": {"ball": "waiting" if ball == "waiting" else "mine",
                           **{k: v for k, v in fields.items() if k in ("person_id", "project_id", "notes")}}}
    fields["ball"] = ball
    due = (t.get("due") or "").strip()
    due_d = None
    if re.fullmatch(r"\d{4}-\d{2}-\d{2}", due):
        try:
            due_d = dt.date.fromisoformat(due)
        except ValueError:
            due_d = None
    due_time = remind.norm_time(t.get("due_time")) if due_d else None
    at = remind.local_iso(t.get("remind_at"))
    said_place = (t.get("remind_place") or "").strip()
    place = "" if at else remind.match_place(said_place, places)
    if nest_ and nest_["kind"] == "direction":
        fields["directions"] = nest_["directions"]
    if par is not None and nest_ and nest_["kind"] in ("task", "goal", "new"):
        return _nested_task(title, fields, nest_, par, t, ball, due_d, due_time, at, place, said_place, today)
    if at or place:
        at_t = remind.at_of(at) if at else None
        at_d = at_t.date() if at_t else None
        # Свой срок — только другой день или другой час, чем у напоминания. «в 12 … не забыть»: модель ставит и
        # срок с часом 12:00, и напоминание в 12:00 — это один миг, то есть напоминание, а не дело в куче
        # (сквозной тест 15.10.2026: легло «Дело на завтра … напомню завтра в 12:00»).
        same = bool(at_t) and due_d == at_d and (not due_time or due_time == at_t.strftime("%H:%M"))
        own_due = due_d and not same
        if place and not own_due:
            return _with_nest({"bucket": "place", "title": title,
                               "fields": {**fields, "kind": "remind", "remind_place": place}}, nest_)
        if at and not own_due:
            return _with_nest({"bucket": "remind", "title": title,
                               "fields": {**fields, "kind": "remind", "remind_at": at}}, nest_)
        fields.update({"remind_at": at} if at else {"remind_place": place})
        fields["due_date"] = due_d.isoformat()
        if due_time:
            fields["due_time"] = due_time
        return _with_nest({"bucket": "task_remind", "title": title, "fields": fields}, nest_)
    if said_place:
        fields["notes"] = (fields.get("notes", "") + "\n" + remind.place_note(said_place)).strip()
    if t.get("now") and ball in ("mine", "owed"):
        return _with_nest({"bucket": "now", "title": title, "fields": {**fields, "focus_on": today.isoformat()}}, nest_)
    if due_d:
        fields["due_date"] = due_d.isoformat()
        if due_time:
            fields["due_time"] = due_time
        return _with_nest({"bucket": "today" if due_d == today else "day", "title": title, "fields": fields}, nest_)
    if ball in ("waiting", "owed", "agenda"):
        return _with_nest({"bucket": ball, "title": title, "fields": fields}, nest_)
    back = _model_date(t.get("back") or "", today) or default_back(today, "")
    return _with_nest({"bucket": "back", "title": title, "fields": {**fields, "back_on": back.isoformat()}}, nest_)


def _with_nest(item: dict, nest_: dict | None) -> dict:
    """Дело стоит отдельно, хоть inside и было сказано: неясно (ask) или не нашёл (none) — для строки и кнопок."""
    if nest_ and nest_["kind"] in ("ask", "none"):
        item["nest"] = nest_
    return item


def _nested_task(title: str, fields: dict, nest_: dict, par: dict, t: dict, ball: str, due_d, due_time, at: str,
                 place: str, said_place: str, today: dt.date) -> dict:
    """Дело внутри родителя: «Зачем» — родитель, сказанное — своё (срок, время, «Сейчас», напоминание), остальное —
    nest_fill (проект, сделка, человек, срок родителя), и только потом корзина. Напоминание — дело с напоминанием
    внутри: день — день напоминания (сказан), у места — срок родителя. Своего срока нет и у родителя нет — корзина
    inside («потом» не ставим: дело вернётся с родителем); «потом» модель назвала сама — так и есть."""
    from . import nest

    fields["why_id"] = nest_["why_id"]
    fields.pop("why_auto", None)
    if due_d:
        fields["due_date"] = due_d.isoformat()
        if due_time:
            fields["due_time"] = due_time
    if at or place:
        if at:
            fields["remind_at"] = at
            if not due_d:
                fields["due_date"] = remind.at_of(at).date().isoformat()
        else:
            fields["remind_place"] = place
        nest.nest_fill(fields, par, today)
        return {"bucket": "task_remind" if fields.get("due_date") else "inside", "title": title, "fields": fields,
                "nest": nest_}
    if said_place:
        fields["notes"] = (fields.get("notes", "") + "\n" + remind.place_note(said_place)).strip()
    now = bool(t.get("now")) and ball in ("mine", "owed")
    if now:
        fields["focus_on"] = today.isoformat()
    nest.nest_fill(fields, par, today)
    if now:
        bucket = "now"
    elif fields.get("due_date"):
        bucket = "today" if str(fields["due_date"])[:10] == today.isoformat() else "day"
    elif ball in ("waiting", "owed", "agenda"):
        bucket = ball
    else:
        back = _model_date(t.get("back") or "", today)
        if back:
            fields["back_on"] = back.isoformat()
        bucket = "back" if back else "inside"
    return {"bucket": bucket, "title": title, "fields": fields, "nest": nest_}


def from_model(data: dict, index: dict, text: str, ctx: Ctx, places: list[str], defaults: dict | None = None) -> list[dict]:
    """Ответ модели → корзины. Корзину выбирает код по полям, не модель (spec-0 §2.2):
    done — сделано; напоминание без своего срока (или срок — день напоминания без часа) — remind; напоминание и свой
    срок — дело с напоминанием; now — «Сейчас»; срок — на день; waiting / owed / agenda без срока — свои группы;
    остальное — «потом» (back из слов модели или правилом). Идея без слова «идея» — дело «потом».

    Вложенность голосом (вагон B, 16.10.2026; PLAN §2.1–2.4): inside дела — «» (само по себе), «^k» (k-е дело этого же
    ответа — новый родитель) или слова родителя — решает nest.resolve (одно место с строкой Claude). Сначала родитель и
    nest_fill (проект, сделка, человек и срок от родителя; названное сильнее), потом корзина: «потом» не перебивает
    срок родителя, дело внутри без своего срока — корзина inside (вернётся с родителем, не своей строкой «Вернулось»).
    Напоминание с родителем — дело с напоминанием внутри (task_remind): само напоминание не вкладывается. Родитель
    словами неясен (два похожих) — дело стоит отдельно, кнопки «В «A»» / «В «B»»; не нашёл — отдельно, «Вложить в…»."""
    from . import parse

    items: list[dict] = []
    today = ctx.today
    defaults = defaults or {}
    idea_said = bool(IDEA_WORD.search(text or ""))
    tasks_in = [t for t in data.get("tasks") or [] if isinstance(t, dict)]
    titles = [" ".join(str(t.get("title") or "").split())[:500] for t in tasks_in]
    # Свои id новым заранее: «^k» ссылается на новое из этого же ответа, родитель ложится раньше детей (apply).
    made = [str(uuid.uuid4()) if title else "" for title in titles]
    specs: list[dict | None] = []
    for n, t in enumerate(tasks_in):
        title = titles[n]
        if not title:
            specs.append(None)
            continue
        fields: dict = {}
        pid = parse._one(index, "projects", t.get("project") or "") or defaults.get("project_id")
        if pid:
            fields["project_id"] = str(pid)
        person = parse._one(index, "people", t.get("person") or "") or (defaults.get("person_id") if not t.get("person") else None)
        if not person and t.get("person"):
            got = ctx.person(people.words(t["person"])[:2])
            if got and "person" in got:
                person = got["person"]["id"]
        if person:
            fields["person_id"] = str(person)
        ball = t.get("ball") or "mine"
        ball = ball if (ball in ("mine", "owed") or person) else "mine"
        notes = (t.get("notes") or "").strip()
        if notes:
            fields["notes"] = notes
        if int(t.get("estimate_min") or 0) > 0:
            fields["estimate_min"] = int(t["estimate_min"])
        if isinstance(t.get("goal"), int) and t["goal"] > 0:
            fields["why_auto"] = t["goal"]
        spec = {"n": n, "t": t, "title": title, "fields": fields, "ball": ball, "person": person}
        if not t.get("done"):
            inside = " ".join(str(t.get("inside") or "").split())
            if inside:
                spec["nest"] = _nest_of(inside, made, n, fields, ctx)
        specs.append(spec)
    # «^k» — номер дела ответа: родитель должен быть делом этого же ответа (не сделанным и не пустым).
    for s in specs:
        nest_ = (s or {}).get("nest")
        if nest_ and nest_["kind"] == "new":
            k = made.index(nest_["why_id"]) if nest_["why_id"] in made else -1
            par = specs[k] if 0 <= k < len(specs) else None
            if not par or par["t"].get("done") or k == s["n"]:
                s["nest"] = {"kind": "none", "said": nest_["said"], "error": f"«{nest_['said']}»: в этом ответе нет "
                                                                              "такого дела — завёл отдельно"}
            else:
                nest_["at"], nest_["title"] = k, par["title"]
    # Родители — раньше детей (сначала nest_fill от родителя, потом корзина ребёнка); по кругу — отдельно.
    built: dict[int, dict] = {}
    waiting = [s for s in specs if s]
    while waiting:
        ready = [s for s in waiting if not ((s.get("nest") or {}).get("kind") == "new" and s["nest"]["at"] not in built)]
        if not ready:
            s = waiting[0]
            s["nest"] = {"kind": "none", "said": s["nest"]["said"], "error": "«внутри» по кругу — завёл отдельно"}
            ready = [s]
        for s in ready:
            par = None
            nest_ = s.get("nest") or {}
            if nest_.get("kind") == "new":
                pb = built[nest_["at"]]
                if pb["bucket"] not in DEED_BUCKETS or (pb.get("fields") or {}).get("kind") == "remind":
                    s["nest"] = {"kind": "none", "said": nest_["said"],
                                 "error": f"«{nest_['title']}» — напоминание, в него не вкладывают — завёл отдельно"}
                else:
                    pb.setdefault("fields", {})["id"] = made[nest_["at"]]
                    par = pb["fields"]
            elif nest_.get("kind") in ("task", "goal"):
                from . import store

                par = store.task_by(ctx.conn, nest_["why_id"])
                if not par:
                    s["nest"] = {"kind": "none", "said": nest_["said"], "error": "родителя не видно — завёл отдельно"}
            built[s["n"]] = _model_task(s, par, ctx, places)
            waiting.remove(s)
    at_item: dict[int, int] = {}
    for n in sorted(built):
        at_item[n] = len(items)
        items.append(built[n])
    for x in items:
        nest_ = x.get("nest")
        if nest_ and nest_.get("kind") == "new":
            nest_["at"] = at_item[nest_["at"]]
    # Заметка = содержание дела (отладка 16.10.2026, записи 6–7; по замечаниям проверяющего, eve-review.md): «сказать
    # Ивану, что Ольга уезжает на следующей неделе» модель клала делом у Ивана (верно) И заметкой «Ольга уезжает на
    # следующей неделе» у Ольги, и Саша прочёл это как «записал в карточку CRM, а не дело». Такую заметку не кладём, только
    # если всё сразу: (1) дело этого же ответа начинается с глагола сообщения и адресата («Сказать / передать / напомнить
    # Ивану, что …»), (2) все значимые слова заметки — из его «что …», (3) заметка не у того, кто во фразе «сказал /
    # сообщил / написал / говорит» (и не у его клиента без человека): «Иван сказал, что бюджет утвердят в январе —
    # передать Ольге» — заметка у Ивана настоящая, её не режем никогда; глагол речи есть, а кто — не узнали, — не режем
    # ничего. «Проверить в понедельник, что смета будет готова» — не сообщение: заметка «Смета будет готова в
    # понедельник» остаётся.
    bodies = _say_bodies(data, ctx) if data.get("notes") else []
    speakers: tuple[set[str], bool] | None = None
    for n in data.get("notes") or []:
        text_ = " ".join(str(n.get("text") or "").split())
        if not text_:
            continue
        pid = parse._one(index, "projects", n.get("project") or "") or defaults.get("project_id")
        person = parse._one(index, "people", n.get("person") or "")
        said_by = None
        if person:
            text_, said_by = _said_off(text_, ctx, str(person))
        if bodies and not said_by and _say_body_note(text_, bodies):
            speakers = speakers or _speakers(text or "", ctx)
            ids, unknown = speakers
            theirs = (str(person) in ids) if person else bool(pid) and str(pid) in {ctx.client_of(x) for x in ids}
            if not unknown and not theirs:
                log.info("захват: заметка = содержание дела, не кладу: %s", _short(text_, 60))
                continue
        item = {"bucket": "note", "text": text_}
        if said_by:
            item.update(summary=f"{_cap(said_by)}: {text_}", person_said=said_by)
        if person:
            item["person_id"] = str(person)
            client = ctx.client_of(str(person)) if not pid else None
            if client:
                item["project_id"] = client
        if pid:
            item["project_id"] = str(pid)
        items.append(item)
    for x in data.get("ideas") or []:
        text_ = " ".join(str(x.get("text") or "").split())
        if not text_:
            continue
        pid = parse._one(index, "projects", x.get("project") or "")
        person = parse._one(index, "people", x.get("person") or "")
        if idea_said:
            item = {"bucket": "idea", "text": text_}
            if pid:
                item["project_id"] = str(pid)
            if person:
                item["person_id"] = str(person)
        else:  # слова «идея» нет — сказанное — решение: дело «потом»
            item = {"bucket": "back", "title": _cap(text_),
                    "fields": {"back_on": default_back(today).isoformat(),
                               **({"project_id": str(pid)} if pid else {}), **({"person_id": str(person)} if person else {})}}
        items.append(item)
    return items


def schema() -> dict:
    """Схема ответа захвата: схема разбора надиктовки (raznoska.schema.json) плюс now, back, done у дела и ideas наверху.
    Отдельным файлом: общая схема — контракт телефона с примером ответа в raznoska.txt (его тест сверяет поля), а блок
    КОРЗИНЫ телефону не нужен — его прежняя Разноска новых полей не ждёт."""
    return json.loads((PROMPTS / "raznoska-capture.schema.json").read_text(encoding="utf-8"))


def ask(cl, model: str, effort: str, system_head: str, user_text: str) -> dict:
    """Один запрос со схемой захвата (schema): голова промпта — под кэшем на 5 минут (фразы идут пачками), дата, время
    и фраза — хвостом сообщения."""
    from . import parse

    with cl.beta.messages.stream(
        model=model,
        max_tokens=16000,
        system=[{"type": "text", "text": system_head, "cache_control": {"type": "ephemeral"}}],
        output_config={"effort": effort, "format": {"type": "json_schema", "schema": schema()}},
        messages=[{"role": "user", "content": user_text}],
        betas=[parse.FALLBACK_BETA],
        fallbacks="default",
    ) as stream:
        msg = stream.get_final_message()
    if msg.stop_reason == "refusal":
        raise llm.paid(CaptureError("Claude отказался разбирать эту фразу"), msg, model)
    if msg.stop_reason == "max_tokens":
        raise llm.paid(CaptureError("фраза слишком длинная для одного разбора — раздели на части"), msg, model)
    body = next((b.text for b in msg.content if getattr(b, "type", "") == "text"), "")
    try:
        data = json.loads(body)
    except ValueError as e:
        raise llm.paid(CaptureError(f"Claude ответил не JSON ({e})"), msg, model) from e
    data["_usage"] = llm.usage_of(msg, model)
    return data


def prompt_parts(url: str, user: str, now: dt.datetime | None = None) -> dict:
    """Голова промпта захвата (правила Свода + дерево + блок КОРЗИНЫ + справочник + места) и хвост — дата и время
    (когда сказано: телефон без связи шлёт фразу позже, «в 12» считается от мига фразы)."""
    from . import parse

    with db.session(url, user, via="capture") as conn:
        cat, index = parse.catalog(conn)
        clock = conn.execute(
            "SELECT crm.today() AS d, to_char(now() AT TIME ZONE 'Europe/Moscow', 'HH24:MI') AS hm").fetchone()
        me = conn.execute("SELECT name, id = crm.owner_id() AS owner FROM crm.users WHERE id = %s", (user,)).fetchone()
        places = remind.places_of(conn, user)
    speaker = "" if not me or me["owner"] else (
        f"\n\nСейчас говорит не Саша, а {me['name']}. Везде выше, где «Саша», читай «{me['name']}»: "
        "mine — дело этого человека, waiting и agenda — от его имени.")
    tree = parse.tree_block(url, user) if me and me["owner"] else ""
    rules = with_capture(parse.with_tree(parse.template(url), tree), capture_block(url))
    rules = rules.replace("{CATALOG}", cat).replace("{PLACES}", remind.places_block(places))
    cut = rules.find("{TODAY}")
    line_at = rules.rfind("\n", 0, cut) + 1 if cut >= 0 else len(rules)
    head, tail = rules[:line_at].rstrip() + speaker, rules[line_at:]
    today, hm = clock["d"], clock["hm"]
    if now is not None:
        today, hm = now.astimezone(MSK).date(), now.astimezone(MSK).strftime("%H:%M")
    tail = tail.replace("{TODAY}", f"{today.isoformat()}, {parse.WD[today.weekday()]}").replace("{NOW}", hm)
    return {"head": head, "tail": tail.strip(), "index": index, "places": places}


def _model_items(url: str, user: str, text: str, hint: str | None, key: str, proxy: str | None, ask_fn,
                 now: dt.datetime, quota: bool = False) -> tuple[list[dict], dict, dict | None]:
    """Модель на фразу: (корзины, указатели справочника, usage). ask_fn(head, user_text) — подмена Claude в тестах.
    quota — фраза идёт к модели первый раз мимо строки веба (фоновый разбор): у не-владельца это один разбор суточного
    предела (guard.quota «parse»), сверх — guard.OverQuota до вызова."""
    from . import parse

    parts = prompt_parts(url, user, now)
    model, effort = llm.route(url, ROUTE)
    user_text = f"{parts['tail']}\n\nНаговор:\n{text}" + (f"\n\nКак телефон слышит имена: {hint}" if hint else "")
    if ask_fn is None:
        if not key:
            raise CaptureError("Claude не настроен: нет ключа в dela.env — сказанное с «напомни», «идея», «потом» "
                               "разложу и так")
        # Защита от петли (аудит №12, правило 24 карты): каждый вызов Claude у Дел — через guard.client; задача
        # «capture» (пороги — общие «*» Свода claude.caps). Стоит — guard.Stopped до вызова: платить нечего.
        cl = guard.client(url, key, proxy, ROUTE)
        ask_fn = lambda h, u: ask(cl, model, effort, h, u)  # noqa: E731
    if quota and not guard.blocked(url, ROUTE):
        # Суточный предел не-владельцу (аудит №12, правило 24; поезд 16.10.2026 — стык вагонов 1 и 4): «Д», «сказать»,
        # «З» и «Повторить» Наташи и Алёны — разбор моделью на сервере, как /api/parse: один разбор user_day.parse на
        # фразу. Владелец и службы — без предела (guard.quota сам). Защита стоит — предел не тратим: вызов и так не уйдёт.
        guard.quota(url, user, "parse")
    try:
        data = ask_fn(parts["head"], user_text)
    except CaptureError as e:
        llm.account_failed(url, ROUTE, e, model)
        raise
    usage = data.get("_usage")
    llm.account(url, ROUTE, llm.cost(usage, model, url), (usage or {}).get("model") or model, usage=usage)
    return data, parts, usage


def lay_out(url: str, user: str, ref: str, text: str, data: dict, parts: dict, source: str, now: dt.datetime,
            via: str = "capture", actor: str | None = None, defaults: dict | None = None) -> dict:
    """Ответ модели → корзины → записи, итог — в строку наговорки (capture = model)."""
    from . import store

    with db.session(url, user, actor, via) as conn:
        ctx = Ctx(conn, user, now)
        items = from_model(data, parts["index"], text, ctx, parts["places"], defaults)
        if not items:
            items = [{"bucket": "back", "title": _cap(_short(text, 300)),
                      "fields": {"back_on": default_back(ctx.today).isoformat()}}]
        laid = apply(conn, user, items, ref, source, ctx)
        res = {"by": "model", "head": head_of(laid, ctx.now), "items": laid, "at": now.isoformat()}
        conn.execute("UPDATE tasks.dictations SET capture = 'model', capture_result = capture_result || %s WHERE id = %s",
                     (Jsonb(store.jsonable(res)), REF_PREFIX + ref))
        row = conn.execute("SELECT * FROM tasks.dictations WHERE id = %s", (REF_PREFIX + ref,)).fetchone()
    return _result(row)


def _fail(url: str, user: str, ref: str, err: str) -> None:
    from . import store

    res = {"by": "model", "error": err, "head": f"Не разложил: {err} — текст в Делах",
           "items": [], "chips": chips_of({"bucket": "error"})}
    with db.session(url, user, via="capture") as conn:
        conn.execute("UPDATE tasks.dictations SET capture = 'error', capture_result = capture_result || %s WHERE id = %s",
                     (Jsonb(store.jsonable(res)), REF_PREFIX + ref))


RETRY_PAUSES = (5, 15, 45)  # сеть, VPN, перегрузка Claude — повторить через 5, 15, 45 с, потом «не разложил»
WORKERS = 2                 # два разбора разом: три сложные фразы подряд не ждут друг друга по 20–30 с


def _transient(e: Exception) -> bool:
    """Сбой, который проходит сам: нет связи (VPN, прокси), таймаут, 5xx, «перегружен», 429. Отказ, не JSON, нет ключа —
    не проходит (CaptureError), повтор их не спасёт."""
    try:
        import anthropic
    except ImportError:  # pragma: no cover — сервер без SDK
        return False
    if isinstance(e, (anthropic.APIConnectionError, anthropic.APITimeoutError)):
        return True
    code = getattr(e, "status_code", None)
    return isinstance(e, anthropic.APIStatusError) and isinstance(code, int) and (code >= 500 or code in (408, 409, 429))


def _retry_later(url: str, user: str, ref: str, tries: int, err: str) -> None:
    """Оставить наговорку ждать (pending) и повторить через RETRY_PAUSES[tries - 1] секунд."""
    pause = RETRY_PAUSES[min(tries, len(RETRY_PAUSES)) - 1]
    with db.session(url, user, via="capture") as conn:
        conn.execute("UPDATE tasks.dictations SET capture_result = capture_result || jsonb_build_object("
                     "'tries', %s::int, 'retry_at', now() + make_interval(secs => %s), 'last_error', %s::text) "
                     "WHERE id = %s AND capture = 'pending'", (tries, pause, err[:200], REF_PREFIX + ref))


def _last_capture(url: str, user: str, ref: str, at: dt.datetime) -> list[dict]:
    """Что этот человек сказал захвату прямо перед этим (не раньше UNDO_MIN минут до этой фразы) — одной репликой
    разговора для строки Claude: «вынь это из сверки» сразу после «позвонить в банк» — «это» и есть то дело
    (`history.ids` — правило 33): заведённое и поправленное той фразой, кроме отменённого."""
    with db.session(url, user, via="capture") as conn:
        row = conn.execute(
            "SELECT text, capture_result FROM tasks.dictations WHERE owner_id = %s AND id LIKE %s AND id <> %s "
            "AND capture IN ('rule', 'model') AND at <= %s AND at > %s - make_interval(mins => %s) ORDER BY at DESC LIMIT 1",
            (user, REF_PREFIX + "%", REF_PREFIX + ref, at, at, UNDO_MIN)).fetchone()
    if not row:
        return []
    res = row["capture_result"] or {}
    ids: list[str] = []
    for x in res.get("items") or []:
        if x.get("bucket") == "cancelled":
            continue
        got = [(x.get("task") or {}).get("id"), *[c.get("id") for c in x.get("changed") or []], *(x.get("task_ids") or [])]
        ids += [str(i) for i in got if i and str(i) not in ids]
    if not ids:
        return []
    return [{"said": row["text"], "reply": res.get("head") or "", "done": res.get("head") or "", "ids": ids[:20]}]


EDIT_BY = "claude"  # итог захвата — строкой Claude (правка существующего: «вынь …», «положи X в Y»)


def _edit_by_ask(url: str, r: dict, key: str, proxy: str | None, edit_fn, first: bool) -> bool:
    """«Вынь …», «положи X в Y», «это шаг к …» из «Д», «сказать», «З» (вагон B, PLAN §2.1): правка существующего — не
    новое дело. Разбирает строка Claude (ask.run) со scope «Сегодня»: в «ДРУГИХ» видны все свои открытые дела с номерами,
    «это» — сказанное захвату прямо перед этим (`_last_capture`). Итог — в ту же наговорку: строка — ответ сервера и
    Claude («Вынул «…» из «…».»), «Отменить» — «как было» всех правок. Claude решил, что это новые дела (route new), — False:
    дальше обычная модель захвата (разбор строкой веба здесь не нужен — у наговорки свой ref и свои кнопки)."""
    from . import ask, store

    ref, user = r["id"][len(REF_PREFIX):], r["owner_id"]
    if first and edit_fn is None and key and not guard.blocked(url, "ask"):
        guard.quota(url, user, "ask")  # не-владельцу — одна правка словами суточного предела на фразу
    scope = {"title": "Сегодня", "capture": ref}
    hist = _last_capture(url, user, ref, r["at"])
    if hist:
        scope["history"] = hist
    try:
        out = ask.run(url, user, r["text"], scope, key, proxy, via="capture", ask_fn=edit_fn)
    except ask.AskError as e:
        raise CaptureError(str(e)) from None
    if out.get("route") == "new":
        return False
    undo: list[dict] = []
    for c in out.get("changed") or []:
        if c.get("before"):
            undo.append({"op": "task.set", "id": c["id"], "set": c["before"]})
        if c.get("status"):
            undo.append({"op": {"open": "task.reopen", "done": "task.done", "cancelled": "task.cancel"}[c["status"][0]],
                         "id": c["id"]})
    undo += [{"op": "task.cancel", "id": str(t["id"])} for t in out.get("tasks") or []]
    errs = [str(e) for e in out.get("errors") or [] if e]
    line = " ".join((out.get("reply") or "").split()) or ("Ничего не поправил" if not undo else "Поправил")
    if errs:
        line += " Не вышло: " + errs[0]
    item = {"bucket": "edit", "said": r["text"], "reply": _short(line, 300),
            "changed": [{k: c.get(k) for k in ("id", "num", "title")} for c in out.get("changed") or []],
            "task_ids": [str(t["id"]) for t in out.get("tasks") or []], "undo": undo, "errors": errs,
            "answers": out.get("answers") or []}
    item["line"] = item["reply"]
    item["chips"] = chips_of(item)
    res = {"by": EDIT_BY, "head": item["line"], "items": [item], "at": r["at"].astimezone(MSK).isoformat()}
    with db.session(url, user, via="capture") as conn:
        conn.execute("UPDATE tasks.dictations SET capture = 'model', capture_result = capture_result || %s WHERE id = %s",
                     (Jsonb(store.jsonable(res)), r["id"]))
    log.info("захват — правка строкой Claude: %s → %s", _short(r["text"], 60), _short(line, 80))
    return True


def _tick_one(url: str, r: dict, key: str, proxy: str | None, ask_fn, edit_fn=None) -> None:
    ref = r["id"][len(REF_PREFIX):]
    started = time.monotonic()
    # Предел не-владельцу — один раз на фразу: не на повтор после сбоя сети (tries) и не на наговорку строки веба, которую
    # доразбирает цикл (synced: строка уже взяла правку словами в api.ask_start). «Повторить» обнуляет tries — новый разбор.
    first = not int(r.get("tries") or 0) and not r.get("synced")
    try:
        # Правка существующего словами вложенности (вагон B): из «Д», «сказать», «З» — строкой Claude, а не моделью
        # захвата. Строка веба (from web) сюда такие фразы не шлёт: у неё ask.run и так впереди.
        if r.get("capture_from") != "web":
            with db.session(url, r["owner_id"], via="capture") as conn:
                edit = edit_said(r["text"], conn, r["owner_id"])
            if edit and _edit_by_ask(url, r, key, proxy, edit_fn, first):
                return
        data, parts, usage = _model_items(url, r["owner_id"], r["text"], r["capture_hint"], key, proxy, ask_fn, r["at"],
                                          quota=first)
        source = "web" if r["capture_from"] == "web" else "voice"
        lay_out(url, r["owner_id"], ref, r["text"], data, parts, source, r["at"].astimezone(MSK))
        log.info("захват моделью: %s — %.1f с, токены %s", _short(r["text"], 60), time.monotonic() - started, usage)
        with db.session(url, r["owner_id"], via="capture") as conn:
            conn.execute("UPDATE tasks.dictations SET capture_result = (capture_result - 'retry_at' - 'last_error') || %s "
                         "WHERE id = %s", (Jsonb({"ms": int((time.monotonic() - started) * 1000)}), r["id"]))
    except (CaptureError, guard.Stopped, guard.OverQuota) as e:
        # Защита от петли стоит — «не разложил» её словами (что стоит и как включить), текст в Делах, «Повторить» —
        # кнопкой; повтором каждые 5 с цикл её не долбит (поезд 16.10.2026: захват и защита вагона 1 вместе). Сверх
        # суточного предела не-владельцу — так же, словами предела; модель не звалась.
        _fail(url, r["owner_id"], ref, str(e))
    except Exception as e:  # noqa: BLE001 — сеть, ключ, лимит: человеку коротко, в журнал подробно
        tries = int(r.get("tries") or 0) + 1
        if _transient(e) and tries <= len(RETRY_PAUSES):
            # Правило Ковчега — служба переживает минуты без VPN: сеть к Claude моргнула — повторить, а не сразу
            # «не разложил» (проверка 16.10.2026).
            log.warning("захват моделью: %s — повтор %d через %d с", type(e).__name__, tries,
                        RETRY_PAUSES[tries - 1])
            _retry_later(url, r["owner_id"], ref, tries, f"{type(e).__name__}: {e}")
            return
        log.exception("захват моделью")
        _fail(url, r["owner_id"], ref, f"Claude недоступен: {type(e).__name__}"
              + (f" (повторял {tries - 1} раза)" if tries > 1 else ""))


def tick(url: str, key: str = "", proxy: str | None = None, ask_fn=None, limit: int = 4, workers: int = WORKERS,
         edit_fn=None) -> int:
    """Фоновый разбор ждущих наговорок (pending): старые первыми, до двух разом. Каждая — модель, раскладка, итог в виде
    capture. Сбой сети, таймаут, 5xx и «перегружен» — наговорка ждёт дальше и повторяется через 5, 15, 45 с; не прошло —
    error словами. Отказ, не JSON, нет ключа — error сразу (текст — в наговорке, «Повторить» и «Дело потом» — кнопками).
    Перезапуск службы посреди разбора безвреден: наговорка так и ждёт и доразберётся в следующий тик. Ответ — сколько
    взято. edit_fn(system, message) — подмена Claude строки (правка словами вложенности, `_edit_by_ask`) в тестах."""
    with db.session(url, "system", via="capture") as conn:
        rows = conn.execute("SELECT id, owner_id, text, at, capture_from, capture_hint, "
                            "coalesce((capture_result ->> 'tries')::int, 0) AS tries, "
                            "coalesce(capture_result ? 'sync_at', false) AS synced FROM tasks.dictations "
                            "WHERE capture = 'pending' AND capture_result ->> 'by' IS DISTINCT FROM 'helper' "
                            "AND coalesce((capture_result ->> 'sync_at')::timestamptz, "
                            "'-infinity') < now() - make_interval(mins => %s) "
                            "AND coalesce((capture_result ->> 'retry_at')::timestamptz, '-infinity') <= now() "
                            "ORDER BY at LIMIT %s",
                            (SYNC_GRACE_MIN, limit)).fetchall()
    if workers > 1 and len(rows) > 1:
        from concurrent.futures import ThreadPoolExecutor

        with ThreadPoolExecutor(max_workers=workers, thread_name_prefix="capture") as pool:
            list(pool.map(lambda r: _tick_one(url, r, key, proxy, ask_fn, edit_fn), rows))
    else:
        for r in rows:
            _tick_one(url, r, key, proxy, ask_fn, edit_fn)
    return len(rows)


async def loop(url: str, key: str = "", proxy: str | None = None) -> None:
    """Фоновый цикл захвата: ждущие наговорки (pending) — модели. Будит операция capture.say (WAKE), иначе — раз в 5
    секунд; после перезапуска ждущие доразбираются. Ключа нет — ждущие сразу «не разложил» словами (правило работает и
    без ключа). Зовут его служба (__main__.cmd_serve) и тестовая копия (api.build при DELA_CAPTURE_LOOP=1)."""
    import asyncio

    while True:
        try:
            await asyncio.to_thread(tick, url, key, proxy)
        except Exception:  # noqa: BLE001
            log.exception("захват моделью")
        woke = await asyncio.to_thread(WAKE.wait, 5)
        WAKE.clear()
        if woke:
            await asyncio.sleep(0.3)  # операция будит до своей фиксации — дать ей закончиться


def say_now(url: str, user: str, text: str, frm: str, key: str, proxy: str | None, via: str = "web",
            actor: str | None = None, ask_fn=None, ref: str | None = None, skip_rule: bool = False,
            defaults: dict | None = None) -> dict:
    """Фраза целиком здесь и сейчас (строка веба): правило, а не узнало — модель в этом же запросе. skip_rule —
    правило уже молчало (ask.rule_first). defaults — проект и человек страницы, если модель их не назвала."""
    from . import store

    ref = _clean_ref(ref)
    text = " ".join(str(text or "").split())
    if not skip_rule:
        got = store.apply_ops(url, user, [{"op": "capture.say", "text": text, "ref": ref, "lane": "rule", "from": frm}],
                              via, actor)["results"][0]
        if not got.get("ok"):
            raise CaptureError(got.get("error") or "не вышло")
        cap = got["capture"]
        if cap["status"] != "none":
            return cap
    with db.session(url, user, actor, via) as conn:
        store.op_dictation_add(conn, user, {"dictation": {"id": REF_PREFIX + ref, "text": text,
                                                           "source": "web" if frm == "web" else "phone"}})
        # sync_at — «эту наговорку разбирает строка веба сама»: фоновый цикл той же службы (tick) её не берёт, пока не
        # прошло SYNC_GRACE_MIN (запрос веба умер — доразберёт цикл). Без метки цикл брал её через ≤ 5 с, пока строка
        # ждала Claude: два запроса и два набора дел (сквозной тест 15.10.2026).
        conn.execute("UPDATE tasks.dictations SET capture = 'pending', capture_result = %s || jsonb_build_object('sync_at', now()), "
                     "capture_from = %s WHERE id = %s",
                     (Jsonb({"by": None, "from": frm, "items": []}), frm, REF_PREFIX + ref))
    now = dt.datetime.now(MSK)
    try:
        data, parts, _usage = _model_items(url, user, text, None, key, proxy, ask_fn, now)
    except (CaptureError, guard.Stopped) as e:
        _fail(url, user, ref, str(e))  # строка веба (api.run_ask) скажет Stopped словами; цикл её не подхватит
        raise
    out = lay_out(url, user, ref, text, data, parts, "web" if frm == "web" else "voice", now, via, actor, defaults)
    out["usage"] = _usage
    return out


def rows_of(url: str, user: str, cap: dict) -> tuple[list[dict], list[dict]]:
    """Строки дел (как в синке, v_tasks) и записи хронологии, которые лёг захват, — для ответа строки веба."""
    from . import store

    tids = [str((x.get("task") or {}).get("id")) for x in cap.get("items") or [] if (x.get("task") or {}).get("id")]
    nids = [str(x["note_id"]) for x in cap.get("items") or [] if x.get("note_id")]
    with db.session(url, user, via="capture") as conn:
        tasks = conn.execute("SELECT * FROM tasks.v_tasks WHERE id = ANY(%s::uuid[]) ORDER BY num", (tids,)).fetchall() if tids else []
        notes = conn.execute("SELECT * FROM crm.interactions WHERE id = ANY(%s::uuid[]) ORDER BY at", (nids,)).fetchall() if nids else []
    return store.jsonable(tasks), store.jsonable(notes)


# ── «Сегодня»: напоминания и «Вернулось» ────────────────────────────────

# Напоминание на «Сегодня» (одно правило: здесь, app.js isRemindToday, телефон DelaGroups.isRemindToday): открытые
# напоминания с мигом сегодня или вчера (прошедшее неотмеченное — «вчера 12:00 · не отмечено»), по месту без времени;
# плюс дела с напоминанием на сегодня, если их срок не сегодня (иначе они и так в «Сегодня»). Старше вчерашнего — не
# здесь, а во «Все дела → Напоминания» группой «прошли — не отмечено» (REMIND_STALE_IF): смахнул уведомление — и
# строка висела бы на «Сегодня» бессрочно, через пару недель — новая куча (проверка 16.10.2026).
REMIND_TODAY_IF = ("((kind = 'remind' AND ((remind_at AT TIME ZONE 'Europe/Moscow')::date "
                   "BETWEEN crm.today() - 1 AND crm.today() "
                   "OR (remind_at IS NULL AND remind_place IS NOT NULL))) "
                   "OR (kind = 'task' AND (remind_at AT TIME ZONE 'Europe/Moscow')::date = crm.today() "
                   "AND due_date IS DISTINCT FROM crm.today()))")
# Прошло больше суток, не отмечено (одно правило: здесь, app.js isRemindStale, телефон DelaGroups.isRemindStale).
REMIND_STALE_IF = "(kind = 'remind' AND (remind_at AT TIME ZONE 'Europe/Moscow')::date < crm.today() - 1)"
# «Вернулось» (одно правило: здесь, app.js isBack, телефон): своё открытое дело «потом» без срока, день возврата
# наступил, не в «Сейчас».
BACK_IF = ("kind = 'task' AND ball = 'mine' AND NOT owed AND due_date IS NULL AND back_on <= crm.today() "
           "AND focus_on IS DISTINCT FROM crm.today()")


def today_extra(conn, user: str) -> dict:
    """Добавка к виду today: напоминания в своё время и «Вернулось»."""
    rem = conn.execute(
        f"SELECT * FROM tasks.v_tasks WHERE status = 'open' AND owner_id = %s AND NOT goal AND {REMIND_TODAY_IF} "
        "ORDER BY remind_at NULLS LAST, num", (user,)).fetchall()
    back = conn.execute(
        f"SELECT * FROM tasks.v_tasks WHERE status = 'open' AND owner_id = %s AND NOT goal AND {BACK_IF} "
        "ORDER BY back_on, num", (user,)).fetchall()
    return {"reminders": rem, "back": back}


def view_reminders(conn, user, **_):
    """«Все дела → Напоминания»: все открытые напоминания по времени, по месту — в конце; stale — id прошедших больше
    суток назад и не отмеченных (группа «прошли — не отмечено»)."""
    rows = conn.execute(f"SELECT *, {REMIND_STALE_IF} AS stale FROM tasks.v_tasks WHERE status = 'open' AND owner_id = %s "
                        "AND kind = 'remind' ORDER BY remind_at NULLS LAST, num", (user,)).fetchall()
    return {"items": rows, "stale": [str(r["id"]) for r in rows if r["stale"]]}


def back_shift(url: str) -> int:
    """Ночью: «Вернулось» не тронули за день — на ближайший понедельник (не раньше сегодня), back_n + 1. Ничего не
    пропадает: дело во «Всех делах» с меткой «↩ пн»."""
    with db.session(url, "system", "svc:back", "system") as conn:
        return conn.execute(
            "UPDATE tasks.tasks SET back_on = crm.today() + ((8 - extract(isodow FROM crm.today())::int) % 7), "
            "back_n = back_n + 1 WHERE status = 'open' AND kind = 'task' AND back_on < crm.today() "
            "AND due_date IS NULL").rowcount


def view_kuda(conn, user, **_):
    """«Куда что» — короткая страница для Саши (contract/prompts/kuda-chto.md; в APK — ресурсом рядом с промптами):
    видом, а не файлом — новый путь к статике пришлось бы открывать и на посреднике Aeza."""
    return {"text": (PROMPTS / "kuda-chto.md").read_text(encoding="utf-8")}


# ── Помощник человека: фраза — не правилу и не модели Дел, а его помощнику (15.12.2026) ───────────────────────

# Владелец 15.12.2026 про семейного помощника в Telegram (служба встреч на компе): «надо сделать кнопку в правку, которая
# будет делать ровно то же самое: записывать дела и дальше всё это делать в списке». Помощник раскладывает шире захвата:
# дела, общие покупки, «попроси Сашу …» в дела владельца, календари, расписание детей, — и живёт в своей службе. Поэтому
# у человека с помощником (crm.users.settings.helper, команда `helper`) capture.say ничего не раскладывает сам: фраза
# ложится наговоркой «ждёт помощника» (capture pending, by «helper»), фоновый разбор её не берёт. Служба помощника
# забирает фразы видом helper_inbox (токеном самого человека: только свои, RLS) и отвечает операцией capture.helper —
# ответ встаёт итогом захвата, и телефон показывает его той же пилюлей «Д», что строку «куда легло». Пути HTTP новые не
# нужны: вид и операция — в закрытом списке посредника.

HELPERS = ("fam",)            # settings.helper: «fam» — семейный помощник (служба встреч на компе)
HELPER_BY = "helper"          # capture_result.by фразы, которая ждёт помощника или им разобрана
HELPER_WAIT_MAX = 30.0        # долгий опрос helper_inbox?wait= — не дольше (служба помощника — на том же компе)
HELPER_POLL_SEC = 3.0         # пока ждём — заглянуть в базу хоть так (толчок capture.say может опередить фиксацию)
HELPER_ANSWER_MAX = 4000
INBOX_MAX = 10
_helper_lock = threading.Lock()
_helper_seq = 0               # толчок долгому опросу: новая фраза помощнику (в памяти процесса — опрос в нём же)


def _helper_bump() -> None:
    global _helper_seq
    with _helper_lock:
        _helper_seq += 1


def helper_of(conn, user: str) -> str | None:
    """Чей помощник разбирает фразы человека (crm.users.settings.helper); None — раскладывают правило и модель Дел."""
    row = conn.execute("SELECT settings ->> 'helper' AS h FROM crm.users WHERE id = %s", (user,)).fetchone()
    h = row["h"] if row else None
    return h if h in HELPERS else None


def _to_helper(conn, user: str, op: dict, text: str, ref: str, lane: str, frm: str, helper: str) -> dict:
    """capture.say человека с помощником: наговорка «ждёт помощника», строка «Передал помощнику». lane «rule» (развилка
    «З» и «сказать» спрашивает правило параллельно себе) — status none: правило Дел здесь молчит, развилка решает сама,
    и её «дела» придут сюда же с lane auto."""
    from . import store

    if lane == "rule":
        return {"capture": {"ref": ref, "status": "none", "text": text}}
    did_ = REF_PREFIX + ref
    now = _said_now(op, conn.execute("SELECT now() AS n").fetchone()["n"])
    hint = str(op.get("hint") or "")[:4000] or None
    store.op_dictation_add(conn, user, {"dictation": {"id": did_, "text": text, "source": _source(frm)[1],
                                                       "at": now.isoformat()}})
    res = {"by": HELPER_BY, "helper": helper, "head": f"Передал помощнику: «{_short(text, 40)}»", "items": [],
           "from": frm, "at": now.isoformat()}
    conn.execute("UPDATE tasks.dictations SET capture = 'pending', capture_result = %s, capture_from = %s, "
                 "capture_hint = %s WHERE id = %s", (Jsonb(res), frm, hint, did_))
    _helper_bump()
    log.info("захват → помощник %s (%s, %s): %s", helper, user, frm, _short(text, 60))
    row = conn.execute("SELECT * FROM tasks.dictations WHERE id = %s", (did_,)).fetchone()
    return {"capture": _result(row)}


def view_helper_inbox(conn, user, **_):
    """helper_inbox — фразы человека, которые ждут его помощника, старые первыми. Только свои (RLS по dela.user)."""
    rows = conn.execute(
        "SELECT id, text, at, capture_from, capture_result ->> 'helper' AS helper FROM tasks.dictations "
        "WHERE owner_id = %s AND capture = 'pending' AND capture_result ->> 'by' = %s ORDER BY at LIMIT %s",
        (user, HELPER_BY, INBOX_MAX)).fetchall()
    return {"inbox": [{"ref": r["id"][len(REF_PREFIX):] if str(r["id"]).startswith(REF_PREFIX) else r["id"],
                       "text": r["text"], "at": r["at"], "from": r["capture_from"], "helper": r["helper"]}
                      for r in rows]}


async def helper_wait(url: str, user: str, wait: float) -> dict:
    """helper_inbox?wait=N — долгий опрос службы помощника: есть ждущие — сразу, нет — ждать до N секунд толчка
    capture.say (и раз в HELPER_POLL_SEC заглянуть в базу). Так фраза уходит помощнику за доли секунды, а служба
    стучится раз в полминуты, а не каждые три секунды (журнал доступа Дел пишет каждый запрос)."""
    import anyio

    from . import store

    def inbox() -> dict:
        return store.view(url, user, "helper_inbox")

    deadline = time.monotonic() + max(0.0, min(float(wait), HELPER_WAIT_MAX))
    seen = _helper_seq
    while True:
        out = await anyio.to_thread.run_sync(inbox)
        if out["inbox"] or time.monotonic() >= deadline:
            return out
        look_at = min(deadline, time.monotonic() + HELPER_POLL_SEC)
        while time.monotonic() < look_at:
            await anyio.sleep(0.25)
            if _helper_seq != seen:
                seen = _helper_seq
                await anyio.sleep(0.3)  # толчок — до фиксации операции: дать ей закончиться
                break


def op_capture_helper(conn, user, op):
    """capture.helper {ref, answer | error} — ответ помощника на фразу: итог захвата для телефона и веба. Ответ —
    строки помощника как есть: первая — строкой пилюли, все (если их больше одной) — списком по тапу. error — помощник
    не смог (его словами). Только на свою фразу, которая ждёт помощника; повтор с ответом на уже отвеченную — прежний
    итог (служба помощника повторяет, если ответ не дошёл)."""
    from . import store

    ref = _clean_ref(op.get("ref"))
    did_ = REF_PREFIX + ref
    row = conn.execute("SELECT * FROM tasks.dictations WHERE id = %s AND owner_id = %s", (did_, user)).fetchone()
    cur = dict((row or {}).get("capture_result") or {})
    if not row or cur.get("by") != HELPER_BY:
        raise store.OpError("помощник: нет такой фразы")
    if row["capture"] != "pending":
        return {"capture": _result(row)}
    answer = str(op.get("answer") or "").strip()[:HELPER_ANSWER_MAX]
    error = " ".join(str(op.get("error") or "").split())[:500]
    if not answer and not error:
        raise store.OpError("помощник: пустой ответ")
    done_at = conn.execute("SELECT now() AS n").fetchone()["n"].isoformat()
    if error:
        res = {**cur, "head": f"Помощник не смог: {error}", "error": error, "items": [], "done_at": done_at}
        status = "error"
    else:
        lines = [x.strip() for x in answer.splitlines() if x.strip()]
        res = {**cur, "head": lines[0], "answer": answer, "done_at": done_at,
               "items": [{"bucket": HELPER_BY, "line": x} for x in lines] if len(lines) > 1 else []}
        status = "model"
    conn.execute("UPDATE tasks.dictations SET capture = %s, capture_result = %s WHERE id = %s",
                 (status, Jsonb(store.jsonable(res)), did_))
    log.info("помощник ответил (%s): %s → %s", user, _short(row["text"], 50), _short(res["head"], 60))
    row = conn.execute("SELECT * FROM tasks.dictations WHERE id = %s", (did_,)).fetchone()
    return {"capture": _result(row)}


def register(handlers: dict, views: dict) -> None:
    handlers["capture.say"] = op_capture_say
    handlers["capture.move"] = op_capture_move
    handlers["capture.helper"] = op_capture_helper
    views["capture"] = view_capture
    views["helper_inbox"] = view_helper_inbox
    views["reminders"] = view_reminders
    views["kuda"] = view_kuda
