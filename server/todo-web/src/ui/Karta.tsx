// Карта клиентов (#/clients, 11.12.2026): плитки живых клиентов и упрощённая карточка клиента (#/clients/<id>) — CRM
// для двоих партнёров без «мега-сложного» вида. Плитка: сделки, общая ситуация (Sonnet 5.5 ночью, karta.py), наши дела
// и «ждём» (числом и три первых), счета одной строкой, две последние рабочие встречи с итогом. Карточка: всё то же
// целиком, сделанное за месяц, хронология, люди и «Выставили счёт» — счёт ложится в crm.payments сделки, «Оплачен» —
// дата оплаты. Вид простой, как «Моё» (класс .simple у .app): без боковой панели; назад — «Все дела».
import { useEffect, useRef, useState } from 'react';
import { ApiError, api } from '../api.ts';
import { shortDate } from '../dates.ts';
import {
  ago, isLate, KIND, liveDeals, moneyLine, mskDay, parseRub, PULSE, rub, STAGE, taskHint,
  type ClientCard, type Karta, type KMeeting, type KTask, type Payment, type Situation, type Tile,
} from '../karta.ts';
import { cls, crmUrl } from '../lib.ts';
import { ops, S, toast, useStore } from '../store.ts';
import { Icon } from './icons.tsx';
import { openTask } from './state.ts';

type Load<T> = { data?: T; error?: string };

function useView<T>(path: string): [Load<T>, () => void] {
  const [st, setSt] = useState<Load<T>>({});
  const [n, setN] = useState(0);
  useEffect(() => {
    let live = true;
    api<T>(path).then(
      (data) => { if (live) setSt({ data }); },
      (e) => {
        if (!live) return;
        const msg = e instanceof ApiError && e.status === 403 ? 'Карта клиентов открыта только владельцу и партнёрам ЗФ.' : String(e?.message || e);
        setSt({ error: msg });
      },
    );
    return () => { live = false; };
  }, [path, n]);
  return [st, () => setN((x) => x + 1)];
}

function Top({ title, sub, back }: { title: string; sub?: string; back?: boolean }) {
  return (
    <div className="kt-top">
      {back ? <a className="kt-back" href="#/clients"><Icon name="chevL" size={18} />Клиенты</a> : null}
      <h1>{title}</h1>
      {sub ? <span className="kt-sub">{sub}</span> : null}
      <a className="my-all" href="#/now">Все дела<Icon name="chevR" size={16} /></a>
    </div>
  );
}

function PulseChip({ s }: { s: Situation | null }) {
  if (!s?.pulse) return null;
  return <span className={'kt-pulse ' + s.pulse}>{PULSE[s.pulse]}</span>;
}

function SituationText({ s, today, clamp }: { s: Situation | null; today: string; clamp?: boolean }) {
  if (!s) return <div className="kt-sit none">Общая ситуация появится ночью: её пишет Claude по встречам, делам и переписке.</div>;
  return (
    <div className={cls('kt-sit', clamp && 'clamp')}>
      {s.text}
      <span className="kt-when"> · {ago(s.at, today)}</span>
    </div>
  );
}

function MeetingLine({ m, today, full }: { m: KMeeting; today: string; full?: boolean }) {
  const head = [shortDate(mskDay(m.at), today), m.title, m.duration_min ? m.duration_min + ' мин' : null].filter(Boolean).join(' · ');
  return (
    <div className="kt-meet">
      <div className="kt-mh"><Icon name="video" size={14} />{head}</div>
      {m.summary ? <div className={cls('kt-ms', !full && 'clamp')}>{m.summary}</div> : null}
      {full && m.agreements.length ? (
        <ul className="kt-agr">{m.agreements.map((a, i) => <li key={i}>{a}</li>)}</ul>
      ) : null}
    </div>
  );
}

// ── Плитки ───────────────────────────────────────────────────────────────

function TileView({ t, today }: { t: Tile; today: string }) {
  const deals = liveDeals(t.deals);
  const money = moneyLine(t.money, today);
  return (
    <a className={cls('kt-tile', t.situation?.pulse && 'p-' + t.situation.pulse)} href={'#/clients/' + t.id}>
      <div className="kt-th">
        <span className="kt-name">{t.name}</span>
        <PulseChip s={t.situation} />
      </div>
      {deals.length ? (
        <div className="kt-deals">{deals.map((d) => <span key={d.id} className="kt-deal">{d.name}<i>{STAGE[d.stage] || d.stage}</i></span>)}</div>
      ) : null}
      <SituationText s={t.situation} today={today} clamp />
      {t.ours.n || t.waiting.n ? (
        <div className="kt-cols">
          <TaskCol title="Наши" n={t.ours.n} hot={t.ours.overdue} tasks={t.ours.top} today={today} />
          <TaskCol title="Ждём" n={t.waiting.n} tasks={t.waiting.top} today={today} waiting />
        </div>
      ) : null}
      {money ? <div className="kt-money"><Icon name="ruble" size={14} />{money}</div> : null}
      {t.meetings.map((m) => <MeetingLine key={m.id} m={m} today={today} />)}
      {t.fresh ? <div className="kt-fresh">последнее — {ago(t.fresh, today)}</div> : null}
    </a>
  );
}

function TaskCol({ title, n, hot, tasks, today, waiting }: { title: string; n: number; hot?: number; tasks: KTask[]; today: string; waiting?: boolean }) {
  if (!n) return <div className="kt-col"><div className="kt-ct">{title} <span>0</span></div></div>;
  return (
    <div className="kt-col">
      <div className="kt-ct">{title} <span>{n}</span>{hot ? <b className="kt-late">{hot} просрочено</b> : null}</div>
      {tasks.map((x) => (
        <div key={x.id} className="kt-task">
          <span className="kt-tt">{x.title}</span>
          <span className={cls('kt-th2', !waiting && x.due_date && x.due_date < today && 'late')}>{taskHint(x, today, !!waiting)}</span>
        </div>
      ))}
      {n > tasks.length ? <div className="kt-moreN">ещё {n - tasks.length}</div> : null}
    </div>
  );
}

/** Лоскуты: плитки разной высоты — колонками без дыр (сетка оставляла пустоты под короткими). Плитка i — в колонку
 *  i % n, поэтому свежие остаются в верхнем ряду; n — сколько колонок по 340 px влезает в ширину. */
function Patchwork({ tiles, today }: { tiles: Tile[]; today: string }) {
  const ref = useRef<HTMLDivElement>(null);
  const [n, setN] = useState(1);
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const fit = () => setN(Math.max(1, Math.floor((el.clientWidth + 14) / (340 + 14))));
    fit();
    const ro = new ResizeObserver(fit);
    ro.observe(el);
    return () => ro.disconnect();
  }, []);
  const cols: Tile[][] = Array.from({ length: n }, () => []);
  tiles.forEach((t, i) => cols[i % n].push(t));
  return (
    <div className="kt-grid" ref={ref}>
      {cols.map((c, i) => <div key={i} className="kt-colm">{c.map((t) => <TileView key={t.id} t={t} today={today} />)}</div>)}
    </div>
  );
}

export function KartaView() {
  const [st] = useView<Karta>('/api/view/karta');
  const d = st.data;
  return (
    <div className="kt">
      <Top title="Клиенты" sub={d ? `${d.clients.length} в работе` : undefined} />
      {st.error ? <div className="kt-err">{st.error}</div> : !d ? <div className="my-hint">Загружаю карту…</div> : (
        <>
          <Patchwork tiles={d.clients} today={d.today} />
          {!d.clients.length ? <div className="my-hint">Живых клиентов нет: ни сделок, ни дел, ни встреч за полтора месяца.</div> : null}
          <div className="my-hint">На карте — клиенты с живой сделкой или с делами, перепиской и встречами за полтора месяца. Свежие сверху.</div>
        </>
      )}
    </div>
  );
}

// ── Карточка клиента ─────────────────────────────────────────────────────

function open(t: { id: string; num: number }) {
  if (S.tasks.has(t.id)) openTask(t.id);
  else location.hash = '#/task/' + t.num;
}

function TaskList({ title, tasks, today, waiting }: { title: string; tasks: KTask[]; today: string; waiting?: boolean }) {
  return (
    <section className="kt-sec">
      <h2>{title} <span>{tasks.length}</span></h2>
      {!tasks.length ? <div className="my-empty">{waiting ? 'Ни от кого ничего не ждём.' : 'Открытых дел нет.'}</div> : null}
      {tasks.map((x) => (
        <button key={x.id} className="kt-row" onClick={() => open(x)}>
          <span className={cls('kt-dot', x.owed && 'owed')} />
          <span className="kt-rt">{x.title}</span>
          <span className={cls('kt-th2', !waiting && x.due_date && x.due_date < today && 'late')}>{taskHint(x, today, !!waiting)}</span>
        </button>
      ))}
    </section>
  );
}

function Payments({ c, reload }: { c: ClientCard; reload: () => void }) {
  const [form, setForm] = useState(false);
  const today = c.today;
  const paid = (p: Payment) => {
    ops([{ op: 'payment.set', id: p.id, set: { paid_on: today } }], { online: true }).then(() => {
      toast('Оплата отмечена', () => { ops([{ op: 'payment.set', id: p.id, set: { paid_on: null } }], { online: true }).then(reload, () => {}); });
      reload();
    }, () => {});
  };
  const line = moneyLine(c.money_sum, today);
  return (
    <section className="kt-sec">
      <h2>Счета{line ? <span className="kt-ml">{line}</span> : null}</h2>
      {!c.payments.length && !form ? <div className="my-empty">Счетов в CRM нет.</div> : null}
      {c.payments.map((p) => (
        <div key={p.id} className={cls('kt-pay', isLate(p, today) && 'late', p.paid_on && 'paid')}>
          <span className="kt-pa">{rub(p.amount_kop)}</span>
          <span className="kt-pt">{p.title || p.deal_name}{p.title && liveDeals(c.deals).length > 1 ? <i> · {p.deal_name}</i> : null}</span>
          <span className="kt-ps">
            {p.paid_on ? 'оплачен ' + shortDate(p.paid_on, today)
              : p.invoiced_on ? 'счёт ' + shortDate(p.invoiced_on, today) + (p.due_on ? ', оплатить до ' + shortDate(p.due_on, today) : '')
                : p.due_on ? 'ждём к ' + shortDate(p.due_on, today) : 'без счёта'}
          </span>
          {!p.paid_on ? <button className="kt-btn" onClick={() => paid(p)}><Icon name="check" size={14} />Оплачен</button> : null}
        </div>
      ))}
      {form ? <InvoiceForm c={c} done={() => { setForm(false); reload(); }} /> : (
        <button className="my-add kt-addpay" onClick={() => setForm(true)}><Icon name="plus" size={16} />Выставили счёт</button>
      )}
    </section>
  );
}

function InvoiceForm({ c, done }: { c: ClientCard; done: () => void }) {
  const deals = liveDeals(c.deals);
  // Сделка по умолчанию — та, по которой уже выставляли счета, иначе та, что в работе (мандат, работа, закрытие).
  const [deal, setDeal] = useState(() => (deals.find((d) => c.payments.some((p) => p.deal_id === d.id))
    || deals.find((d) => ['mandate', 'active', 'closing'].includes(d.stage)) || deals[0])?.id || '');
  const [sum, setSum] = useState('');
  const [what, setWhat] = useState('');
  const [on, setOn] = useState(c.today);
  const [due, setDue] = useState('');
  const [busy, setBusy] = useState(false);
  if (!deals.length) {
    return <div className="my-empty">Счёт кладётся в сделку, а у клиента нет живой сделки — заведи её в CRM.</div>;
  }
  const kop = parseRub(sum);
  const ok = !!deal && kop !== null && !!on && !busy;
  const save = () => {
    if (!ok) return;
    setBusy(true);
    const data: Record<string, unknown> = { deal_id: deal, kind: 'stage', amount_kop: kop, invoiced_on: on, title: what.trim() || null };
    if (due) data.due_on = due;
    ops([{ op: 'payment.create', data }], { online: true }).then(() => { toast('Счёт записан'); done(); }, () => setBusy(false));
  };
  return (
    <div className="kt-form">
      {deals.length > 1 ? (
        <label>Сделка<select value={deal} onChange={(e) => setDeal(e.target.value)}>{deals.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select></label>
      ) : null}
      <label>Сумма, ₽<input inputMode="decimal" value={sum} placeholder="450 000" onChange={(e) => setSum(e.target.value)} autoFocus /></label>
      <label>За что<input value={what} placeholder="аванс, этап 2, ретейнер за декабрь" onChange={(e) => setWhat(e.target.value)} /></label>
      <div className="kt-fr">
        <label>Дата счёта<input type="date" value={on} onChange={(e) => setOn(e.target.value)} /></label>
        <label>Оплатить до<input type="date" value={due} onChange={(e) => setDue(e.target.value)} /></label>
      </div>
      {sum && kop === null ? <div className="kt-ferr">Не понял сумму: пиши цифрами, можно «450 000» или «450к».</div> : null}
      <div className="kt-fb">
        <button className="btn pri" disabled={!ok} onClick={save}>{busy ? 'Записываю…' : 'Записать счёт'}</button>
        <button className="btn sec" onClick={done}>Отмена</button>
      </div>
    </div>
  );
}

export function KartaClient({ id }: { id: string }) {
  useStore();
  const [st, reload] = useView<ClientCard>('/api/view/karta_client?project_id=' + encodeURIComponent(id));
  const c = st.data;
  if (st.error) return <div className="kt"><Top title="Клиент" back /><div className="kt-err">{st.error}</div></div>;
  if (!c) return <div className="kt"><Top title="Клиент" back /><div className="my-hint">Загружаю…</div></div>;
  const today = c.today;
  const deals = c.deals;
  return (
    <div className="kt kt-card">
      <Top title={c.project.name} sub={c.project.org && c.project.org !== c.project.name ? c.project.org : undefined} back />
      <div className="kt-links">
        <PulseChip s={c.situation} />
        <a href={'#/project/' + c.project.id}><Icon name="hash" size={14} />Проект в делах</a>
        <a href={crmUrl('p', c.project.id)} target="_blank" rel="noreferrer"><Icon name="link" size={14} />CRM целиком</a>
        {c.project.folder_url ? <a href={c.project.folder_url} target="_blank" rel="noreferrer"><Icon name="link" size={14} />Папка</a> : null}
      </div>
      <section className="kt-sec">
        <h2>Общая ситуация</h2>
        <SituationText s={c.situation} today={today} />
      </section>
      {deals.length ? (
        <section className="kt-sec">
          <h2>Сделки</h2>
          {deals.map((d) => (
            <div key={d.id} className={cls('kt-dl', d.stage === 'archive' && 'closed')}>
              <div className="kt-dh"><b>{d.name}</b><i>{STAGE[d.stage] || d.stage}</i>{d.lead ? <span>ведёт {d.lead}</span> : null}</div>
              {d.description ? <div className="kt-dd">{d.description}</div> : null}
            </div>
          ))}
        </section>
      ) : null}
      <div className="kt-two">
        <TaskList title="Наши дела" tasks={c.ours} today={today} />
        <TaskList title="Ждём от других" tasks={c.waiting} today={today} waiting />
      </div>
      {c.money ? <Payments c={c} reload={reload} /> : null}
      <section className="kt-sec">
        <h2>Встречи <span>{c.meetings.length}</span></h2>
        {!c.meetings.length ? <div className="my-empty">Рабочих встреч с расшифровкой пока нет.</div> : null}
        {c.meetings.map((m) => <MeetingLine key={m.id} m={m} today={today} full />)}
      </section>
      {c.timeline.length ? (
        <section className="kt-sec">
          <h2>Хронология</h2>
          {c.timeline.map((x) => (
            <div key={x.id} className="kt-tl">
              <b>{shortDate(mskDay(x.at), today)}</b>
              <span><i>{KIND[x.kind] || x.kind}</i> {x.summary}{x.deal_name ? <em> · {x.deal_name}</em> : null}
                {x.next_step ? <span className="kt-next">дальше: {x.next_step}</span> : null}</span>
            </div>
          ))}
        </section>
      ) : null}
      {c.done.length ? (
        <section className="kt-sec">
          <h2>Сделано за месяц <span>{c.done.length}</span></h2>
          {c.done.map((x) => (
            <button key={x.id} className="kt-row done" onClick={() => open(x)}>
              <Icon name="checkSm" size={14} />
              <span className="kt-rt">{x.title}</span>
              <span className="kt-th2">{[x.who, shortDate(mskDay(x.completed_at), today)].filter(Boolean).join(' · ')}</span>
            </button>
          ))}
        </section>
      ) : null}
      {c.people.length ? (
        <section className="kt-sec">
          <h2>Люди</h2>
          {c.people.map((p) => (
            <div key={p.id} className="kt-person">
              <a href={'#/person/' + p.id}><b>{p.name}</b></a>{p.role ? <span className="kt-role">{p.role}</span> : null}
              <span className="kt-cont">
                {(p.phones || []).map((x) => <a key={x} href={'tel:' + x.replace(/[^\d+]/g, '')}>{x}</a>)}
                {p.telegram_username ? <a href={'https://t.me/' + p.telegram_username.replace(/^@/, '')} target="_blank" rel="noreferrer">@{p.telegram_username.replace(/^@/, '')}</a> : null}
                {(p.emails || []).map((x) => <a key={x} href={'mailto:' + x}>{x}</a>)}
              </span>
            </div>
          ))}
        </section>
      ) : null}
    </div>
  );
}
