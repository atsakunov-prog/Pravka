// «Мотор» на «Моё» (03.12.2026). Владелец: «запишем в «Моё» наверху — новизна, вызов и срочность; попробуем, чтобы я
// каждое дело так бустил, и смотрел, какой из них я делаю». Мысль — «нервная система на интересе» (У. Додсон): важность
// мотор не заводит, заводят интерес, новизна, вызов, срочность — и живой человек рядом. Поэтому наверху «Моё» — пять
// слов с подсказкой, а у дела в «Сегодня» — отметка, чем его завёл; счётчик у слова — сколько раз за 30 дней.
// Журнал отметок — личная настройка crm.users.settings.motor ([{id, b, d}], свой ключ, как users.settings.my;
// store.saveMotor). Здесь — чистая логика без React и сети, под тестами (motor.test.ts).

export interface Boost {
  key: string;
  /** Как завести дело этим — одна строка, по касанию слова наверху и в выборе у дела. */
  hint: string;
}

export const MOTOR: Boost[] = [
  { key: 'интерес', hint: 'Найди в деле вопрос, который самому любопытен: что тут можно узнать или понять.' },
  { key: 'новизна', hint: 'Сделай не так, как обычно: другое место, другой порядок, новый способ.' },
  { key: 'вызов', hint: 'Поспорь с собой: успею за час? Разберу целиком, как комод?' },
  { key: 'срочность', hint: 'Таймер на 25 минут — и поехали. Или срок, который наступает сегодня.' },
  { key: 'человек', hint: 'Позови кого-то рядом: созвон с камерой или пообещай результат к вечеру.' },
];

const KEYS = new Set(MOTOR.map((m) => m.key));

/** Отметка: дело (id), чем завёл (b — слово из MOTOR), когда (d — YYYY-MM-DD). */
export interface BoostMark {
  id: string;
  b: string;
  d: string;
}

/** Журнал держим коротким: счётчик смотрит 30 дней, а журнал едет в каждом /api/me. */
export const MOTOR_KEEP = 300;

/** Журнал из настроек: кривые записи и незнакомые слова выброшены. */
export function motorOf(raw: unknown): BoostMark[] {
  if (!Array.isArray(raw)) return [];
  const out: BoostMark[] = [];
  for (const x of raw) {
    const m = x as BoostMark;
    if (!m || typeof m.id !== 'string' || !m.id || !KEYS.has(m.b) || typeof m.d !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(m.d)) continue;
    out.push({ id: m.id, b: m.b, d: m.d });
  }
  return out;
}

/** Чем заведено дело — слова в порядке MOTOR, без повторов. */
export function boostsOf(log: BoostMark[], id: string): string[] {
  const on = new Set(log.filter((m) => m.id === id).map((m) => m.b));
  return MOTOR.map((m) => m.key).filter((k) => on.has(k));
}

/** Отметить или снять: слово уже стоит у дела — снимаем (все его отметки у этого дела), нет — пишем сегодняшнюю. */
export function toggleBoost(log: BoostMark[], id: string, b: string, today: string): BoostMark[] {
  if (!KEYS.has(b)) return log;
  if (log.some((m) => m.id === id && m.b === b)) return log.filter((m) => !(m.id === id && m.b === b));
  return [...log, { id, b, d: today }].slice(-MOTOR_KEEP);
}

/** Сколько раз каждое слово заводило дела за последние days дней (сегодня включительно). */
export function motorCounts(log: BoostMark[], today: string, days = 30): Record<string, number> {
  const from = new Date(Date.parse(today + 'T12:00:00Z') - (days - 1) * 864e5).toISOString().slice(0, 10);
  const out: Record<string, number> = Object.fromEntries(MOTOR.map((m) => [m.key, 0]));
  for (const m of log) if (m.d >= from && m.d <= today) out[m.b]++;
  return out;
}
