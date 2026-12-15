"""HTTP API и веб Дел: телефон, браузер, бот и службы — клиенты одного API.

Вход:
- `Authorization: Bearer <токен>` — телефон и службы;
- кука `dela_session` — браузер. Её даёт одноразовая ссылка-приглашение
  (`python -m pravka_dela invite <кто>`), паролей нет. Запрос с кукой, который
  что-то меняет, обязан нести заголовок `X-Dela: 1` — чужая страница его не
  подставит (защита от подделки запроса).

| Путь | Что |
|---|---|
| GET  /health | жив ли |
| GET  / , /static/… | веб (одна страница) |
| GET  /t | новый веб в виде Todoist (19.10.2026; сборка server/todo-web → static/todo.*); /t?sw=1 — его воркер без сети |
| POST /auth/redeem, /auth/logout | вход по приглашению, выход |
| GET  /api/me | кто я; look — шапка веба: домен общей куки темы, значок «Ковчега», соседние сервисы (только владельцу), меню Ковчега (menu, только владельцу) и токены вида (tokens) из Свода ui.menu / ui.look — нет записи или кривая, заводские (kovcheg_ui.py) |
| GET  /api/sync?since=N | всё изменившееся после N (телефон, веб); владельцу — ещё zasechka: команды Засечки из веба, ждущие телефона (zasechka.py) |
| POST /api/ops | пачка операций с op_id (офлайн-очередь) |
| GET  /api/view/<имя> | готовый список: now («Сейчас» — отмеченное), today («Сегодня» — срок сегодня), all («Все дела», просроченное сверху; later — старое имя), morning, new, waiting, person, quick, project, week, search; CRM — pipeline, clients, client, deal (с журналом), dossier, ties, money; встречи — meetings?sphere&q&project_id&person_id&sort&since&until&archived, meeting?id или ref (meetings.py); «Когда» — when?q=фраза&local=1&date=1: срок и напоминание словами в поля дела (when.py; без local непонятое — Claude); дайджест Telegram — digest?days=2&limit или id / ref: последняя сводка и список, только владельцу (digest.py; приём — операция digest.put от службы дайджеста, последняя сводка — ещё и полем digest синка); страницы-двойники телефона (только владельцу, twins.py) — day?day, zasechka?day, pravka?days&until, pogoda; настройки телефона — phone?device=: свои телефоны, схема и значения одного, ждущие правки и журнал (phone.py; снимок — операция phone.snapshot от телефона, правка — phone.set из веба, ждущие правки — полем phone синка); «Сейчас на завтра» — plan: шапка блока, отмеченное заранее, stats (plan.py, только владельцу); фразы, которые ждут помощника человека, — helper_inbox?wait=N (долгий опрос службы помощника, capture.py) |
| GET  /api/task/<id или номер> | дело с комментариями, журналом и откуда оно (origin) |
| POST /api/parse | {"text", "project_id"?, "person_id"?} — Claude режет текст на дела и заводит их; ответ — номер задания |
| GET  /api/parse/<номер> | run, пока думает; потом done с делами и заметками или error |
| POST /api/ask | {"text", "scope": {"title", "task_ids", "visible_ids"?, "selected_ids"?, "open"?, "deal_ids"?, "visible_deal_ids"?, "focus"?, "project_id"?, "person_id"?, "deal_id"?, "card"?, "kstati"?, "step"?, "suggestion_ids"?, "history"?}} — Claude правит дела словами: видит страницу (что в окне, что выбрано, что открыто) и все свои открытые дела коротко, в «Новом» — и решает предложения на экране, в карточке (card: client, person, deal) — и её хронологию, людей, сделки; в карточке дела (card: task, open) — это дело (остальные свои открытые — только чтобы вложить его, into), kstati — мысль вдогонку к нему, step — «Для этого»: всё сказанное — новые дела внутри него (без ключа Claude — одно, названием как сказано); history — разговор в окне ответа (ask.py; у реплики ids — дела, которые она завела и поправила: uuid, до 20, Claude видит их свежими, 16.10.2026); ответ — номер задания |
| GET  /api/ask/<номер> | как у разбора; done — что поменялось (changed: как было и стало), новые дела, решения по «Новому» (decided), ответ Claude и до трёх кнопок ответа на его вопрос (answers, 16.10.2026) |
| GET  /api/reminders/due | только бот Ковчега: напоминания, которым пора в Telegram (remind.py) |
| POST /api/reminders/act | только бот Ковчега: {"telegram_id", "num", "action": done, snooze, tomorrow, "minutes"?} — кнопка под напоминанием от имени нажавшего |

Бот ходит на 127.0.0.1:8102 мимо сайта-посредника: пути напоминаний в его список не нужны.

Узким токенам служб («Деньги», «Еда», «Спорт», «Дом» — SCOPED) — только GET /api/me (вид Ковчега, без данных
владельца), GET /api/view/<имя> и POST /api/ops с прежними проверками внутри; всё остальное — 403 (SCOPED_PATHS, 15.10.2026).
"""

from __future__ import annotations

import asyncio
import base64
import contextlib
import gzip
import json
import logging
import os
import secrets
import time
import uuid
from importlib import resources
from pathlib import Path
from urllib.parse import urlparse

import anyio
from starlette.applications import Starlette
from starlette.requests import Request
from starlette.responses import JSONResponse, Response
from starlette.routing import Route

from . import ask, capture, db, debug, family, family_claude, kovcheg_ui, llm, parse, remind, store, tokens, twins, when
from . import guard as claude_guard  # защита от петли (аудит №12); имя guard у API — обёртка маршрутов
from .config import Config
from pravka_archive import sluh  # дверь «Слуха» одна на архив и Дела (договор contract/sluh.json)

log = logging.getLogger("dela.api")

MAX_BODY = 8 * 1024 * 1024
MAX_OPS = 2000
JOB_TTL = 15 * 60  # готовый разбор ждёт, пока веб его заберёт
COOKIE = "dela_session"
# Стили и шрифты — ещё и с Google Fonts (13.10.2026): шрифт в шестерёнке общего вида Ковчега выбирает человек, Golos
# Text остаётся своим файлом. Скриптам и соединениям — по-прежнему только свой адрес.
SECURITY = {
    "Content-Security-Policy": "default-src 'self'; img-src 'self' data:; style-src 'self' https://fonts.googleapis.com; "
                               "font-src 'self' https://fonts.gstatic.com; script-src 'self'; "
                               "connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'",
    "X-Frame-Options": "DENY",
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "no-referrer",
}
STATIC = {
    "index.html": "text/html; charset=utf-8",
    "app.js": "text/javascript; charset=utf-8",
    "style.css": "text/css; charset=utf-8",
    "icon.svg": "image/svg+xml",
    "manifest.webmanifest": "application/manifest+json",
    # Golos Text (OFL), только латиница и кириллица — шрифт общего вида Ковчега (13.10.2026; Literata Правки 4.0
    # ушла вместе с ним). Свой файл, а не Google Fonts: CSP Дел чужих шрифтов не пускает. Меняется раз в годы —
    # кэш на месяц, иначе телефон тянул бы 50 КБ при каждом открытии.
    "golos.woff2": "font/woff2",
    # Новый веб Дел в виде Todoist (19.10.2026, /t): сборка server/todo-web — постоянные имена, без хеша (закрытый
    # список путей сайта-посредника на Aeza; правка списка — один раз, а не на каждую сборку).
    "todo.html": "text/html; charset=utf-8",
    "todo.js": "text/javascript; charset=utf-8",
    "todo.css": "text/css; charset=utf-8",
}
# Страницы-двойники экранов телефона (twins.py, 14.10.2026) — свои файлы, но отдаются хвостом app.js и style.css: список
# путей сайта-посредника у владельца закрытый, и новый файл в static/ был бы ещё одной правкой на Aeza. Своих адресов у
# хвостов нет (в STATIC их нет): /static/twins.js — 404, как любое чужое имя.
# «Телефон» — настройки телефона на сервере (14.10.2026, phone.js) — так же хвостом app.js.
# «Claude: траты» (14.10.2026, spend.js и spend.css) — тоже хвостами: страница #/spend и значок на «Сегодня».
# «Дайджест» (14.10.2026, digest.js) — тоже хвостом: страница #/digest — сводки, поиск и куда сводка разнесена в CRM.
TAILS = {"app.js": ("twins.js", "day.js", "zasechka.js", "pravka.js", "phone.js", "spend.js", "digest.js"),
         "style.css": ("twins.css", "spend.css")}
# Режим отладки (15.10.2026, debug.js и debug.css): строка «Что не так?» вверху страниц и страница #/debug — тоже хвостами.
TAILS["app.js"] += ("debug.js",)
TAILS["style.css"] += ("debug.css",)
# Записки со страниц соседних сервисов Ковчега (16.10.2026, правило 28): окно-приёмник #/debug-in и кука kv-debug для
# их строки — тоже хвостом, после debug.js (берёт его DEBUG.on и значок жука).
TAILS["app.js"] += ("debugin.js",)
BRAND_MAX = 96 * 1024  # значок «Ковчега» уходит в /api/me строкой data: — большой картинке там не место


def _cookie_domain(public_url: str) -> str:
    """Домен общей куки темы (kv-theme): родитель адреса веба — dela.<домен> → <домен>, чтобы выбор темы был
    общим с соседними сервисами. Сам домен в код не вписан: репозиторий публичный."""
    host = (urlparse(public_url).hostname or "").lower()
    parts = host.split(".")
    if len(parts) < 3 or host.replace(".", "").isdigit() or host.endswith(".localhost"):
        return ""
    return ".".join(parts[1:])


def _brand_icon(path: str) -> str:
    """Значок «Ковчега» строкой data: (CSP пускает data: в img-src; новый путь в static — правка сайта-посредника)."""
    if not path:
        return ""
    p = Path(path)
    kind = {".svg": "image/svg+xml", ".png": "image/png"}.get(p.suffix.lower())
    try:
        body = p.read_bytes() if kind else b""
    except OSError as e:
        log.warning("значок Ковчега %s не прочитался: %s", path, e)
        return ""
    if not body or len(body) > BRAND_MAX:
        return ""
    return f"data:{kind};base64,{base64.b64encode(body).decode()}"


def _brand_png(path: str) -> str:
    """Тот же значок картинкой PNG — для телефона (Правка 5.0: значок Ковчега в шапке каждого экрана): SVG Android
    сам не рисует. Лежит рядом со значком веба под тем же именем; нет файла — пусто, телефон покажет свой запасной."""
    if not path:
        return ""
    png = Path(path).with_suffix(".png")
    return _brand_icon(str(png)) if png.is_file() else ""


def _look(cfg: Config) -> tuple[dict, dict]:
    """Шапка веба (общий вид Ковчега, 13.10.2026): владельцу — соседние сервисы из настроек на компе, команде —
    только Дела. Это не защита (у каждого сервиса свой вход), а чтобы Наташе и Алёне не мешали чужие ссылки.
    `icon_png` — значок Ковчега для телефона: в публичном репозитории его нет, он приходит отсюда. У сервиса — ещё
    `key`, ключ в меню Свода (ui.menu, этап 7): по нему меню находит адрес. Меню и токены вида — в `me` на каждый
    запрос (kovcheg_ui.effective): правка владельца видна сразу, без перезапуска службы. `debug_from` — владельцу: с каких
    страниц служб окно-приёмник режима отладки берёт записки (DELA_DEBUG_FROM, иначе debug.KOVCHEG_FROM; правило 28)."""
    base = {"domain": _cookie_domain(cfg.public_url), "icon": _brand_icon(cfg.brand_icon),
            "icon_png": _brand_png(cfg.brand_icon), "nav": []}
    owner = {**base, "nav": [{"name": n, "icon": i, "url": u, "key": k} for n, i, u, k in cfg.nav],
             "debug_from": list(cfg.debug_from or debug.KOVCHEG_FROM)}
    return owner, base



# Службы с узкими правами (06.10.2026). «Деньги» смотрят наружу: их токену — только свои записи
# Свода (money.*), без дел, людей и синка. Остальные службы (встречи, дайджест, бот) действуют как
# владелец токена, как раньше. С 13.10.2026 — «Еда» и «Спорт» на компе: «Еде» — рацион и цели
# (food.*) и читать промпт разбора еды и выбор модели (тот же разбор, что у телефона: одно на два окна),
# «Спорту» — правила блока и справочник упражнений (sport.*) и читать цель веса (food.goals).
# svod_read — что ещё можно читать.
SCOPED = {
    "dengi": {"ops": {"svod.set"}, "views": {"svod"}, "svod_prefix": "money."},
    "eda": {"ops": {"svod.set"}, "views": {"svod"}, "svod_prefix": "food.", "svod_read": ("prompt.food", "models.routes")},
    "sport": {"ops": {"svod.set"}, "views": {"svod"}, "svod_prefix": "sport.", "svod_read": ("food.goals",)},
    # Сборщик «Дома» (14.10.2026, этап 7): читает вид и меню Ковчега (ui.*), чтобы sync.py вписал их в страницы всех
    # служб на компе. С того же дня он же приносит траты Claude служб компа в общую книгу (spend.put, dela_0017): он от
    # SYSTEM и читает их книги; какие службы ему можно — решает spend.op_put (всё, кроме телефона и самих Дел).
    # free_ops — операции без ключа Свода: префикс svod_prefix их не касается.
    "dom": {"ops": {"spend.put"}, "free_ops": {"spend.put"}, "views": {"svod"}, "svod_prefix": "ui."},
}
# Встреч и дайджеста здесь нет и не нужно (этап 6 аудита, 16.10.2026): их токены — владельца, и общие правила дел
# (Свод rules.dela — заводским текстом, пока записи нет), выключатель «Только тебе» (meetings.lens) и мерило (вид lens)
# они читают видом svod и lens как он; узким токенам выше правила дел не положены — rules.dela и lens им 403.


def _scope(who) -> dict | None:
    return SCOPED.get(who.name) if who and who.kind == "service" else None


# Что узкому токену можно — белым списком путей (аудит 15.10.2026, №4). До того узкие токены сужал только SCOPED
# внутри синка, операций, видов и настроек, а пути без проверки (разбор, правка словами, карточка дела по номеру,
# /api/me) были им открыты с правами владельца: правка дел, людей и сделок и платный Claude. Теперь наоборот: всё, чего
# нет здесь, — 403 одним местом (обёртка маршрутов в build); новый путь узким токенам закрыт сам. Внутри разрешённых —
# прежние проверки SCOPED (какие виды, ключи Свода и операции). Пути — шаблоны маршрутов, как в Route.
SCOPED_PATHS = frozenset({
    ("GET", "/api/me"),           # «Дом»: look.pages; ответ узкому — только вид Ковчега (me)
    ("GET", "/api/view/{name}"),  # svod — свои ключи (SCOPED.views, svod_prefix, svod_read)
    ("POST", "/api/ops"),         # svod.set своих ключей, у «Дома» — spend.put (SCOPED.ops)
})


def _may_read(sc: dict, key: str) -> bool:
    return key.startswith(sc["svod_prefix"]) or key in sc.get("svod_read", ())

def _uuid_or_none(v) -> str | None:
    """uuid строкой или None — для полей, где кривое значение пропускают, а не отказывают (память разговора)."""
    try:
        return str(uuid.UUID(str(v)))
    except (ValueError, TypeError, AttributeError):
        return None


def _json(data, status: int = 200) -> JSONResponse:
    return JSONResponse(data, status_code=status, headers={"Cache-Control": "no-store", **SECURITY})


def _err(why: str, status: int) -> JSONResponse:
    return _json({"ok": False, "error": why}, status)


def _static(name: str) -> Response:
    if name not in STATIC:
        return Response("нет такого", status_code=404, headers=SECURITY)
    root = resources.files(__package__) / "static"
    body = (root / name).read_bytes()
    for tail in TAILS.get(name, ()):
        body += b"\n" + (root / tail).read_bytes()
    cache = "public, max-age=2592000" if name.endswith(".woff2") else "no-cache"
    return Response(body, media_type=STATIC[name], headers={"Cache-Control": cache, **SECURITY})


def build(cfg: Config) -> Starlette:
    url = cfg.db_url
    secure_cookie = not cfg.public_url.startswith("http://")
    look_owner, look_team = _look(cfg)

    async def auth(request: Request) -> tokens.Who | None:
        # Кто это — один раз на запрос: обёртка маршрутов (guard) и сам обработчик спрашивают оба.
        if "dela_who" in request.scope:
            return request.scope["dela_who"]
        who = await _auth(request)
        request.scope["dela_who"] = who
        return who

    async def _auth(request: Request) -> tokens.Who | None:
        header = request.headers.get("authorization", "")
        if header.lower().startswith("bearer "):
            return await anyio.to_thread.run_sync(tokens.who, url, header[7:].strip())
        cookie = request.cookies.get(COOKIE, "")
        owner_cookie = request.cookies.get(family.OWNER_COOKIE, "")
        if not cookie and not owner_cookie:
            return None
        if request.method not in ("GET", "HEAD") and request.headers.get("x-dela") != "1":
            return None  # кука без нашего заголовка — запрос не с нашей страницы
        who = await anyio.to_thread.run_sync(tokens.session_who, url, cookie) if cookie else None
        # Кука владельца с общего домена Ковчега (один вход на все сервисы, 22.10.2026, family.py).
        if not who and owner_cookie and family.owner_valid(cfg.family_file, request.cookies):
            who = await anyio.to_thread.run_sync(tokens.owner_who, url)
        return who

    def guard(path: str, endpoint):
        """Белый список путей узких токенов (SCOPED_PATHS) — одна проверка на все /api/-маршруты, а не строка в каждом
        обработчике: забытый путь закрыт сам. Без входа — дальше, обработчик ответит 401."""
        async def guarded(request: Request):
            who = await auth(request)
            method = "GET" if request.method == "HEAD" else request.method
            if _scope(who) and (method, path) not in SCOPED_PATHS:
                return _err(f"службе {who.name} этот путь не положен", 403)
            return await endpoint(request)
        guarded.__name__ = getattr(endpoint, "__name__", "guarded")
        return guarded

    async def health(request: Request):
        return _json({"ok": True, "service": "pravka-dela"})

    async def page(request: Request):
        return _static("index.html")

    async def static(request: Request):
        return _static(request.path_params["name"])

    async def todo_page(request: Request):
        # /t?sw=1 — воркер каркаса /t без сети (static/todo-sw.js, 19.10.2026): отдельного пути у него нет — список
        # путей сайта-посредника на Aeza закрытый, а /t в нём уже есть. Не кэшировать: браузер сверяет воркер сам.
        if request.query_params.get("sw") == "1":
            body = (resources.files(__package__) / "static" / "todo-sw.js").read_bytes()
            return Response(body, media_type="text/javascript; charset=utf-8", headers={"Cache-Control": "no-cache", **SECURITY})
        return _static("todo.html")

    async def redeem(request: Request):
        if request.headers.get("x-dela") != "1":
            return _err("нет заголовка", 400)
        try:
            body = await request.json()
        except ValueError:
            return _err("ожидается JSON", 400)
        body = body if isinstance(body, dict) else {}
        agent = request.headers.get("user-agent", "")
        owner_key = None
        if body.get("password") is not None:
            # Вход владельца паролем Ковчега (22.10.2026, family.py): тот же пароль, что у остальных сервисов.
            if not family.configured(cfg.family_file):
                return _err("вход паролем ещё не настроен — нужен скрипт паролей на компе", 403)
            wait = family.blocked_min()
            if wait:
                return _err(f"слишком много неверных паролей — вход закрыт ещё на {wait} мин", 429)
            owner_key = await anyio.to_thread.run_sync(family.owner_key, cfg.family_file, str(body.get("password") or ""))
            if not owner_key:
                return _err("неверный пароль", 401)
            got = await anyio.to_thread.run_sync(tokens.owner_session, url, agent)
            if got:
                await anyio.to_thread.run_sync(family.note_login, cfg.logins_file, agent)
        else:
            got = await anyio.to_thread.run_sync(tokens.redeem, url, str(body.get("code") or ""), agent)
        if not got:
            return _err("ссылка уже использована или устарела — попроси новую", 403)
        token, user = got
        resp = _json({"ok": True, "user": user})
        resp.set_cookie(COOKIE, token, max_age=tokens.SESSION_DAYS * 86400, httponly=True,
                        secure=secure_cookie, samesite="strict", path="/")
        domain = family.domain_of(cfg.public_url)
        if owner_key and domain:
            resp.headers.append("set-cookie", family.set_cookie(owner_key, domain))
        return resp

    async def logout(request: Request):
        cookie = request.cookies.get(COOKIE, "")
        if cookie and request.headers.get("x-dela") == "1":
            await anyio.to_thread.run_sync(tokens.logout, url, cookie)
        resp = _json({"ok": True})
        resp.delete_cookie(COOKIE, path="/")
        # Выход — и из общего входа Ковчега: иначе кука владельца тут же впустила бы снова.
        domain = family.domain_of(cfg.public_url)
        if domain and request.headers.get("x-dela") == "1":
            for c in family.clear_cookies(domain):
                resp.headers.append("set-cookie", c)
        return resp

    async def me(request: Request):
        who = await auth(request)
        if not who:
            return _err("нужен вход", 401)
        # Вид и меню Ковчега из Свода (этап 7): токены — всем (вид у Ковчега один), меню — владельцу: в нём его
        # направления Круга жизни с подписями, а команде сервисов всё равно нет.
        ui = await anyio.to_thread.run_sync(kovcheg_ui.effective, url)
        if _scope(who):
            # Узкий токен службы (№4, 15.10.2026) выпущен на владельца, но он не владелец: только вид Ковчега — «Дому» нужны
            # look.pages (меню он читает видом svod ui.*, своим правом). Без имени, роли, доступа, денег, настроек,
            # telegram_id, адресов сервисов (nav) и меню: в нём направления Круга жизни владельца, а «Еде», «Спорту» и
            # «Деньгам» ui.* не положен и видом.
            look = {**{k: v for k, v in look_owner.items() if k not in ("nav", "debug_from")}, "tokens": ui["tokens"],
                    "pages": list(kovcheg_ui.PAGES)}
            return _json({"ok": True, "user": who.user, "kind": who.kind, "features": store.FEATURES, "look": look})
        info = await anyio.to_thread.run_sync(_user_info, url, who.user)
        owner = info.get("role") == "owner"
        look = {**(look_owner if owner else look_team), "tokens": ui["tokens"]}
        if owner:
            # pages — страницы-двойники веба Дел для больших кнопок меню (kovcheg_ui.PAGES): нет страницы — нет кнопки.
            look["menu"], look["pages"] = ui["menu"], list(kovcheg_ui.PAGES)
        return _json({"ok": True, "user": who.user, **info, "kind": who.kind, "claude": bool(cfg.anthropic_key),
                      "features": store.FEATURES, "look": look})

    async def sync(request: Request):
        who = await auth(request)
        if not who:
            return _err("нужен вход", 401)
        # Узким токенам синк не положен — закрыт белым списком путей (guard, SCOPED_PATHS).
        try:
            since = int(request.query_params.get("since", "0"))
        except ValueError:
            return _err("since — целое число", 400)
        zas_rev = request.query_params.get("zas")  # версия ленты Засечки у телефона (dela_0038)
        out = await anyio.to_thread.run_sync(store.sync, url, who.user, since, zas_rev)
        return _json({"ok": True, **out})

    async def ops(request: Request):
        who = await auth(request)
        if not who:
            return _err("нужен вход", 401)
        body = await request.body()
        if len(body) > MAX_BODY:
            return _err("пачка больше 8 МБ — дели на части", 413)
        if request.headers.get("content-encoding", "").lower() == "gzip":
            body = gzip.decompress(body)
        try:
            items = json.loads(body).get("ops")
        except (ValueError, AttributeError):
            return _err("ожидается JSON {\"ops\": [...]}", 400)
        if not isinstance(items, list) or len(items) > MAX_OPS:
            return _err(f"ops — список до {MAX_OPS} операций", 400)
        sc = _scope(who)
        if sc and any(not isinstance(o, dict) or o.get("op") not in sc["ops"]
                      or (o.get("op") not in sc.get("free_ops", ())
                          and not str(o.get("key") or "").startswith(sc["svod_prefix"])) for o in items):
            if not sc["ops"] - set(sc.get("free_ops", ())):
                extra = "".join(f" и {o}" for o in sorted(sc.get("free_ops", ())))
                return _err(f"службе {who.name} — только чтение {sc['svod_prefix']}*{extra}", 403)
            return _err(f"службе {who.name} можно только {', '.join(sorted(sc['ops']))} с ключами {sc['svod_prefix']}*", 403)
        # Команды Засечки (zasechka.py) — дело владельца с его веба и телефона, а не служб с его токеном (встречи, бот).
        if who.kind == "service" and any(isinstance(o, dict) and str(o.get("op") or "").startswith(("zasechka.", "zas.")) for o in items):
            return _err(f"службе {who.name} команды Засечки не положены", 403)
        out = await anyio.to_thread.run_sync(lambda: store.apply_ops(url, who.user, items, who.via, who.actor))
        bad = [r for r in out["results"] if not r.get("ok")]
        if bad:
            # Какая операция и над чем (отладка 16.10.2026): одной фразой ошибки не понять, что повторил телефон.
            what = " ".join(x for x in (str(bad[0].get("op") or ""), str(bad[0].get("id") or "")[:8]) if x)
            log.info("ops %s: %d из %d не приняты, первая: %s: %s", who.name, len(bad), len(items), what or "?",
                     bad[0].get("error"))
        return _json({"ok": True, **out})

    async def view(request: Request):
        who = await auth(request)
        if not who:
            return _err("нужен вход", 401)
        name = request.path_params["name"]
        # Страницы-двойники (twins.py) — день, лента и диктовки владельца: его вебу и телефону, не службам с его токеном.
        if name in twins.VIEWS and who.kind == "service":
            return _err(f"службе {who.name} этот вид не положен", 403)
        if name == "debug" and who.kind == "service":  # записки отладки — экран владельца (debug.py), не службам
            return _err(f"службе {who.name} этот вид не положен", 403)
        if name == "when" and not _scope(who):
            # «Когда» в карточке дела (13.10.2026, when.py): фраза → срок и напоминание. Путь — вид, а не новый адрес:
            # список адресов Дел на Aeza закрытый, а /api/view/<имя> в нём уже есть. local=1 — только свой разбор
            # (пока человек печатает), без него непонятое спрашиваем у Claude; date=1 — нужен только день.
            q = request.query_params
            try:
                out = await anyio.to_thread.run_sync(lambda: when.understand(
                    url, who.user, q.get("q") or "", cfg.anthropic_key, cfg.claude_proxy,
                    use_model=q.get("local") != "1", only_date=q.get("date") == "1"))
            except when.WhenError as e:
                return _json({"ok": False, "error": str(e)})
            except Exception as e:  # noqa: BLE001 — сеть, ключ, лимит: человеку коротко, в журнал подробно
                log.exception("«когда» %s", who.name)
                return _json({"ok": False, "error": f"Claude недоступен: {type(e).__name__} — напиши проще"})
            return _json(out)
        if name == "helper_inbox" and "wait" in request.query_params and not _scope(who):
            # Долгий опрос службы помощника (15.12.2026, capture.helper_wait): фраза с «Д» уходит ей за доли секунды,
            # а служба стучится раз в полминуты. Без wait — обычный вид ниже.
            try:
                wait = float(request.query_params["wait"])
            except ValueError:
                wait = 0.0
            return _json({"ok": True, **(await capture.helper_wait(url, who.user, wait))})
        params = {k: v for k, v in request.query_params.items()
                  if k in {"sphere", "person_id", "project_id", "deal_id", "q", "status", "closed_days",
                           # Свод и «кто это» (06.10.2026)
                           "key", "prefix", "phone", "telegram", "telegram_id", "email",
                           # «Где мы» (10.10.2026): аватар одного телефона
                           "device",
                           # Встречи (12.10.2026): карточка (id, ref, окно расшифровки, сырьё) и список (сортировка,
                           # даты, убранные, неразобранные). Без них вид молча получал пусто: карточка — «нужен id».
                           "id", "ref", "around", "lines", "raw", "sort", "dir", "since", "until", "archived",
                           "unnamed", "limit",
                           # Дайджест Telegram (13.10.2026, digest.py): за сколько суток список
                           "days",
                           # Страницы-двойники (14.10.2026, twins.py): какие сутки показать
                           "day",
                           # «Только тебе» (dela_0027): отбор вида insights по компании, встрече и состоянию
                           "org_id", "meeting_id", "state",
                           # Очередь «Подскажи» (15.10.2026, шаг 2 петли, asks.py): на какой миг фаза и числа — дайджест
                           # зовёт концом окна сводки, проверка — своим часом. Без строки здесь вид молча считал бы «сейчас».
                           "at"}}
        sc = _scope(who)
        if sc:
            if name not in sc["views"]:
                return _err(f"службе {who.name} этот вид не положен", 403)
            if name == "svod":
                if params.get("key"):
                    if not _may_read(sc, params["key"]):
                        return _err(f"службе {who.name} — только {sc['svod_prefix']}*", 403)
                    params.pop("prefix", None)
                else:
                    params["prefix"] = sc["svod_prefix"] + (params.pop("prefix", "") or "").removeprefix(sc["svod_prefix"])
        try:
            out = await anyio.to_thread.run_sync(lambda: store.view(url, who.user, name, **params))
        except store.OpError as e:
            return _err(str(e), 400)
        return _json({"ok": True, **out})

    # Разбор Claude — заданием: ответ модели бывает дольше минуты, а роутер и nginx
    # долгие запросы рвут. POST отдаёт номер сразу, веб спрашивает GET по номеру;
    # оборванная связь не плодит повторов — дела заводит задание, а не запрос.
    # Два разбора разом на весь сервис; ограничитель — внутри цикла событий.
    jobs: dict[str, dict] = {}
    slots: list[anyio.CapacityLimiter] = []

    async def run_parse(job: dict, who: tokens.Who, text: str, defaults: dict) -> None:
        try:
            out = await anyio.to_thread.run_sync(
                lambda: parse.run(url, who.user, text, defaults, cfg.anthropic_key, cfg.claude_proxy,
                                  via=who.via, actor=who.actor),
                limiter=slots[0],
            )
            job.update(status="done", result=store.jsonable(out))
            log.info("разбор %s: %d знаков, дел %d, заметок %d, токены %s",
                     who.name, len(text), len(out["tasks"]), len(out["notes"]), out.get("usage"))
        except (parse.ParseError, claude_guard.Stopped) as e:  # стоит защитой от петли — словами, не «Claude недоступен»
            job.update(status="error", error=str(e))
        except Exception as e:  # сеть, ключ, лимит — человеку коротко, в журнал подробно
            log.exception("разбор %s", who.name)
            job.update(status="error", error=f"Claude недоступен: {type(e).__name__}")

    async def parse_start(request: Request):
        who = await auth(request)
        if not who:
            return _err("нужен вход", 401)
        try:
            body = await request.json()
            text = str(body.get("text") or "").strip()
        except (ValueError, AttributeError):
            return _err("ожидается JSON {\"text\": ...}", 400)
        if not text:
            return _err("пусто — нечего разбирать", 422)
        if not cfg.anthropic_key:
            return _err("разбор Claude не настроен: нет ключа в dela.env", 422)
        # Суточный предел не-владельцу (аудит №12, claude_guard.quota): 20 разборов; владелец и службы — без него.
        try:
            await anyio.to_thread.run_sync(claude_guard.quota, url, who.user, "parse")
        except claude_guard.OverQuota as e:
            return _err(str(e), 429)
        defaults = {}
        for k in ("project_id", "person_id"):
            v = body.get(k)
            if v:
                try:
                    defaults[k] = str(uuid.UUID(str(v)))
                except ValueError:
                    return _err(f"{k} — не uuid", 400)
        now = time.monotonic()
        for k in [k for k, j in jobs.items() if now - j["at"] > JOB_TTL and j["status"] != "run"]:
            del jobs[k]
        if not slots:
            slots.append(anyio.CapacityLimiter(2))
        jid = secrets.token_urlsafe(12)
        job = jobs[jid] = {"user": who.user, "status": "run", "at": now}
        job["task"] = asyncio.get_running_loop().create_task(run_parse(job, who, text, defaults))
        return _json({"ok": True, "job": jid}, 202)

    # Правка словами (микрофон у дела, строка Claude) — тем же заданием, что разбор.
    async def run_ask(job: dict, who: tokens.Who, text: str, scope: dict) -> None:
        try:
            out = await anyio.to_thread.run_sync(
                lambda: ask.run(url, who.user, text, scope, cfg.anthropic_key, cfg.claude_proxy,
                                via=who.via, actor=who.actor),
                limiter=slots[0],
            )
            job.update(status="done", result=store.jsonable(out))
            log.info("правка %s: %d знаков, дел на экране %d, предложений %d, путь %s, поправлено %d, заведено %d, "
                     "решено в «Новом» %d, токены %s",
                     who.name, len(text), len(scope.get("task_ids") or []), len(scope.get("suggestion_ids") or []),
                     out.get("route"), len(out.get("changed") or []), len(out.get("tasks") or []),
                     len(out.get("decided") or []), out.get("usage"))
        except (ask.AskError, parse.ParseError, claude_guard.Stopped) as e:
            job.update(status="error", error=str(e))
        except Exception as e:  # сеть, ключ, лимит — человеку коротко, в журнал подробно
            log.exception("правка %s", who.name)
            job.update(status="error", error=f"Claude недоступен: {type(e).__name__}")

    async def ask_start(request: Request):
        who = await auth(request)
        if not who:
            return _err("нужен вход", 401)
        try:
            body = await request.json()
            text = str(body.get("text") or "").strip()
        except (ValueError, AttributeError):
            return _err("ожидается JSON {\"text\": ..., \"scope\": ...}", 400)
        if not text:
            return _err("пусто — скажи, что сделать", 422)
        raw = body.get("scope") if isinstance(body.get("scope"), dict) else {}
        # «Для этого» (15.10.2026) работает и без ключа: дело внутри заводится названием, как сказано (ask.run).
        step_only = raw.get("card") == "task" and bool(raw.get("step"))
        scope: dict = {"title": str(raw.get("title") or "")[:200]}
        try:
            for k in ("task_ids", "visible_ids", "selected_ids"):  # экран: дела страницы, в окне, выбранные
                scope[k] = [str(uuid.UUID(str(x))) for x in (raw.get(k) or [])][:ask.MAX_TASKS]
            for k in ("deal_ids", "visible_deal_ids"):  # сделки на экране: Воронка, клиенты, человек
                scope[k] = [str(uuid.UUID(str(x))) for x in (raw.get(k) or [])][:ask.MAX_DEALS]
            scope["suggestion_ids"] = [str(uuid.UUID(str(x))) for x in (raw.get("suggestion_ids") or [])][:ask.MAX_SUGS]
            for k in ("focus", "open", "project_id", "person_id", "deal_id"):
                if raw.get(k):
                    scope[k] = str(uuid.UUID(str(raw[k])))
        except (ValueError, TypeError):
            return _err("scope: id — не uuid", 400)
        if raw.get("card") in ("client", "person", "deal"):
            scope["card"] = raw["card"]  # карточка на экране: Claude видит и правит её (ask.card_ops)
        if raw.get("card") == "task":
            # Карточка дела (13.10.2026): Claude видит только это дело; «Кстати» — мысль вдогонку к нему.
            if not scope.get("open"):
                return _err("scope: карточке дела нужен open — id дела", 400)
            scope.update(card="task", kstati=bool(raw.get("kstati")))
            # «Для этого» (15.10.2026): всё сказанное — новые дела внутри этого, само дело не меняется.
            if raw.get("step"):
                scope["step"] = True
        # Разговор в окне ответа (09.10.2026): веб шлёт его с каждой репликой, а сюда он не доходил — Claude не видел,
        # о чём спрашивал (13.10.2026). Только строки: что сказал, что ответил, что сделано (ask._history режет длину).
        # Разговор под строкой (13.10.2026): его номер — экран разговора один на все реплики (кэш, ask._snapshot).
        talk = "".join(ch for ch in str(raw.get("talk_id") or "") if ch.isalnum() or ch in "-_")[:64]
        if talk:
            scope["talk_id"] = talk
        if isinstance(raw.get("history"), list):
            # ids (16.10.2026, записи 21–22) — дела, которые реплика завела и поправила: Claude видит их свежими хвостом
            # («ДЕЛА ИЗ ЭТОГО РАЗГОВОРА»), голова экрана под кэшем та же. Только uuid, до ask.TALK_IDS на реплику; чужое
            # и невидимое отсеет RLS при чтении (ask._talk_rows). Кривой id — мимо, без отказа: это память разговора.
            scope["history"] = []
            for x in raw["history"][-ask.TALK_TURNS:]:
                if not isinstance(x, dict):
                    continue
                turn = {k: str(x.get(k) or "")[:2000] for k in ("said", "reply", "done")}
                ids = list(dict.fromkeys(i for i in (_uuid_or_none(v) for v in (x.get("ids") if isinstance(x.get("ids"), list)
                                                                                   else [])[:ask.TALK_IDS * 2]) if i))
                if ids:
                    turn["ids"] = ids[:ask.TALK_IDS]
                scope["history"].append(turn)
        now = time.monotonic()
        for k in [k for k, j in jobs.items() if now - j["at"] > JOB_TTL and j["status"] != "run"]:
            del jobs[k]
        if not step_only:
            # Захват (15.10.2026): «напомни в 12 …», «позвонить Ивану на неделе» раскладывает правило — без Claude, без
            # ключа и вне суточного предела не-владельцу: Claude не зовётся — считать нечего (поезд 16.10.2026, стык
            # захвата и предела вагона 1 — как у «Для этого»). Не узнало: без ключа — отказ словами, как раньше; с
            # ключом — Claude, и ask.run второй раз правило не спрашивает (rule_tried ставит только сервер).
            got = await anyio.to_thread.run_sync(lambda: ask.rule_first(url, who.user, text, scope, who.via, who.actor))
            if got:
                jid = secrets.token_urlsafe(12)
                jobs[jid] = {"user": who.user, "status": "done", "at": now, "result": store.jsonable(got)}
                return _json({"ok": True, "job": jid}, 202)
            if not cfg.anthropic_key:
                return _err("Claude не настроен: нет ключа в dela.env", 422)
            scope["rule_tried"] = True
        # Суточный предел не-владельцу (аудит №12): 40 правок словами в сутки по Москве — когда дело дошло до Claude.
        try:
            await anyio.to_thread.run_sync(claude_guard.quota, url, who.user, "ask")
        except claude_guard.OverQuota as e:
            if not step_only:
                return _err(str(e), 429)
            # «Для этого» сверх предела — не отказ, а дело названием без Claude, как без ключа (правило 27: «работает
            # и без Claude»; стык вагонов поезда 16.10 — предел не должен отнимать то, что работает без ключа).
            scope["no_claude"] = True  # ставит только сервер: из raw это поле не берётся
        if not slots:
            slots.append(anyio.CapacityLimiter(2))
        jid = secrets.token_urlsafe(12)
        job = jobs[jid] = {"user": who.user, "status": "run", "at": now}
        job["task"] = asyncio.get_running_loop().create_task(run_ask(job, who, text, scope))
        return _json({"ok": True, "job": jid}, 202)

    async def parse_poll(request: Request):
        who = await auth(request)
        if not who:
            return _err("нужен вход", 401)
        job = jobs.get(request.path_params["job"])
        if not job or job["user"] != who.user:
            return _err("нет такого разбора", 404)
        if job["status"] == "run":
            return _json({"ok": True, "status": "run"})
        if job["status"] == "error":
            return _json({"ok": False, "status": "error", "error": job["error"]})
        return _json({"ok": True, "status": "done", **job["result"]})

    async def settings(request: Request):
        """«Настройки» веба: свои настройки; владельцу — ещё траты Claude в Делах."""
        who = await auth(request)
        if not who:
            return _err("нужен вход", 401)
        # Узкие токены служб (Деньги, Еда, Спорт, «Дом») действуют от имени владельца — без запрета они видели бы его
        # настройки и траты Claude (аудит трат 14.10.2026). Запрет — белым списком путей (guard, SCOPED_PATHS).
        info = await anyio.to_thread.run_sync(_user_info, url, who.user)
        # Модель и глубина Claude — дороги владельца (llm.ROUTES, Свод models.dela), а не настройка человека (13.10.2026).
        routes = await anyio.to_thread.run_sync(lambda: {k: dict(zip(("model", "effort"), llm.route(url, k))) for k in llm.ROUTES})
        out = {"ok": True, "settings": info.get("settings") or {}, "claude": bool(cfg.anthropic_key), "routes": routes}
        if info.get("role") == "owner":
            out["cost"] = await anyio.to_thread.run_sync(llm.spent, url)
            # «Что видит команда» (аудит №9): переключатель встреч — Свод privacy.team, правит только владелец.
            out["privacy"] = {"meetings": await anyio.to_thread.run_sync(_team_sees, url)}
            # «Вид и меню» (этап 7): что сейчас действует, с какой версии Свода, и заводское — для «Вернуть заводское».
            # Сервисы — какие ключи этому вебу знакомы (адреса из настроек компа): редактор не даст поставить чужой.
            ui = await anyio.to_thread.run_sync(kovcheg_ui.effective, url)
            out["ui"] = {**ui, "factory": {"menu": kovcheg_ui.FACTORY_MENU, "look": kovcheg_ui.FACTORY_LOOK},
                         "catalog": [{"key": k, "name": n, "icon": i} for k, (n, i) in kovcheg_ui.CATALOG.items()],
                         "tokens_all": list(kovcheg_ui.TOKENS)}
        return _json(out)

    # Напоминания в Telegram: шлёт бот Ковчега (служба встреч), Дела отдают ему «что пора»
    # и принимают его кнопки. Чужому токену — 403: телефону и вебу эти пути не нужны.
    async def bot(request: Request) -> tuple[tokens.Who | None, JSONResponse | None]:
        who = await auth(request)
        if not who:
            return None, _err("нужен вход", 401)
        if who.kind != "service" or who.name != store.REMIND_BOT:
            return None, _err("только боту напоминаний", 403)
        return who, None

    async def reminders_due(request: Request):
        who, bad = await bot(request)
        if bad:
            return bad
        return _json(await anyio.to_thread.run_sync(remind.due, url, cfg.public_url))

    async def reminders_act(request: Request):
        who, bad = await bot(request)
        if bad:
            return bad
        try:
            body = await request.json()
            tg, ref, action = int(body["telegram_id"]), str(body["num"]), str(body["action"])
            minutes = int(body.get("minutes") or 60)
        except (ValueError, TypeError, KeyError, AttributeError):
            return _err("ожидается JSON {\"telegram_id\", \"num\", \"action\", \"minutes\"?}", 400)
        try:
            out = await anyio.to_thread.run_sync(lambda: remind.act(url, tg, ref, action, minutes))
        except store.OpError as e:
            return _err(str(e), 422)
        log.info("напоминание: кнопка %s у #%s (%s)", action, ref, out["user"])
        return _json(out)

    async def task(request: Request):
        who = await auth(request)
        if not who:
            return _err("нужен вход", 401)
        out = await anyio.to_thread.run_sync(task_card, url, who.user, request.path_params["ref"])
        if out is None:
            return _err("нет такого дела или оно не видно", 404)
        return _json({"ok": True, **out})

    # Звук тейка «П» — на распознавание компу (23.11.2026). Телефон владельца ходит дверью архива (общий токен
    # телефона), а у телефонов семьи архива нет: им комп так и не включался, всё шло через Google. Здесь — та же
    # дверь своим токеном устройства Дел и только семье (crm.users.family): чужой голос на домашний комп не пишем,
    # службам компа распознаватель ни к чему. Передаёт как есть тот же `pravka_archive.sluh.forward` (договор
    # `contract/sluh.json`): ошибки «Слуха» — его кодом, 503 — телефон берёт Google.
    async def asr(request: Request, action: str):
        who = await auth(request)
        if not who:
            return _err("нужен вход", 401)
        if who.kind != "device":
            return _err("распознавание звука — только телефону", 403)

        if not await anyio.to_thread.run_sync(in_family, who.user):
            return _err("распознавание на домашнем компе — только семье", 403)
        return await sluh.forward(cfg.sluh_url, request, action)

    def in_family(user: str) -> bool:
        # Флаг семьи — тот же, что у дайджеста и карточек людей (dela_0008; ставит только владелец командой family).
        with db.session(url, user, via="app") as conn:
            row = conn.execute("SELECT family FROM crm.users WHERE id = %s", (user,)).fetchone()
        return bool(row and row["family"])

    # Чистка «П» семейной Правки ключом сервера (11.12.2026, family_claude.py): у телефонов семьи своего ключа Claude
    # нет. Те же двое ворот, что у «Слуха»: устройство и флаг семьи. Ошибки — в форме Anthropic, их читает телефон.
    async def claude(request: Request):
        who = await auth(request)
        if not who:
            return family_claude.error("Телефон не подключён к дому — нужен вход", 401, "authentication_error")
        if who.kind != "device":
            return family_claude.error("Claude ключом сервера — только телефону", 403, "permission_error")
        if not await anyio.to_thread.run_sync(in_family, who.user):
            return family_claude.error("Claude ключом сервера — только семье", 403, "permission_error")
        return await family_claude.handle(request, who, url, cfg.anthropic_key, cfg.claude_proxy)

    async def asr_chunk(request: Request):
        return await asr(request, "chunk")

    async def asr_end(request: Request):
        return await asr(request, "end")

    async def asr_drop(request: Request):
        return await asr(request, "drop")

    routes = [
        ("/health", health, None),
        ("/", page, None),
        ("/static/{name}", static, None),
        ("/t", todo_page, None),
        ("/auth/redeem", redeem, ["POST"]),
        ("/auth/logout", logout, ["POST"]),
        ("/api/me", me, None),
        ("/api/sync", sync, None),
        ("/api/ops", ops, ["POST"]),
        ("/api/view/{name}", view, None),
        ("/api/task/{ref}", task, None),
        ("/api/parse", parse_start, ["POST"]),
        ("/api/parse/{job}", parse_poll, None),
        ("/api/ask", ask_start, ["POST"]),
        ("/api/ask/{job}", parse_poll, None),  # задания общие с разбором
        ("/api/settings", settings, None),
        ("/api/reminders/due", reminders_due, None),
        ("/api/reminders/act", reminders_act, ["POST"]),
        ("/api/asr/chunk", asr_chunk, ["POST"]),
        ("/api/asr/end", asr_end, ["POST"]),
        ("/api/asr/drop", asr_drop, ["POST"]),
        ("/api/claude", claude, ["POST"]),
    ]
    # Каждый /api/-путь — через guard (белый список узких токенов): новый путь, добавленный сюда, закрыт им сам.
    # Захват (capture.py): фразы, которые правило не узнало, разбирает фоновый цикл. Служба (python -m pravka_dela serve)
    # заводит его сама рядом с прочими циклами; тестовой копии (dev.py) его включает DELA_CAPTURE_LOOP=1 — без него
    # «ждёт модели» в копии так и висело бы. Тесты (TestClient) его не включают: им фон не нужен.
    lifespan = None
    if os.environ.get("DELA_CAPTURE_LOOP") == "1":

        @contextlib.asynccontextmanager
        async def lifespan(app):
            task = asyncio.create_task(capture.loop(url, cfg.anthropic_key, cfg.claude_proxy))
            try:
                yield
            finally:
                task.cancel()

    return Starlette(routes=[Route(p, guard(p, fn) if p.startswith("/api/") else fn, methods=m) for p, fn, m in routes],
                     lifespan=lifespan)


def _user_info(url: str, user: str) -> dict:
    """Имя и что человеку открыто: веб по этому прячет «Деньги» и время Засечки. telegram_id — свой же:
    по нему Встречи узнают владельца (одна правда — crm.users, 06.10.2026), а не по числу в своём коде."""
    with db.session(url, user, via="view") as conn:
        row = conn.execute(
            "SELECT name, role, clients, crm.money_ok(id) AS money, crm.is_partner(id) AS partner, settings, telegram_id "
            "FROM crm.users WHERE id = %s", (user,)
        ).fetchone()
    if not row:
        return {"name": user, "role": "member", "clients": "own", "money": False, "partner": False, "settings": {},
                "telegram_id": None}
    # partner — видит карту клиентов (#/clients, karta.py): владелец и партнёр по бизнесу (dela_0041)
    return {"name": row["name"], "role": row["role"], "clients": row["clients"], "money": row["money"],
            "partner": row["partner"], "settings": row["settings"] or {}, "telegram_id": row["telegram_id"]}


def _team_sees(url: str) -> str:
    with db.session(url, "system", via="view") as conn:
        return store.team_sees_meetings(conn)


def task_card(url: str, user: str, ref: str) -> dict | None:
    """Дело, его комментарии, журнал и откуда оно (наговорка, встреча, Telegram). Журнал читает
    system — но только после того, как сама база показала дело этому пользователю.

    Хозяину дела — и журнал его строки Круга (15.10.2026): «Вложить в…», «Вынуть», «Зачем», направления живут в
    tasks.krug, и до того карточка не показывала, когда и куда дело вложили. Остальным — нет: Круг личный (правило 19).
    У строки журнала — entity (tasks.tasks или tasks.krug)."""
    with db.session(url, user, via="view") as conn:
        t = store.task_by(conn, ref)
        if not t:
            return None
        comments = conn.execute(
            "SELECT * FROM tasks.comments WHERE task_id = %s AND deleted_at IS NULL ORDER BY created_at", (t["id"],)
        ).fetchall()
        origin = store.task_origin(conn, t)
    # Журнал — store.task_history: читает system, а не владельцу у дел из Telegram и встреч — без заметки (аудит №8);
    # хозяину дела — и строки Круга (krug=True, 15.10.2026: когда и куда дело вложили или вынули), команде — нет.
    # Комментарии приватные (private) база отдаёт только автору — их фильтр здесь не нужен.
    history = store.task_history(url, t, user, krug=True)
    return store.jsonable({"task": t, "comments": comments, "history": history, "origin": origin})
