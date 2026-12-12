-- Карта клиентов: одна карта у владельца и партнёра (12.12.2026, karta.py; dela_0041). После выката у владельца было
-- 18 плиток, у партнёра 16: клиент на карте, если за 45 дней с ним что-то было, а считалось это под RLS того, кто
-- смотрит. У двух клиентов свежее было только в пунктах дайджеста — они всегда private (dela_0018), партнёру не видны,
-- и клиент для него «умирал». Владелец: «чини, чтобы у партнёра была та же карта».
--
-- Поэтому живость и свежесть клиента считают функции мимо RLS, как crm.partner_meetings: наружу уходит только
-- «жив / нет» и дата, а сами строки дайджеста, дел и встреч партнёру по-прежнему закрыты.
-- • crm.karta_fresh(клиент) — когда с клиентом что-то было: дело заведено или закрыто, контакт хронологии (без
--   упоминаний и убранных), рабочая встреча (как crm.partner_meetings). Владельцу и партнёру; остальным — пусто.
-- • crm.karta_live(клиент, дней) — на карте ли клиент: сделка не в архиве или свежее за столько дней.

SELECT set_config('dela.actor', 'svc:migrate', true), set_config('dela.via', 'system', true),
       set_config('dela.user', 'system', true);

CREATE FUNCTION crm.karta_fresh(p uuid) RETURNS timestamptz
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = crm, pg_temp AS $$
    SELECT CASE WHEN crm.is_partner(crm.me()) AND crm.sees_project(crm.me(), p) THEN greatest(
        (SELECT max(greatest(t.created_at, t.completed_at)) FROM tasks.tasks t WHERE t.project_id = p),
        (SELECT max(i.at) FROM crm.interactions i WHERE i.project_id = p AND i.deleted_at IS NULL AND NOT i.mention),
        (SELECT max(m.started_at) FROM crm.partner_meetings(p, 1) m))
    END
$$;
COMMENT ON FUNCTION crm.karta_fresh(uuid) IS 'Карта клиентов (dela_0042): когда с клиентом что-то было — дело, контакт хронологии (и приватный пункт дайджеста), рабочая встреча; мимо RLS, наружу только дата. Владельцу и партнёрам (crm.is_partner), остальным — NULL.';

CREATE FUNCTION crm.karta_live(p uuid, n_days integer) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = crm, pg_temp AS $$
    SELECT crm.is_partner(crm.me()) AND crm.sees_project(crm.me(), p) AND (
        EXISTS (SELECT 1 FROM crm.deals d WHERE d.project_id = p AND d.stage <> 'archive')
        OR coalesce(crm.karta_fresh(p) >= now() - make_interval(days => n_days), false))
$$;
COMMENT ON FUNCTION crm.karta_live(uuid, integer) IS 'Карта клиентов (dela_0042): клиент на карте — сделка не в архиве или с ним что-то было за n_days дней (crm.karta_fresh). Одинаково у владельца и партнёра; остальным — false.';
