// «Мотор» на «Моё» (03.12.2026): журнал «чем завёл дело» и счётчик за 30 дней. node --experimental-strip-types --test (npm test).
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { boostsOf, MOTOR_KEEP, motorCounts, motorOf, toggleBoost, type BoostMark } from './motor.ts';

test('журнал из настроек — без кривых записей и чужих слов', () => {
  const raw = [
    { id: 'a', b: 'срочность', d: '2026-12-03' },
    { id: 'b', b: 'лень', d: '2026-12-03' },
    { id: '', b: 'вызов', d: '2026-12-03' },
    { id: 'c', b: 'вызов', d: '3 декабря' },
    null,
    'мусор',
  ];
  assert.deepEqual(motorOf(raw), [{ id: 'a', b: 'срочность', d: '2026-12-03' }]);
  assert.deepEqual(motorOf(undefined), []);
  assert.deepEqual(motorOf({ a: 1 }), []);
});

test('отметить, снять, несколько слов у одного дела — в порядке MOTOR', () => {
  let log: BoostMark[] = [];
  log = toggleBoost(log, 't1', 'человек', '2026-12-03');
  log = toggleBoost(log, 't1', 'срочность', '2026-12-03');
  log = toggleBoost(log, 't2', 'вызов', '2026-12-03');
  assert.deepEqual(boostsOf(log, 't1'), ['срочность', 'человек']);
  assert.deepEqual(boostsOf(log, 't2'), ['вызов']);
  log = toggleBoost(log, 't1', 'человек', '2026-12-04');
  assert.deepEqual(boostsOf(log, 't1'), ['срочность']);
  assert.equal(toggleBoost(log, 't1', 'лень', '2026-12-04'), log);
});

test('журнал не растёт бесконечно', () => {
  let log: BoostMark[] = [];
  for (let i = 0; i < MOTOR_KEEP + 5; i++) log = toggleBoost(log, 't' + i, 'вызов', '2026-12-03');
  assert.equal(log.length, MOTOR_KEEP);
  assert.equal(log[0].id, 't5');
});

test('счётчик — за 30 дней, сегодня включительно', () => {
  const log: BoostMark[] = [
    { id: 'a', b: 'срочность', d: '2026-12-03' },
    { id: 'b', b: 'срочность', d: '2026-11-04' }, // 30-й день, считая сегодня, — входит
    { id: 'c', b: 'срочность', d: '2026-11-03' }, // 31-й — уже нет
    { id: 'd', b: 'человек', d: '2026-12-01' },
  ];
  assert.deepEqual(motorCounts(log, '2026-12-03'), { интерес: 0, новизна: 0, вызов: 0, срочность: 2, человек: 1 });
});
