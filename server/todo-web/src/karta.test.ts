// Карта клиентов (#/clients): деньги словами, разбор суммы из поля счёта, даты. node --experimental-strip-types --test (npm test).
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { ago, isLate, moneyLine, mskDay, parseRub, rub, taskHint, type KTask } from './karta.ts';

const NB = ' ';

test('рубли из копеек: тысячи неразрывным пробелом, копейки только если есть', () => {
  assert.equal(rub(45000000), `450${NB}000${NB}₽`);
  assert.equal(rub(150), `1,50${NB}₽`);
  assert.equal(rub(0), `0${NB}₽`);
  assert.equal(rub(null), `0${NB}₽`);
  assert.equal(rub(123456789), `1${NB}234${NB}567,89${NB}₽`);
});

test('сумма, как пишут руками', () => {
  assert.equal(parseRub('450000'), 45000000);
  assert.equal(parseRub('450 000'), 45000000);
  assert.equal(parseRub('450к'), 45000000);
  assert.equal(parseRub('450 тыс'), 45000000);
  assert.equal(parseRub('1,5 млн'), 150000000);
  assert.equal(parseRub('12 500,50'), 1250050);
  assert.equal(parseRub('300 000 ₽'), 30000000);
  assert.equal(parseRub(''), null);
  assert.equal(parseRub('0'), null);
  assert.equal(parseRub('сто'), null);
  assert.equal(parseRub('12,345'), null);
});

test('день по Москве: поздний вечер UTC — уже завтра', () => {
  assert.equal(mskDay('2026-12-10T22:30:00+00:00'), '2026-12-11');
  assert.equal(mskDay('2026-12-11'), '2026-12-11');
});

test('давно ли: сегодня, вчера, дни, дальше дата', () => {
  const today = '2026-12-11';
  assert.equal(ago('2026-12-11T08:00:00+03:00', today), 'сегодня');
  assert.equal(ago('2026-12-10T08:00:00+03:00', today), 'вчера');
  assert.equal(ago('2026-12-08T08:00:00+03:00', today), '3 дня назад');
  assert.equal(ago('2026-11-20T08:00:00+03:00', today), '20 ноя');
  assert.equal(ago(null, today), '');
});

test('счета одной строкой', () => {
  const today = '2026-12-11';
  assert.equal(moneyLine(null, today), null);
  assert.equal(moneyLine({ invoiced_kop: 0, invoiced_n: 0, late_n: 0, planned_kop: 0, planned_n: 0, paid_last: null }, today), null);
  assert.equal(
    moneyLine({ invoiced_kop: 30000000, invoiced_n: 2, late_n: 1, planned_kop: 10000000, planned_n: 1, paid_last: { on: '2026-12-03', kop: 5000000 } }, today),
    `выставлено 300${NB}000${NB}₽ (1 просрочен) · ждём счёта 100${NB}000${NB}₽ · оплата 3 дек — 50${NB}000${NB}₽`,
  );
});

test('счёт просрочен: срок оплаты, без него — 14 дней со счёта', () => {
  const today = '2026-12-11';
  assert.equal(isLate({ invoiced_on: '2026-12-01', paid_on: null, due_on: null }, today), false);
  assert.equal(isLate({ invoiced_on: '2026-11-20', paid_on: null, due_on: null }, today), true);
  assert.equal(isLate({ invoiced_on: '2026-11-20', paid_on: null, due_on: '2026-12-20' }, today), false);
  assert.equal(isLate({ invoiced_on: '2026-11-01', paid_on: '2026-11-05', due_on: null }, today), false);
  assert.equal(isLate({ invoiced_on: null, paid_on: null, due_on: '2026-11-01' }, today), false);
});

test('подсказка у дела: наше — кто и срок, «ждём» — от кого и с какого дня', () => {
  const today = '2026-12-11';
  const t: KTask = { id: 'x', num: 1, title: 'т', due_date: '2026-12-15', who: 'Ольга', person: 'Иван', owed: false, since: '2026-12-03T10:00:00+03:00' };
  assert.equal(taskHint(t, today, false), 'Ольга · до 15 дек');
  assert.equal(taskHint({ ...t, due_date: '2026-12-01' }, today, false), 'Ольга · просрочено 1 дек');
  assert.equal(taskHint(t, today, true), 'Иван · с 3 дек');
  assert.equal(taskHint({ ...t, person: null, since: null, due_date: null }, today, true), 'Ольга');
});
