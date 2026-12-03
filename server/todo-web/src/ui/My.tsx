// «Моё» (#/my, 02.12.2026; снаружи — короткий адрес my.<домен>): самый простой вид Дел. Сверху «Сегодня» — то, что сам
// решил сделать сегодня (это «Сейчас» Дел, focus_on = сегодня), ниже — плашки друг за другом. Плашка — метка (my.ts):
// дело на плашке — обычное дело Дел с проектом, сделкой и человеком, поэтому всё, что добавлено или убрано здесь,
// тут же видно в большом списке и в CRM. Перетащил на «Сегодня» — отметил на сегодня; с «Сегодня» на плашку — снял
// отметку и положил на плашку; с плашки на плашку — переложил. Боковой панели, нижних вкладок и «+» здесь нет
// (класс .simple у .app): вся страница — эти плашки, а большой список — «Все дела».
// «Мотор» (03.12.2026, motor.ts): наверху — пять слов, что заводит дело (интерес, новизна, вызов, срочность, человек),
// у дела в «Сегодня» — молния «чем завёл»; счётчик у слова — сколько раз оно заводило дела за 30 дней.
import { useState } from 'react';
import { cls } from '../lib.ts';
import { addCard, cardsOf, dropCard, moveLabels, onCard, renameCard, shiftCard, type MyCard } from '../my.ts';
import { boostsOf, MOTOR, motorCounts, motorOf, toggleBoost } from '../motor.ts';
import { motorRaw, myCardsRaw, S, saveMotor, saveMyCards, saveNowOrder, setTask, toast, useStore } from '../store.ts';
import type { Task } from '../types.ts';
import { labelTasks, nowList } from '../views.ts';
import { Icon } from './icons.tsx';
import { openPop } from './pop.tsx';
import type { QuickDefaults } from './state.ts';
import { draggingId, setDragId, TaskList, type Mark } from './TaskList.tsx';

export const myCards = (): MyCard[] => cardsOf(myCardsRaw());

/** Плашки целиком — в личные настройки (users.settings.my); отмена — прежний список (убрал плашку по ошибке — вернул
 *  одним касанием). */
function saveCards(next: MyCard[], said?: string) {
  const was = myCards();
  saveMyCards(next).then(() => { if (said) toast(said, () => saveMyCards(was).catch(() => {})); }, () => {});
}

const motorLog = () => motorOf(motorRaw());

/** Наверху «Моё»: пять слов «Мотора»; число — сколько раз слово заводило дела за 30 дней; касание — как им заводить. */
function MotorStrip() {
  const n = motorCounts(motorLog(), S.today);
  return (
    <div className="my-motor">
      <span className="my-motor-t"><Icon name="bolt" size={14} />Мотор</span>
      {MOTOR.map((m) => (
        <button key={m.key} className={cls('my-mt', n[m.key] > 0 && 'on')} title={m.hint}
          onClick={(e) => openPop(e.currentTarget, () => <div className="my-mt-hint"><b>{m.key}</b>{m.hint}</div>)}>
          {m.key}{n[m.key] ? <i>{n[m.key]}</i> : null}
        </button>
      ))}
    </div>
  );
}

/** У дела в «Сегодня»: чем завёл. Пусто — бледная молния, выбрано — первое слово акцентом (и «+N» — остальные: на телефоне
 *  два слова съедали название); касание — выбор, повторное — снять. */
function BoostBtn({ t }: { t: Task }) {
  const on = boostsOf(motorLog(), t.id);
  const pick = (k: string) => saveMotor(toggleBoost(motorLog(), t.id, k, S.today)).catch(() => {});
  return (
    <button className={cls('row-boost', on.length > 0 && 'on')} title={on.length ? 'Завёл: ' + on.join(', ') : 'Чем завёл это дело'} aria-label="Мотор: чем завёл это дело"
      onClick={(e) => {
        e.stopPropagation();
        openPop(e.currentTarget, (close) => (
          <div className="boost-pop">
            <div className="boost-q">Чем заведёшь?</div>
            {MOTOR.map((m) => (
              <button key={m.key} className={cls('mi', on.includes(m.key) && 'sel')} onClick={() => { close(); pick(m.key); }}>
                <Icon name={on.includes(m.key) ? 'check' : 'bolt'} size={18} />
                <span><b>{m.key}</b><small>{m.hint}</small></span>
              </button>
            ))}
          </div>
        ));
      }}>
      <Icon name="bolt" size={14} />{on.length ? <span>{on[0]}{on.length > 1 ? ' +' + (on.length - 1) : ''}</span> : null}
    </button>
  );
}

function toToday(t: Task) {
  if (t.focus_on !== S.today) setTask(t, { focus_on: S.today }, 'В «Сегодня»').catch(() => {});
}

function toCard(t: Task, c: MyCard, cards: MyCard[]) {
  const set: Record<string, unknown> = {};
  const labels = moveLabels(t.labels, cards, c.label);
  const cur = t.labels || [];
  // Уже лежит ровно на этой плашке — метки не трогаем (иначе лишняя правка и тост на каждый бросок внутри плашки).
  if (labels.length !== cur.length || !labels.every((l) => onCard(cur, l))) set.labels = labels;
  if (t.focus_on === S.today) set.focus_on = null;
  if (Object.keys(set).length) setTask(t, set, 'На плашку «' + c.title + '»').catch(() => {});
}

/** Плашка: заголовок, дела, «Добавить». Брошенное дело принимает целиком — и на пустое место, не только на строку
 *  (строка своё бросание обрабатывает сама и гасит dragId, поэтому дважды не сработает). */
function Card({ title, hot, tasks, add, onTask, rowDrop, onRemove, removeTitle, menu, empty, aside }: {
  title: React.ReactNode; hot?: boolean; tasks: Task[]; add: QuickDefaults; onTask: (t: Task) => void;
  rowDrop: (d: Task, target: Task, m: Mark) => void; onRemove: (t: Task) => void; removeTitle: string; menu?: React.ReactNode; empty: string;
  aside?: (t: Task) => React.ReactNode;
}) {
  const [over, setOver] = useState(false);
  return (
    <section className={cls('my-card', hot && 'hot', over && 'drop')}
      onDragOver={(e) => { if (draggingId()) { e.preventDefault(); if (!over) setOver(true); } }}
      onDragLeave={(e) => { if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setOver(false); }}
      onDrop={(e) => {
        setOver(false);
        const id = draggingId();
        if (!id) return;
        e.preventDefault();
        setDragId(null);
        const t = S.tasks.get(id);
        if (t) onTask(t);
      }}>
      <div className="my-ch">
        <span className="my-title">{title}</span>
        {tasks.length ? <span className="my-n">{tasks.length}</span> : null}
        {menu}
      </div>
      <TaskList tasks={tasks} nest={false} rowOpts={{ showProject: true, bare: true, onRemove, removeTitle, aside }} add={add} addLabel="Добавить"
        drop={{ nest: false, onDrop: rowDrop }} empty={<div className="my-empty">{empty}</div>} />
    </section>
  );
}

function CardMenu({ c, cards, rename }: { c: MyCard; cards: MyCard[]; rename: () => void }) {
  const i = cards.findIndex((x) => x.label === c.label);
  return (
    <button className="icon-btn sm my-more" title="Плашка" onClick={(e) => openPop(e.currentTarget, (close) => (
      <div>
        <button className="mi" onClick={() => { close(); rename(); }}><Icon name="pencil" size={18} />Переименовать</button>
        {i > 0 ? <button className="mi" onClick={() => { close(); saveCards(shiftCard(cards, c.label, -1)); }}><Icon name="arrowUp" size={18} />Выше</button> : null}
        {i < cards.length - 1 ? <button className="mi" onClick={() => { close(); saveCards(shiftCard(cards, c.label, 1)); }}><Icon name="arrowDown" size={18} />Ниже</button> : null}
        <button className="mi" onClick={() => { close(); saveCards(dropCard(cards, c.label), 'Плашка убрана, дела остались в Делах с меткой «' + c.label + '»'); }}>
          <Icon name="trash" size={18} />Убрать плашку
        </button>
      </div>
    ))}><Icon name="more" size={18} /></button>
  );
}

/** Название в строке ввода: Enter — сохранить, Esc или пусто — отказаться. */
function TitleInput({ value, placeholder, done }: { value: string; placeholder: string; done: (v: string | null) => void }) {
  const [v, setV] = useState(value);
  return (
    <input className="my-input" autoFocus value={v} placeholder={placeholder} onChange={(e) => setV(e.target.value)}
      onKeyDown={(e) => { if (e.key === 'Enter') done(v.trim() || null); if (e.key === 'Escape') done(null); }}
      onBlur={() => done(v.trim() && v.trim() !== value ? v.trim() : null)} />
  );
}

export function MyView() {
  useStore();
  const [editing, setEditing] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const cards = myCards();
  const today = nowList();
  const inToday = new Set(today.map((t) => t.id));
  const day = new Date(S.today + 'T12:00:00').toLocaleDateString('ru-RU', { weekday: 'long', day: 'numeric', month: 'long' });
  const todayDrop = (d: Task, target: Task, m: Mark) => {
    // Порядок «Сегодня» — тот же, что у «Сейчас» в большом списке (now_order): переставил здесь — там так же.
    const ids = today.map((x) => x.id).filter((x) => x !== d.id);
    let i = ids.indexOf(target.id);
    if (m === 'after') i++;
    ids.splice(i < 0 ? ids.length : i, 0, d.id);
    toToday(d);
    saveNowOrder(ids).catch(() => {});
  };
  return (
    <div className="my">
      <div className="my-top">
        <h1>Моё</h1>
        <span className="my-day">{day}</span>
        <a className="my-all" href="#/now">Все дела<Icon name="chevR" size={16} /></a>
      </div>
      <MotorStrip />
      <Card title="Сегодня" hot tasks={today} aside={(t) => <BoostBtn t={t} />} add={{ focus_on: S.today }} onTask={toToday} rowDrop={todayDrop}
        onRemove={(t) => setTask(t, { focus_on: null }, 'Убрано из «Сегодня»').catch(() => {})} removeTitle="Убрать из «Сегодня»"
        empty="Перетащи сюда с плашек то, что сделаешь сегодня (на телефоне — подержи строку пальцем)." />
      {cards.map((c) => {
        const list = labelTasks(c.label).filter((t) => !inToday.has(t.id));
        return (
          <Card key={c.label} tasks={list} add={{ labels: [c.label] }}
            title={editing === c.label
              ? <TitleInput value={c.title} placeholder="Название плашки" done={(v) => { setEditing(null); if (v) saveCards(renameCard(cards, c.label, v)); }} />
              : c.title}
            onTask={(t) => toCard(t, c, cards)} rowDrop={(d) => toCard(d, c, cards)}
            onRemove={(t) => setTask(t, { labels: moveLabels(t.labels, cards, null) }, 'Убрано с плашки — дело осталось в Делах').catch(() => {})}
            removeTitle="Убрать с плашки (дело останется в Делах)"
            menu={<CardMenu c={c} cards={cards} rename={() => setEditing(c.label)} />}
            empty={'Пусто. Добавь дело или перетащи сюда — оно получит метку «' + c.label + '».'} />
        );
      })}
      {adding
        ? <div className="my-card my-new"><TitleInput value="" placeholder="Название новой плашки: «Для себя», «Сделки»…" done={(v) => { setAdding(false); if (v) saveCards(addCard(cards, v)); }} /></div>
        : <button className="my-add" onClick={() => setAdding(true)}><Icon name="plus" size={16} sw={2} />Плашка</button>}
      {!cards.length ? <p className="my-hint">Плашка — это метка Дел: всё, что на ней лежит, — обычные дела с проектами и сделками, их видно и в большом списке.</p> : null}
    </div>
  );
}
