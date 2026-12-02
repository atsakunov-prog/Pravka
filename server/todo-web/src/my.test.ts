// «Моё» (#/my, 02.12.2026): плашки = метки, перенос между плашками. node --experimental-strip-types --test (npm test).
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { addCard, cardLabel, cardsOf, dropCard, moveLabels, onCard, renameCard, shiftCard, type MyCard } from './my.ts';

test('метка из названия: строчными, пробелы дефисом, края чистые', () => {
  assert.equal(cardLabel('Продвижение сделок'), 'продвижение-сделок');
  assert.equal(cardLabel('  ЗФ '), 'зф');
  assert.equal(cardLabel('Для   себя'), 'для-себя');
  assert.equal(cardLabel('#деньги'), 'деньги');
  assert.equal(cardLabel('   '), '');
});

test('плашки из настроек: не список — пусто, пустые и повторы выброшены, без названия — метка', () => {
  assert.deepEqual(cardsOf(undefined), []);
  assert.deepEqual(cardsOf({ label: 'x' }), []);
  assert.deepEqual(cardsOf([{ label: 'зф', title: 'ЗФ' }, { label: 'ЗФ', title: 'ещё' }, { label: '', title: 'пусто' }, { label: 'книги' }]),
    [{ label: 'зф', title: 'ЗФ' }, { label: 'книги', title: 'книги' }]);
});

test('добавить, переименовать, убрать, сдвинуть', () => {
  let c: MyCard[] = [];
  c = addCard(c, 'ЗФ');
  c = addCard(c, 'Для себя');
  assert.deepEqual(c, [{ label: 'зф', title: 'ЗФ' }, { label: 'для-себя', title: 'Для себя' }]);
  assert.equal(addCard(c, 'зф'), c); // та же метка — без изменений
  assert.equal(addCard(c, '  '), c);
  assert.deepEqual(renameCard(c, 'зф', 'Знакомый финансист')[0], { label: 'зф', title: 'Знакомый финансист' });
  assert.equal(renameCard(c, 'зф', ' '), c); // пустое имя не ставится
  assert.deepEqual(shiftCard(c, 'для-себя', -1).map((x) => x.label), ['для-себя', 'зф']);
  assert.equal(shiftCard(c, 'зф', -1), c); // выше первой — некуда
  assert.equal(shiftCard(c, 'нет', 1), c);
  assert.deepEqual(dropCard(c, 'зф').map((x) => x.label), ['для-себя']);
});

test('на плашке ли дело и метки после переноса: одна плашка, чужие метки целы', () => {
  const cards: MyCard[] = [{ label: 'зф', title: 'ЗФ' }, { label: 'для-себя', title: 'Для себя' }];
  assert.equal(onCard(['машина', 'ЗФ'], 'зф'), true);
  assert.equal(onCard(null, 'зф'), false);
  assert.deepEqual(moveLabels(['машина', 'зф'], cards, 'для-себя'), ['машина', 'для-себя']);
  assert.deepEqual(moveLabels(['ЗФ'], cards, null), []);
  assert.deepEqual(moveLabels(undefined, cards, 'зф'), ['зф']);
});
