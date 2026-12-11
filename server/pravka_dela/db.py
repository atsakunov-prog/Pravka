"""База Дел: миграции и подключение с контекстом пользователя.

Схемы crm и tasks живут в той же базе, что архив, и принадлежат той же роли
(владельцу базы): иначе ночной pg_dump ролью pravka споткнулся бы о чужие
таблицы. Служба ходит своей ролью (с завода dela_app) — у неё есть crm и
tasks и нет ни core, ни life. Миграции — файлы sql/dela_NNNN.sql, применённые
помнит общая core.migrations архива.
"""

from __future__ import annotations

import contextlib
from collections.abc import Iterator
from importlib import resources

import psycopg
from psycopg import sql
from psycopg.rows import dict_row

APP_TABLES = {
    # таблица: права роли службы (RLS решает, какие строки)
    "crm.users": "SELECT, INSERT, UPDATE",
    "crm.orgs": "SELECT, INSERT, UPDATE",
    "crm.people": "SELECT, INSERT, UPDATE",
    "crm.projects": "SELECT, INSERT, UPDATE",
    "crm.deals": "SELECT, INSERT, UPDATE",
    "crm.project_access": "SELECT, INSERT, UPDATE, DELETE",
    "crm.access_revoked": "SELECT",
    "crm.interactions": "SELECT, INSERT, UPDATE",
    "crm.payments": "SELECT, INSERT, UPDATE",
    "tasks.labels": "SELECT, INSERT",
    "tasks.tasks": "SELECT, INSERT, UPDATE",
    "tasks.comments": "SELECT, INSERT, UPDATE",
    "tasks.suggestions": "SELECT, INSERT, UPDATE",
    "tasks.dictations": "SELECT, INSERT, UPDATE",
    # Круг жизни: направления и «Зачем» — только хозяину (dela_0009); строка не удаляется, пустеет.
    "tasks.krug": "SELECT, INSERT, UPDATE",
    # Разделы проектов (dela_0036, вид Todoist): не удаляются — archived.
    "tasks.sections": "SELECT, INSERT, UPDATE",
    "crm.tokens": "SELECT, INSERT, UPDATE",
    "crm.sessions": "SELECT, INSERT, UPDATE, DELETE",
    "crm.login_requests": "SELECT, INSERT, UPDATE, DELETE",
    "crm.passkeys": "SELECT, INSERT, UPDATE, DELETE",
    "crm.ops_seen": "SELECT, INSERT, DELETE",
    "crm.state": "SELECT, INSERT, UPDATE",
    "crm.history": "SELECT",
    "crm.svod": "SELECT, INSERT, UPDATE",
    # Встречи (dela_0010): карточка с журналом; реплики расшифровки новая присылка заменяет целиком.
    "crm.meetings": "SELECT, INSERT, UPDATE",
    "crm.meeting_lines": "SELECT, INSERT, DELETE",
    "crm.meeting_raw": "SELECT, INSERT, UPDATE",
    # Дайджест Telegram (dela_0014): сводки службы дайджеста, только владельцу; строки не удаляются.
    "crm.digests": "SELECT, INSERT, UPDATE",
    # Команды Засечки из веба телефону (dela_0016): только владельцу; строки не удаляются.
    "crm.zasechka_cmds": "SELECT, INSERT, UPDATE",
    # Лента Засечки на сервере (dela_0038): куски режутся и сливаются — удаление нужно; журнал операций только
    # дописывается (триггер), режим — одна строка владельца.
    "crm.zas_entries": "SELECT, INSERT, UPDATE, DELETE",
    "crm.zas_ops": "SELECT, INSERT",
    "crm.zas_state": "SELECT, INSERT, UPDATE",
    # Настройки телефона (dela_0015): копия по устройству и журнал правок; правки не удаляются, телефон из списка —
    # пометкой hidden_at (новый снимок его вернёт).
    "crm.phone_devices": "SELECT, INSERT, UPDATE",
    "crm.phone_edits": "SELECT, INSERT, UPDATE",
    # Книга трат Claude и недельные советы (dela_0017): строки не удаляются — книга итогов дней и советы недель.
    "crm.claude_spend": "SELECT, INSERT, UPDATE",
    # Календарь Google (dela_0040): зеркало окна событий — служба встреч заменяет окно целиком, пропавшее в Google
    # удаляется; когда клала последний раз — одна строка на человека.
    "crm.cal_events": "SELECT, INSERT, UPDATE, DELETE",
    "crm.cal_sync": "SELECT, INSERT, UPDATE",
    "crm.claude_tips": "SELECT, INSERT, UPDATE",
    # Карта клиентов (dela_0041): «общая ситуация» клиента — строка заменяется новой сводкой.
    "crm.situations": "SELECT, INSERT, UPDATE, DELETE",
    # «Только тебе» (dela_0027): наблюдения только владельцу Дел; строки не удаляются (deleted_at), журнала нет.
    "crm.insights": "SELECT, INSERT, UPDATE",
    # Режим отладки (dela_0031, правило 28): записки владельца о багах; не удаляются — разобранная уходит статусом.
    "crm.debug_notes": "SELECT, INSERT, UPDATE",
    # Идеи у клиента, человека, сделки (dela_0032, захват): только хозяину; не удаляются — dropped.
    "crm.ideas": "SELECT, INSERT, UPDATE",
    # Снимок «Сейчас» по дням (dela_0034, plan.snap): только владельцу; строки не удаляются.
    "tasks.now_days": "SELECT, INSERT, UPDATE",
    # Книга выполнений (dela_0037): пишет только триггер базы, служба читает (хозяину — свои строки).
    "tasks.done_log": "SELECT",
}
# crm.v_interactions (dela_0025, аудит №9): хронология для показа — итог встречи владельцу с карточки, ссылка на веб
# встреч только хозяину записи, team_sees.
# crm.v_people, crm.v_orgs (dela_0026, аудит №10): карточки человека и компании — поля по тому, кто смотрит.
APP_VIEWS = ["tasks.v_tasks", "crm.v_deals", "crm.v_interactions", "crm.v_people", "crm.v_orgs"]
APP_SEQUENCES = ["tasks.task_num", "crm.zas_ops_n_seq"]
# Архив жизни для страниц-двойников (dela_0016): не схема life, а узкие функции — с них снят PUBLIC, право — здесь.
# Подъём родителя и его «Вернуть» (dela_0030, правило 27): пишут мимо RLS Круга — тоже только роли службы.
APP_FUNCTIONS = ["crm.life_rows(text, date, date)", "crm.life_ok()", "tasks.nest_rise(uuid)", "tasks.nest_fall(uuid)",
                 # Сутки ленты Засечки — в архив (dela_0038): узко, только zasechka.day и zasechka.reference.
                 "crm.zas_publish(text, text, jsonb, boolean)"]


def _sql_files() -> list[tuple[str, str]]:
    root = resources.files(__package__) / "sql"
    return sorted((i.name, i.read_text(encoding="utf-8")) for i in root.iterdir() if i.name.endswith(".sql"))


def migrate(owner_url: str, app_role: str, reader_role: str | None = None) -> list[str]:
    """Применяет недостающие dela_*.sql, раздаёт права роли службы и виды для Claude.

    Идёт ролью владельца базы. Повтор безвреден.
    """
    done: list[str] = []
    files = dict(_sql_files())
    with psycopg.connect(owner_url, autocommit=True) as conn:
        conn.execute("CREATE SCHEMA IF NOT EXISTS core")
        conn.execute(
            "CREATE TABLE IF NOT EXISTS core.migrations ("
            " name text PRIMARY KEY, applied_at timestamptz NOT NULL DEFAULT now())"
        )
        if not conn.execute("SELECT 1 FROM pg_roles WHERE rolname = %s", (app_role,)).fetchone():
            raise RuntimeError(
                f"Роли {app_role} нет: её заводит установщик Дел (install-dela.ps1) от суперпользователя."
            )
        done += apply_pending(conn, files)
        with conn.transaction():
            grant_app(conn, app_role)
        if reader_role and life_views(conn, reader_role):
            done.append("life_dela.sql")
    return done


def apply_pending(conn: psycopg.Connection, files: dict[str, str] | None = None) -> list[str]:
    """Недостающие dela_NNNN.sql по порядку, каждая своей транзакцией. Роль — владелец базы."""
    files = files if files is not None else dict(_sql_files())
    applied = {r[0] for r in conn.execute("SELECT name FROM core.migrations")}
    done = []
    for name in sorted(n for n in files if n.startswith("dela_")):
        if name in applied:
            continue
        with conn.transaction():
            conn.execute(files[name])
            conn.execute("INSERT INTO core.migrations (name) VALUES (%s)", (name,))
        done.append(name)
    return done


def grant_app(conn: psycopg.Connection, role: str) -> None:
    r = sql.Identifier(role)
    conn.execute(sql.SQL("GRANT USAGE ON SCHEMA crm, tasks TO {}").format(r))
    for table, privs in APP_TABLES.items():
        conn.execute(sql.SQL("GRANT " + privs + " ON {} TO {}").format(sql.SQL(table), r))
    for view in APP_VIEWS:
        conn.execute(sql.SQL("GRANT SELECT ON {} TO {}").format(sql.SQL(view), r))
    for seq in APP_SEQUENCES:
        conn.execute(sql.SQL("GRANT USAGE ON SEQUENCE {} TO {}").format(sql.SQL(seq), r))
    for fn in APP_FUNCTIONS:
        conn.execute(sql.SQL("GRANT EXECUTE ON FUNCTION " + fn + " TO {}").format(r))


def life_views(conn: psycopg.Connection, reader_role: str) -> bool:
    """Виды Дел в схеме life для Claude. Архив пересобирает life целиком на
    своём migrate и зовёт эту же функцию; здесь — на случай, если первым
    прошёл migrate Дел. Нет схемы life или задач — молча ничего."""
    have = conn.execute(
        "SELECT count(*) FROM pg_namespace WHERE nspname IN ('life', 'tasks')"
    ).fetchone()[0]
    if have < 2:
        return False
    files = dict(_sql_files())
    # Виды life читают колонки новых миграций Дел, а migrate архива (он идёт
    # первым в установщике) пересобирает life раньше, чем migrate Дел: поэтому
    # недостающие миграции Дел — здесь же. Права роли службы раздаст migrate Дел.
    apply_pending(conn, files)
    with conn.transaction():
        conn.execute(files["life_dela.sql"])
        r = sql.Identifier(reader_role)
        if conn.execute("SELECT 1 FROM pg_roles WHERE rolname = %s", (reader_role,)).fetchone():
            conn.execute(sql.SQL("GRANT SELECT ON ALL TABLES IN SCHEMA life TO {}").format(r))
            conn.execute(sql.SQL("GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA life TO {}").format(r))
    return True


@contextlib.contextmanager
def session(url: str, user: str, actor: str | None = None, via: str = "system") -> Iterator[psycopg.Connection]:
    """Одна транзакция от имени пользователя: RLS видит dela.user, журнал — actor и via.

    user — id пользователя или 'system'. actor — кто записан в журнал
    (с завода тот же пользователь; служба пишет 'svc:<имя>').
    """
    with psycopg.connect(url, row_factory=dict_row) as conn:
        with conn.transaction():
            conn.execute("SELECT set_config('dela.user', %s, true)", (user,))
            conn.execute("SELECT set_config('dela.actor', %s, true)", (actor or user,))
            conn.execute("SELECT set_config('dela.via', %s, true)", (via,))
            yield conn
