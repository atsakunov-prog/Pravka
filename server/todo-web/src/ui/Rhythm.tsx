// Ритм (01.12.2026; правила — rhythm.ts). Две вещи:
//   • «Распорядок» на «Сегодня» — дом ежедневной корзины: регулярные дела без часа на этот день (завтрак, зарядка,
//     фортепиано…) — строкой галочек над лентой, а не вперемешку с делами. Отметил — дело уходит на свой следующий
//     день, а здесь остаётся зачёркнутым до конца дня (книга выполнений). «+» — новое регулярное, с завода каждый день.
//   • Страница «Ритм» (#/rhythm) — всё регулярное по частоте: каждый день, по будням, 3 и 2 раза в неделю, раз в неделю,
//     реже; у каждого — точки недели (план и сделанное); практики дерева без своего регулярного дела — кнопкой «Делать»
//     (повтор из ритма словами); сверху — баланс: регулярное по плану недели и нерегулярное сделанное.
import { useEffect, useState } from 'react';
import { addDays, plural } from '../dates.ts';
import { cls } from '../lib.ts';
import {
  doneOn, firstDue, freqOf, isRegular, loadRhythm, planDays, PRESET_DAYS, recurFromWords, RH, ruleWords, weekDone, type Freq,
} from '../rhythm.ts';
import { completeSoon, ops, S, toast, useStore } from '../store.ts';
import type { Recur, Task } from '../types.ts';
import { listed, mine } from '../views.ts';
import { uuid } from '../api.ts';
import { Icon } from './icons.tsx';
import { openQuick, openTask } from './state.ts';
import { Page } from './Views.tsx';

const WD = ['пн', 'вт', 'ср', 'чт', 'пт', 'сб', 'вс'];
const est = (m: number | null | undefined) => (m ? (m >= 60 ? `${Math.floor(m / 60)} ч${m % 60 ? ' ' + (m % 60) : ''}` : `${m} мин`) : '');

/** Счёт с сервера — при входе и раз в две минуты, пока вид открыт. */
function useRhythm() {
  useEffect(() => {
    loadRhythm();
    const t = setInterval(loadRhythm, 120_000);
    return () => clearInterval(t);
  }, []);
}

const tick = (t: Task) => {
  completeSoon(t);
  setTimeout(loadRhythm, 1500); // книга выполнений — после того как повтор ушёл на следующий день
};

const DAILY: Recur = { every: 'day', n: 1 };
const addRegular = (r: Recur, day = S.today) => openQuick({ due_date: firstDue(r, day), recur: r, due_rule: ruleWords(r) });

// ── «Распорядок» на «Сегодня» ────────────────────────────────────────────

export function RoutineBar({ day }: { day: string }) {
  useStore();
  useRhythm();
  const isToday = day === S.today;
  const regular = listed().filter((t) => mine(t) && isRegular(t) && !t.due_time);
  if (!regular.length) return null;
  const due = regular.filter((t) => t.due_date && (isToday ? t.due_date <= day : t.due_date === day));
  const done = isToday ? regular.filter((t) => t.due_date && t.due_date > day && doneOn(t.id, day)) : [];
  const all = due.length + done.length;
  return (
    <div className="routine">
      <div className="routine-h">
        <Icon name="repeat" size={14} />Распорядок
        <span className="n">{all ? `${done.length} из ${all}` : ''}</span>
        <span className="right">
          <a href="#/rhythm" className="routine-link">Ритм</a>
          <button className="icon-btn sm" title="Новое регулярное: каждый день" onClick={() => addRegular(DAILY, day)}><Icon name="plus" size={16} /></button>
        </span>
      </div>
      {all ? (
        <div className="routine-list">
          {due.map((t) => (
            <span key={t.id} className={cls('rt', t.due_date! < day && 'late')}>
              <button className="rt-cb" aria-label="Сделано" onClick={() => tick(t)}><Icon name="checkSm" size={12} sw={2} /></button>
              <span className="rt-t" role="button" tabIndex={0} onClick={() => openTask(t.id)}>{t.title}</span>
              {t.estimate_min ? <span className="rt-e">{est(t.estimate_min)}</span> : null}
            </span>
          ))}
          {done.map((t) => (
            <span key={t.id} className="rt done" title="Сделано сегодня — следующий раз уже стоит">
              <span className="rt-cb on"><Icon name="checkSm" size={12} sw={2} /></span>
              <span className="rt-t" role="button" tabIndex={0} onClick={() => openTask(t.id)}>{t.title}</span>
            </span>
          ))}
        </div>
      ) : <div className="routine-empty">Регулярного на этот день нет</div>}
    </div>
  );
}

// ── Страница «Ритм» ──────────────────────────────────────────────────────

interface Group { f: Freq; tasks: Task[]; practices: { g: Task; r: Recur | null }[] }

/** Практика без слов частоты в начале: «Каждый день делаю зарядку» — «Делаю зарядку». */
function practiceTitle(title: string) {
  const s = title.replace(/^(каждый день|каждую неделю|ежедневно|еженедельно|по пятницам)\s+/i, '').trim();
  return s ? s[0].toUpperCase() + s.slice(1) : title;
}

function makeRegular(g: Task, r: Recur) {
  const id = uuid();
  const task = { id, title: practiceTitle(g.title), due_date: firstDue(r, S.today), recur: r, due_rule: ruleWords(r), why_id: g.id };
  ops([{ op: 'task.create', task }]).then(() => {
    toast(`Регулярное: «${task.title}» — ${task.due_rule}`, () => ops([{ op: 'task.cancel', id }]).catch(() => {}));
    setTimeout(loadRhythm, 800);
  }).catch(() => {});
}

function WeekDots({ t }: { t: Task }) {
  const monday = RH.data?.monday || addDays(S.today, -((new Date(S.today).getUTCDay() + 6) % 7));
  const plan = planDays(t.recur);
  if (!plan.length) {
    const n = weekDone(t.id);
    return <span className={cls('rh-count', n > 0 && 'ok')}>{n ? `на этой неделе ${plural(n, 'раз', 'раза', 'раз')}` : 'на этой неделе ещё нет'}</span>;
  }
  return (
    <span className="rh-dots" title={`План: ${plan.map((d) => WD[d - 1]).join(', ')}`}>
      {WD.map((w, i) => {
        const day = addDays(monday, i);
        const on = plan.includes(i + 1) && day >= (t.created_at || '').slice(0, 10); // до того, как дело завели, плана не было
        const done = doneOn(t.id, day);
        return <i key={w} className={cls(on && 'plan', done && 'done', on && !done && day < S.today && 'missed', day === S.today && 'today', day > S.today && 'future')} title={w}>{w[0]}</i>;
      })}
    </span>
  );
}

export function RhythmView() {
  useStore();
  useRhythm();
  const regular = listed().filter((t) => mine(t) && isRegular(t));
  const practices = [...S.tasks.values()].filter((t) => t.goal && t.rhythm && t.status === 'open' && mine(t));
  const covered = new Set(regular.map((t) => t.why_id).filter(Boolean));
  const groups = new Map<string, Group>();
  const put = (f: Freq) => {
    if (!groups.has(f.key)) groups.set(f.key, { f, tasks: [], practices: [] });
    return groups.get(f.key)!;
  };
  for (const t of regular) put(freqOf(t.recur)!).tasks.push(t);
  for (const g of practices) {
    if (covered.has(g.id)) continue;
    const r = recurFromWords(g.rhythm);
    put(r ? freqOf(r)! : { key: 'cal', label: 'По календарю', perWeek: 0, order: 9 }).practices.push({ g, r });
  }
  const list = [...groups.values()].sort((a, b) => a.f.order - b.f.order);
  // Баланс недели: регулярное — сделано из плана (чаще раза в неделю — по дням плана), нерегулярное — сделано
  const planned = Math.round(regular.reduce((n, t) => n + (freqOf(t.recur)!.perWeek >= 1 ? freqOf(t.recur)!.perWeek : 0), 0));
  // К сегодняшнему дню: дни плана с понедельника по сегодня, не раньше дня, когда дело завели (во вторник «1 из 31» —
  // неправда, честно — «1 из 9 к сегодня»).
  const monday = RH.data?.monday || S.today;
  const todayIso = Math.round((Date.parse(S.today) - Date.parse(monday)) / 864e5) + 1;
  const toDate = regular.reduce((n, t) => n + planDays(t.recur).filter((d) => d <= todayIso && addDays(monday, d - 1) >= (t.created_at || '').slice(0, 10)).length, 0);
  const loose = list.flatMap((x) => x.practices.map((p) => ({ ...p, f: x.f })));
  const [showP, setShowP] = useState(false);
  const regDone = regular.reduce((n, t) => n + weekDone(t.id), 0);
  const irr = RH.data?.irregular;
  const total = regDone + (irr?.week ?? 0);
  const repr: Record<string, Recur> = { d1: DAILY, wd: { every: 'workday', n: 1 }, w1: { every: 'week', n: 1 }, rare: { every: 'month', n: 1 } };
  const groupRecur = (f: Freq): Recur | null => repr[f.key] || (f.key.startsWith('w') ? { every: 'week', n: 1, days: PRESET_DAYS[+f.key.slice(1)] } : null);
  return (
    <Page title="Ритм" icon={<Icon name="repeat" size={26} style={{ color: 'var(--accent)' }} />} crumbs="Ритм"
      sub={<span>Регулярное держит жизнь, нерегулярное двигает. Здесь — первое и баланс между ними.</span>}>
      <div className="rh-bal">
        <div className="rh-bal-row">
          <b>Регулярное</b>
          <span>{planned ? `${regDone} из ${Math.max(toDate, regDone)} к сегодня · за неделю план ${planned}` : 'пока нет — заведи ниже или сделай практику регулярной'}</span>
          {planned ? <i className="rh-bar"><i style={{ width: Math.min(100, Math.round((regDone / Math.max(toDate, regDone, 1)) * 100)) + '%' }} /></i> : null}
        </div>
        <div className="rh-bal-row">
          <b>Нерегулярное</b>
          <span>{irr ? `${plural(irr.week, 'дело', 'дела', 'дел')} сделано · на прошлой неделе ${irr.last}` : '…'}</span>
        </div>
        {total ? (
          <div className="rh-mix" title="Из сделанного на этой неделе">
            <i className="reg" style={{ flex: regDone || 0.001 }}>{regDone ? `регулярное ${Math.round((regDone / total) * 100)}%` : ''}</i>
            <i className="irr" style={{ flex: irr?.week || 0.001 }}>{irr?.week ? `нерегулярное ${Math.round(((irr.week) / total) * 100)}%` : ''}</i>
          </div>
        ) : null}
      </div>
      {list.filter((x) => x.tasks.length).map(({ f, tasks }) => {
        const r = groupRecur(f);
        return (
          <div key={f.key} className="sect rh-group">
            <div className="sect-h">
              {f.label}<span className="n">{tasks.length || ''}</span>
              {r ? <span className="right"><button className="act" onClick={() => addRegular(r)}><Icon name="plus" size={14} />добавить</button></span> : null}
            </div>
            {tasks.map((t) => (
              <div key={t.id} className="rh-row">
                {t.due_date && t.due_date <= S.today && !t.due_time
                  ? <button className="rt-cb" aria-label="Сделано" onClick={() => tick(t)}><Icon name="checkSm" size={12} sw={2} /></button>
                  : <span className={cls('rt-cb', doneOn(t.id, S.today) && 'on')}>{doneOn(t.id, S.today) ? <Icon name="checkSm" size={12} sw={2} /> : null}</span>}
                <span className="rh-main" role="button" tabIndex={0} onClick={() => openTask(t.id)}>
                  <span className="rh-t">{t.title}</span>
                  <span className="rh-m">
                    {t.due_rule || ruleWords(t.recur!)}
                    {t.due_time ? ` · ${t.due_time.slice(0, 5)}` : ''}
                    {t.estimate_min ? ` · ${est(t.estimate_min)}` : ''}
                    {t.why_id && t.why_goal && t.why_title ? ` · ${t.why_title}` : ''}
                  </span>
                </span>
                <WeekDots t={t} />
              </div>
            ))}
          </div>
        );
      })}
      {loose.length ? (
        <div className="sect rh-group rh-loose">
          <div className="sect-h">
            <button className="tw" onClick={() => setShowP(!showP)}><Icon name={showP ? 'chevD' : 'chevR'} size={16} /></button>
            Практики дерева без своего дела<span className="n">{loose.length}</span>
          </div>
          {showP ? loose.map(({ g, r: pr, f }) => (
            <div key={g.id} className="rh-row practice">
              <span className="rt-cb ghost" />
              <span className="rh-main" role="button" tabIndex={0} onClick={() => openTask(g.id)}>
                <span className="rh-t">{g.title}</span>
                <span className="rh-m">{f.label.toLowerCase()} · ритм словами: {g.rhythm}</span>
              </span>
              {pr ? <button className="btn sec rh-make" onClick={() => makeRegular(g, pr)} title="Завести регулярное дело под этой практикой">Делать: {ruleWords(pr)}</button>
                : <span className="rh-count">по календарю</span>}
            </div>
          )) : <div className="rh-hint">Цели с ритмом из дерева жизни. «Делать» — заведёт под практикой регулярное дело, и оно встанет в «Распорядок».</div>}
        </div>
      ) : null}
      {!list.length ? (
        <div className="empty"><Icon name="repeat" size={48} sw={1} /><div className="big">Регулярного пока нет</div>
          <div>Заведи первое — «завтрак», «зарядка», «фортепиано»: <button className="btn sec" onClick={() => addRegular(DAILY)}>Каждый день</button></div></div>
      ) : null}
    </Page>
  );
}
