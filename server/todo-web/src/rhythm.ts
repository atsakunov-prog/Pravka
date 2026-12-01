// Ритм — регулярное и нерегулярное (01.12.2026). Владелец: «есть серия дел, которые я делаю каждый день — завтрак,
// зарядка… переходят изо дня в день, и туда регулярно надо добавлять дела — фортепиано, с ребёнком две пьесы до
// середины месяца. Давай корзину куда-то денем» и «есть регулярные — каждый день, два раза в неделю, как борьба, раз в неделю —
// и нерегулярные. В нерегулярных бывает рост, а без регулярных нельзя жить. Должен быть баланс».
// Регулярное — дело с повтором (recur): свои дни, выполнение переносит срок, книга выполнений помнит каждый раз (вид
// rhythm сервера, rhythm.py). Практика дерева (цель с ритмом словами: «БЖЖ два раза в неделю») — смысл; регулярное дело
// под ней — то, что отмечается. Здесь без React: частота повтора, ритм словами в повтор, слова повтора, счёт недели.

import { api } from './api.ts';
import { addDays, weekday } from './dates.ts';
import { recurWords } from './quick.ts';
import { emit, S } from './store.ts';
import type { Recur, Task } from './types.ts';

export interface Freq {
  key: string; // группа на странице «Ритм»
  label: string; // «2 раза в неделю»
  perWeek: number; // раз в неделю по плану (для баланса; реже недели — доля)
  order: number; // порядок групп: чаще — выше
  days?: number[]; // дни недели ISO, если заданы
}

const WD = ['пн', 'вт', 'ср', 'чт', 'пт', 'сб', 'вс'];
const times = (k: number) => (k === 1 ? 'раз' : k >= 2 && k <= 4 ? 'раза' : 'раз');

/** Частота повтора — группа «Ритма». */
export function freqOf(r: Recur | null | undefined): Freq | null {
  if (!r) return null;
  const n = r.n ?? 1;
  if (r.every === 'day') return n === 1 ? { key: 'd1', label: 'Каждый день', perWeek: 7, order: 0 } : { key: 'dn', label: 'Через день и реже', perWeek: 7 / n, order: 4 };
  if (r.every === 'workday') return { key: 'wd', label: 'По будням', perWeek: 5, order: 1 };
  if (r.every === 'week') {
    const k = r.days?.length || 1;
    if (n > 1) return { key: 'rare', label: 'Реже раза в неделю', perWeek: k / n, order: 7, days: r.days };
    if (k === 1) return { key: 'w1', label: 'Раз в неделю', perWeek: 1, order: 6, days: r.days };
    return { key: 'w' + k, label: `${k} ${times(k)} в неделю`, perWeek: k, order: 1 + (8 - k) / 10, days: r.days };
  }
  if (r.every === 'month') return { key: 'rare', label: 'Реже раза в неделю', perWeek: 7 / 30 / n, order: 7 };
  return { key: 'rare', label: 'Реже раза в неделю', perWeek: 7 / 365 / n, order: 7 };
}

/** Дни недели по умолчанию для «N раз в неделю» — разнесены по неделе. */
export const PRESET_DAYS: Record<number, number[]> = { 1: [1], 2: [2, 4], 3: [1, 3, 5], 4: [1, 2, 4, 5], 5: [1, 2, 3, 4, 5], 6: [1, 2, 3, 4, 5, 6] };
const WD_WORD: [RegExp, number][] = [[/понедельн/i, 1], [/вторн/i, 2], [/сред[ау]/i, 3], [/четверг/i, 4], [/пятниц/i, 5], [/суббот/i, 6], [/воскрес/i, 7]];

/** Ритм практики словами («ежедневно», «2 раза в неделю», «еженедельно, пятница», «раз в квартал») — повтор; не
 *  понять («по календарю», «по еврейскому календарю») — null: такую практику повтором не сделать. */
export function recurFromWords(text: string | null | undefined): Recur | null {
  const s = String(text || '').toLowerCase();
  if (!s) return null;
  if (/учебн|будн|рабоч/.test(s)) return { every: 'workday', n: 1 };
  if (/ежеднев|каждый день|в день/.test(s)) return { every: 'day', n: 1 };
  const k = /(\d+|два|три|четыре|пять)\s*раз[а]?\s*в\s*недел/.exec(s);
  if (k) {
    const num = ({ два: 2, три: 3, четыре: 4, пять: 5 } as Record<string, number>)[k[1]] ?? +k[1];
    return num >= 7 ? { every: 'day', n: 1 } : { every: 'week', n: 1, days: PRESET_DAYS[Math.max(1, num)] };
  }
  const named = WD_WORD.filter(([re]) => re.test(s)).map(([, d]) => d);
  if (/еженедел|раз в недел|каждую недел/.test(s)) return named.length ? { every: 'week', n: 1, days: named } : { every: 'week', n: 1 };
  if (/(2|два)\s*раза?\s*в\s*месяц/.test(s)) return { every: 'week', n: 2 };
  if (/квартал/.test(s)) return { every: 'month', n: 3 };
  if (/раз в месяц|ежемесяч|каждый месяц/.test(s)) return { every: 'month', n: 1 };
  if (/раз в год|ежегод|каждый год/.test(s)) return { every: 'year', n: 1 };
  return null;
}

/** Первый день повтора не раньше day: у «по вт и чт» — ближайший вторник или четверг, у будней — ближайший будний. */
export function firstDue(r: Recur, day: string): string {
  const okDay = (d: string) => {
    const iso = weekday(d) + 1;
    if (r.every === 'workday') return iso <= 5;
    if (r.every === 'week' && r.days?.length) return r.days.includes(iso);
    return true;
  };
  for (let i = 0; i < 7; i++) {
    const d = addDays(day, i);
    if (okDay(d)) return d;
  }
  return day;
}

/** Слова повтора для due_rule: как у быстрого ввода, «до 15 дек» — если есть конец. */
export function ruleWords(r: Recur): string {
  const base = recurWords(r);
  if (!r.until) return base;
  const [, m, d] = r.until.split('-');
  return `${base} до ${+d}.${m}`;
}

/** Дни плана повтора на этой неделе (ISO 1…7): каждый день — все, будни — пн…пт, «по вт и чт» — они; реже — пусто. */
export function planDays(r: Recur | null | undefined): number[] {
  if (!r || (r.n ?? 1) !== 1) return [];
  if (r.every === 'day') return [1, 2, 3, 4, 5, 6, 7];
  if (r.every === 'workday') return [1, 2, 3, 4, 5];
  if (r.every === 'week') return r.days?.length ? [...r.days] : [];
  return [];
}

export const isRegular = (t: Task) => !!t.recur && (t.kind ?? 'task') === 'task' && t.status === 'open';
export { WD as WD_SHORT_RHYTHM };

// ── Счёт недели с сервера (вид rhythm): дни выполнений регулярного и сколько сделано нерегулярного ──

export interface RhythmData {
  today: string;
  monday: string;
  tasks: Record<string, { week: string[]; weeks: number[] }>;
  irregular: { week: number; last: number };
}

export const RH = { data: null as RhythmData | null };
let busy = false;

export async function loadRhythm(): Promise<void> {
  if (busy || !S.features.includes('rhythm')) return;
  busy = true;
  try {
    RH.data = await api<RhythmData>('/api/view/rhythm');
    emit();
  } catch {
    /* старый сервер или нет сети — без счёта */
  } finally {
    busy = false;
  }
}

/** Сделано ли регулярное дело в этот день (по книге выполнений). */
export const doneOn = (id: string, day: string) => !!RH.data?.tasks[id]?.week.includes(day);
/** Сколько раз за эту неделю. */
export const weekDone = (id: string) => RH.data?.tasks[id]?.week.length ?? 0;

/** Сколько регулярного без часа на сегодня ещё не сделано — число у «Ритма» в панели. */
export const regularDueCount = () =>
  [...S.tasks.values()].filter((t) => isRegular(t) && t.owner_id === S.me?.user && !t.due_time && !!t.due_date && t.due_date <= S.today).length;
