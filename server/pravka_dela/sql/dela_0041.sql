-- Карта клиентов (11.12.2026, karta.py; веб — #/clients в /t). Владелец: «с партнёром сделать карту наших клиентов:
-- плитки по текущим проектам — общая ситуация (Sonnet), что сделать (открытое и ждём), счета, последние встречи с
-- содержанием; открываешь — CRM, но упрощённый». И про доступ: «встречи с расшифровкой и итогами плюс рабочие
-- переписки (без семьи, семейных и личных чатов). Партнёр по бизнесу должен знать всё».
--
-- Поэтому — явный флаг «партнёр», а не ослабление правил команды (правило 26 остаётся: команда видит факт встречи):
-- • crm.users.partner — меняет только владелец командой partner (crm.users_guard); партнёр — тот, у кого ещё и
--   clients = all и деньги: флаг без них ничего не открывает;
-- • crm.is_partner(кто) — владелец или такой партнёр;
-- • crm.situations — «общая ситуация» клиента словами Sonnet (ночная пачка karta.tick); вход сводки — дела, сделки,
--   рабочие встречи с итогами, хронология с рабочей перепиской дайджеста без семьи; видят только владелец и партнёры;
-- • crm.partner_meetings(клиент, сколько) — рабочие встречи клиента с итогом и договорённостями партнёру (встречи под
--   RLS «только владельцу», dela_0010): только сфера work, клиент — клиент, без убранных и без двойника, у которого
--   текста больше (Zoom и Plaud одной встречи, crm.meeting_twins).

SELECT set_config('dela.actor', 'svc:migrate', true), set_config('dela.via', 'system', true),
       set_config('dela.user', 'system', true);

ALTER TABLE crm.users ADD COLUMN partner boolean NOT NULL DEFAULT false;
COMMENT ON COLUMN crm.users.partner IS 'Партнёр по бизнесу (карта клиентов, dela_0041): видит «общую ситуацию» клиентов и рабочие встречи с итогами. Действует только вместе с clients = all и деньгами. Меняет только владелец командой partner (python -m pravka_dela partner <кто>).';

CREATE OR REPLACE FUNCTION crm.users_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF crm.me() IS DISTINCT FROM 'system'
       AND (NEW.role, NEW.clients, NEW.sees_money, NEW.person_id, NEW.telegram_id, NEW.family, NEW.partner)
       IS DISTINCT FROM (OLD.role, OLD.clients, OLD.sees_money, OLD.person_id, OLD.telegram_id, OLD.family, OLD.partner) THEN
        RAISE EXCEPTION 'Дела: роль, доступ к клиентам и деньгам, семью и партнёрство меняет только владелец (команды user, family и partner)';
    END IF;
    RETURN NEW;
END $$;

-- Мимо RLS, как остальные функции видимости: политики спрашивают про строку users того, кто смотрит.
CREATE FUNCTION crm.is_partner(u text) RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER
SET search_path = crm, pg_temp AS $$
    SELECT u = 'system' OR u = crm.owner_id()
        OR coalesce((SELECT partner AND clients = 'all' AND sees_money FROM crm.users WHERE id = u), false)
$$;
COMMENT ON FUNCTION crm.is_partner(text) IS 'Владелец или партнёр (crm.users.partner вместе с clients = all и деньгами): карта клиентов — «общая ситуация» и рабочие встречи с итогами (dela_0041).';

CREATE TABLE crm.situations (
    project_id  uuid PRIMARY KEY REFERENCES crm.projects ON DELETE CASCADE,
    text        text NOT NULL CHECK (btrim(text) <> ''),
    -- Пульс клиента одним словом для цвета плитки: moving — движется, waiting — мяч у них, stuck — застыло.
    pulse       text CHECK (pulse IN ('moving', 'waiting', 'stuck')),
    facts_md5   text NOT NULL,
    model       text,
    usd         numeric(10, 6),
    made_at     timestamptz NOT NULL DEFAULT now()
);
COMMENT ON TABLE crm.situations IS 'Карта клиентов (dela_0041): «общая ситуация» клиента словами Sonnet 5.5 — ночная пачка karta.tick, только когда вход сводки поменялся (facts_md5). Видят владелец и партнёры (crm.is_partner); пишет служба.';

ALTER TABLE crm.situations ENABLE ROW LEVEL SECURITY;
CREATE POLICY see ON crm.situations FOR SELECT
    USING (crm.is_partner(crm.me()) AND crm.sees_project(crm.me(), project_id));
CREATE POLICY sys ON crm.situations FOR ALL USING (crm.me() = 'system') WITH CHECK (crm.me() = 'system');

CREATE FUNCTION crm.partner_meetings(p uuid, n integer)
RETURNS TABLE (id uuid, started_at timestamptz, duration_min integer, kind text, title text, summary text,
               agreements jsonb, deal_id uuid, person_ids uuid[])
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = crm, pg_temp AS $$
    SELECT m.id, m.started_at, m.duration_min, m.kind, coalesce(nullif(btrim(m.title), ''), nullif(btrim(m.source_title), ''), 'Встреча'),
           m.summary, m.agreements, m.deal_id, m.person_ids
      FROM crm.meetings m JOIN crm.projects pr ON pr.id = m.project_id
     WHERE m.project_id = p AND m.archived_at IS NULL AND m.sphere = 'work' AND pr.kind = 'client'
       AND m.owner_id = crm.owner_id()
       AND crm.is_partner(crm.me()) AND crm.sees_project(crm.me(), p)
       AND NOT EXISTS (SELECT 1 FROM crm.meeting_twins(m.id) t JOIN crm.meetings o ON o.id = t
                        WHERE o.chars_n > m.chars_n OR (o.chars_n = m.chars_n AND o.id < m.id))
     ORDER BY m.started_at DESC
     LIMIT greatest(least(coalesce(n, 5), 50), 0)
$$;
COMMENT ON FUNCTION crm.partner_meetings(uuid, integer) IS 'Рабочие встречи клиента с итогом и договорённостями — владельцу и партнёрам (dela_0041), свежие сверху, без убранных и без менее полного двойника. Остальным — пусто.';
