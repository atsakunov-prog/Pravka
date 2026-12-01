// Ритм (rhythm.ts): частота повтора, ритм практики словами в повтор, первый день, слова повтора, дни плана недели.
// node --experimental-strip-types --test.
import assert from 'node:assert/strict';
import { test } from 'node:test';

(globalThis as any).document = { documentElement: { dataset: { theme: 'dark' } } };

const { firstDue, freqOf, planDays, recurFromWords, ruleWords } = await import('./rhythm.ts');

test('частота: каждый день, будни, 2 и 3 раза в неделю, раз в неделю, реже', () => {
  assert.equal(freqOf({ every: 'day', n: 1 })!.label, 'Каждый день');
  assert.equal(freqOf({ every: 'workday', n: 1 })!.perWeek, 5);
  const two = freqOf({ every: 'week', n: 1, days: [2, 4] })!;
  assert.deepEqual([two.label, two.perWeek, two.key], ['2 раза в неделю', 2, 'w2']);
  assert.equal(freqOf({ every: 'week', n: 1, days: [1, 3, 5] })!.label, '3 раза в неделю');
  assert.equal(freqOf({ every: 'week', n: 1, days: [5, 6, 7, 1, 2] })!.label, '5 раз в неделю');
  assert.equal(freqOf({ every: 'week', n: 1 })!.label, 'Раз в неделю');
  assert.equal(freqOf({ every: 'week', n: 1, days: [5] })!.label, 'Раз в неделю');
  assert.equal(freqOf({ every: 'month', n: 3 })!.key, 'rare');
  assert.equal(freqOf(null), null);
  // Чаще — выше: каждый день, будни, 3 раза, 2 раза, раз в неделю, реже
  const order = [{ every: 'day', n: 1 }, { every: 'workday', n: 1 }, { every: 'week', n: 1, days: [1, 3, 5] },
    { every: 'week', n: 1, days: [2, 4] }, { every: 'week', n: 1 }, { every: 'year', n: 1 }].map((r) => freqOf(r as any)!.order);
  assert.deepEqual([...order].sort((a, b) => a - b), order);
});

test('ритм практики словами — в повтор; «по календарю» — нет', () => {
  assert.deepEqual(recurFromWords('ежедневно'), { every: 'day', n: 1 });
  assert.deepEqual(recurFromWords('ежедневно, учебные дни'), { every: 'workday', n: 1 });
  assert.deepEqual(recurFromWords('2 раза в неделю'), { every: 'week', n: 1, days: [2, 4] });
  assert.deepEqual(recurFromWords('три раза в неделю'), { every: 'week', n: 1, days: [1, 3, 5] });
  assert.deepEqual(recurFromWords('еженедельно'), { every: 'week', n: 1 });
  assert.deepEqual(recurFromWords('еженедельно, пятница'), { every: 'week', n: 1, days: [5] });
  assert.deepEqual(recurFromWords('2 раза в месяц'), { every: 'week', n: 2 });
  assert.deepEqual(recurFromWords('раз в квартал'), { every: 'month', n: 3 });
  assert.deepEqual(recurFromWords('раз в год'), { every: 'year', n: 1 });
  assert.equal(recurFromWords('по календарю'), null);
  assert.equal(recurFromWords('по еврейскому календарю'), null);
  assert.equal(recurFromWords(''), null);
});

test('первый день, слова и дни плана', () => {
  // 01.12.2026 — вторник
  assert.equal(firstDue({ every: 'week', n: 1, days: [2, 4] }, '2026-12-01'), '2026-12-01');
  assert.equal(firstDue({ every: 'week', n: 1, days: [4] }, '2026-12-01'), '2026-12-03');
  assert.equal(firstDue({ every: 'workday', n: 1 }, '2026-12-05'), '2026-12-07'); // суббота — к понедельнику
  assert.equal(firstDue({ every: 'day', n: 1 }, '2026-12-05'), '2026-12-05');
  assert.equal(ruleWords({ every: 'day', n: 1, until: '2026-12-15' }), 'каждый день до 15.12');
  assert.equal(ruleWords({ every: 'week', n: 1, days: [2, 4] }), 'каждую неделю вт, чт');
  assert.deepEqual(planDays({ every: 'workday', n: 1 }), [1, 2, 3, 4, 5]);
  assert.deepEqual(planDays({ every: 'week', n: 1, days: [2, 4] }), [2, 4]);
  assert.deepEqual(planDays({ every: 'week', n: 2, days: [2] }), []);
});
