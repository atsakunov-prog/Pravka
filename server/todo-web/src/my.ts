// «Моё» (#/my, 02.12.2026) — самый простой вид Дел: сверху «Сегодня» (это «Сейчас» Дел: focus_on = сегодня), ниже —
// плашки друг за другом. Владелец: «раз, два, три плашки… и чтобы я мог туда добавлять; всё должно соотноситься с
// большим списком дел и с CRM». Поэтому плашка — не новая сущность, а метка: дело на плашке — обычное дело Дел с её
// меткой (проект, сделка, человек — как у любого дела), убрал с плашки — снял метку, дело осталось в общем списке.
// Какие плашки и в каком порядке — личная настройка crm.users.settings.my ([{label, title}]; свой ключ, не внутри todo — store.saveMyCards). Здесь — чистая
// логика без React и сети, под тестами (my.test.ts).

export interface MyCard {
  /** Метка дел этой плашки — без пробелов, как все метки Дел («для-себя»). */
  label: string;
  /** Как плашка называется на странице («Для себя»); переименование меняет только его, метки дел не трогает. */
  title: string;
}

/** Метка из названия плашки: строчными, пробелы — дефисом, без краевых знаков. «Продвижение сделок» → «продвижение-сделок». */
export function cardLabel(title: string): string {
  return title.trim().toLowerCase().replace(/\s+/g, '-').replace(/^[-#@]+|[-]+$/g, '');
}

/** Плашки из настроек: пустые и повторы выброшены (повтор метки — две плашки с одними делами). */
export function cardsOf(raw: unknown): MyCard[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const out: MyCard[] = [];
  for (const x of raw) {
    const label = cardLabel(String((x as MyCard)?.label ?? ''));
    if (!label || seen.has(label)) continue;
    seen.add(label);
    out.push({ label, title: String((x as MyCard).title || '').trim() || label });
  }
  return out;
}

/** Новая плашка в конец; та же метка уже есть — список не меняется. */
export function addCard(cards: MyCard[], title: string): MyCard[] {
  const label = cardLabel(title);
  if (!label || cards.some((c) => c.label === label)) return cards;
  return [...cards, { label, title: title.trim() }];
}

export function renameCard(cards: MyCard[], label: string, title: string): MyCard[] {
  const t = title.trim();
  return t ? cards.map((c) => (c.label === label ? { ...c, title: t } : c)) : cards;
}

export function dropCard(cards: MyCard[], label: string): MyCard[] {
  return cards.filter((c) => c.label !== label);
}

/** Сдвинуть плашку на шаг вверх (−1) или вниз (+1). */
export function shiftCard(cards: MyCard[], label: string, by: -1 | 1): MyCard[] {
  const i = cards.findIndex((c) => c.label === label);
  const j = i + by;
  if (i < 0 || j < 0 || j >= cards.length) return cards;
  const next = [...cards];
  [next[i], next[j]] = [next[j], next[i]];
  return next;
}

const same = (a: string, b: string) => a.toLowerCase() === b.toLowerCase();

/** Лежит ли дело на плашке: метки Дел сравниваются без учёта регистра (как в виде метки, views.labelTasks). */
export function onCard(labels: string[] | null | undefined, label: string): boolean {
  return (labels || []).some((l) => same(l, label));
}

/** Метки дела после переноса на плашку `to` (null — убрать со всех плашек): дело живёт на одной плашке, поэтому метки
 *  остальных плашек снимаются; чужие метки («машина») остаются как были. */
export function moveLabels(labels: string[] | null | undefined, cards: MyCard[], to: string | null): string[] {
  const rest = (labels || []).filter((l) => !cards.some((c) => same(c.label, l)));
  return to ? [...rest, to] : rest;
}
