// Карта клиентов (#/clients, 11.12.2026): плитка на каждого живого клиента — общая ситуация (Sonnet 5.5 ночью, karta.py
// сервера), наши дела и «ждём», счета, последние рабочие встречи; касание — упрощённая карточка клиента. Видят владелец
// и партнёр по бизнесу (crm.is_partner, dela_0041). Здесь — типы ответа и чистые помощники: слова, деньги, даты.
import { diffDays, plural, shortDate } from './dates.ts';

export type Pulse = 'moving' | 'waiting' | 'stuck';

export interface Situation {
  text: string;
  pulse: Pulse | null;
  at: string;
}
export interface KTask {
  id: string;
  num: number;
  title: string;
  due_date: string | null;
  who: string | null;
  person: string | null;
  owed: boolean;
  since: string | null;
}
export interface KMeeting {
  id: string;
  at: string;
  title: string | null;
  duration_min: number | null;
  kind: string | null;
  summary: string;
  agreements: string[];
}
export interface MoneySum {
  invoiced_kop: number;
  invoiced_n: number;
  late_n: number;
  planned_kop: number;
  planned_n: number;
  paid_last: { on: string; kop: number } | null;
}
export interface KDeal {
  id: string;
  name: string;
  stage: string;
  lead: string | null;
  outcome?: string | null;
  description?: string | null;
  deal_type?: string | null;
  fee_kop?: number | null;
  fee_kind?: string | null;
}
export interface Tile {
  id: string;
  name: string;
  deals: KDeal[];
  situation: Situation | null;
  ours: { n: number; overdue: number; top: KTask[] };
  waiting: { n: number; top: KTask[] };
  money: MoneySum | null;
  meetings: KMeeting[];
  fresh: string | null;
}
export interface Karta {
  clients: Tile[];
  money: boolean;
  today: string;
}
export interface Payment {
  id: string;
  deal_id: string;
  deal_name: string;
  kind: string;
  title: string | null;
  amount_kop: number;
  due_on: string | null;
  invoiced_on: string | null;
  paid_on: string | null;
  sent_to: string | null;
  note: string | null;
}
export interface Person {
  id: string;
  name: string;
  role: string | null;
  phones: string[] | null;
  telegram_username: string | null;
  emails: string[] | null;
}
export interface Touch {
  id: string;
  at: string;
  kind: string;
  summary: string | null;
  next_step: string | null;
  deal_name: string | null;
}
export interface ClientCard {
  project: { id: string; name: string; note: string | null; folder_url: string | null; status: string | null; org: string | null };
  situation: Situation | null;
  deals: KDeal[];
  ours: KTask[];
  waiting: KTask[];
  done: { id: string; num: number; title: string; completed_at: string; who: string | null }[];
  money: boolean;
  payments: Payment[];
  money_sum: MoneySum | null;
  meetings: KMeeting[];
  timeline: Touch[];
  people: Person[];
  today: string;
}

export const PULSE: Record<Pulse, string> = { moving: 'движется', waiting: 'ждём', stuck: 'застряло' };
export const STAGE: Record<string, string> = {
  lead: 'лид', proposal: 'КП', mandate: 'мандат', active: 'в работе', closing: 'закрытие', archive: 'закрыта',
};
export const KIND: Record<string, string> = {
  call: 'звонок', meeting: 'встреча', zoom: 'zoom', telegram: 'переписка', email: 'почта', whatsapp: 'whatsapp', note: 'заметка', other: 'другое',
};

/** День по Москве из отметки времени сервера (ISO с поясом) или уже дата «ГГГГ-ММ-ДД». */
export function mskDay(s: string): string {
  if (/^\d{4}-\d\d-\d\d$/.test(s)) return s;
  const d = new Date(s);
  if (isNaN(+d)) return s.slice(0, 10);
  return d.toLocaleDateString('sv-SE', { timeZone: 'Europe/Moscow' });
}

/** «сегодня», «вчера», «3 дня назад» (до недели), дальше — «19 окт». */
export function ago(s: string | null | undefined, today: string): string {
  if (!s) return '';
  const d = mskDay(s);
  const n = diffDays(today, d);
  if (n <= 0) return 'сегодня';
  if (n === 1) return 'вчера';
  if (n < 7) return plural(n, 'день', 'дня', 'дней') + ' назад';
  return shortDate(d, today);
}

/** Сумма в рублях из копеек: «450 000 ₽» (неразрывный пробел между тысячами), копейки — только если есть. */
export function rub(kop: number | null | undefined): string {
  const v = (kop || 0) / 100;
  const whole = Math.trunc(Math.abs(v));
  const frac = Math.round((Math.abs(v) - whole) * 100);
  const s = String(whole).replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
  return (v < 0 ? '−' : '') + s + (frac ? ',' + String(frac).padStart(2, '0') : '') + ' ₽';
}

/** Сумма, как её пишут руками: «450000», «450 000», «450к», «1,5 млн», «12 500,50». Не разобрал — null. В копейках. */
export function parseRub(s: string): number | null {
  let t = s.toLowerCase().replace(/[\s ]/g, '').replace(/₽|руб\.?|р\.?$/g, '');
  let mul = 1;
  const m = t.match(/(млн|м|тыс|т|к)$/);
  if (m) {
    mul = m[1] === 'млн' || m[1] === 'м' ? 1e6 : 1e3;
    t = t.slice(0, -m[1].length);
  }
  t = t.replace(',', '.');
  if (!/^\d+(\.\d{1,2})?$/.test(t) && !(mul > 1 && /^\d+(\.\d+)?$/.test(t))) return null;
  const v = Math.round(parseFloat(t) * mul * 100);
  return v > 0 ? v : null;
}

/** Счета на плитке одной строкой: что выставлено и висит, что ждём без счёта, последняя оплата. Пусто — null. */
export function moneyLine(m: MoneySum | null, today: string): string | null {
  if (!m) return null;
  const parts: string[] = [];
  if (m.invoiced_n) {
    parts.push(`выставлено ${rub(m.invoiced_kop)}` + (m.late_n ? ` (${plural(m.late_n, 'просрочен', 'просрочено', 'просрочено')})` : ''));
  }
  if (m.planned_n) parts.push(`ждём счёта ${rub(m.planned_kop)}`);
  if (m.paid_last) parts.push(`оплата ${shortDate(m.paid_last.on, today)} — ${rub(m.paid_last.kop)}`);
  return parts.length ? parts.join(' · ') : null;
}

/** Счёт просрочен: выставлен, не оплачен, и срок оплаты (без него — 14 дней со счёта) прошёл. Как money_sum сервера. */
export function isLate(p: Pick<Payment, 'invoiced_on' | 'paid_on' | 'due_on'>, today: string): boolean {
  if (!p.invoiced_on || p.paid_on) return false;
  const due = p.due_on || shiftDay(p.invoiced_on, 14);
  return due < today;
}
const shiftDay = (s: string, n: number) => new Date(Date.parse(s + 'T00:00:00Z') + n * 864e5).toISOString().slice(0, 10);

/** Дело на плитке: кто и когда — «Ольга · до 15 дек» у нашего, «Иван · с 3 дек» у «ждём». */
export function taskHint(t: KTask, today: string, waiting: boolean): string {
  const who = waiting ? t.person || t.who : t.who;
  const when = waiting
    ? t.since ? 'с ' + shortDate(mskDay(t.since), today) : ''
    : t.due_date ? (t.due_date < today ? 'просрочено ' : 'до ') + shortDate(t.due_date, today) : '';
  return [who, when].filter(Boolean).join(' · ');
}

/** Сделки на плитке словами: живые — «Название · стадия», закрытые не показываем. */
export const liveDeals = (ds: KDeal[]) => ds.filter((d) => d.stage !== 'archive');
