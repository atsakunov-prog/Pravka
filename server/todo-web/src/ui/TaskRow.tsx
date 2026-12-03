// Строка задачи — анатомия Todoist: круглая галочка цвета приоритета, название, серое описание, строка меты
// (срок цветом близости, повтор, дедлайн, внутри, комментарии, метки, человек), справа — проект; при наведении — кнопки.
import { setDue } from './acts.ts';
import { useRef, useState, type DragEvent, type PointerEvent as RPE } from 'react';
import { deadlineWords, diffDays, dueWords, dueTone, nowHm } from '../dates.ts';
import { cls, dealShort, labelColor, personName, projectColor, telLink, tgLink } from '../lib.ts';
import { completeSoon, ops, S, ticking } from '../store.ts';
import type { Task } from '../types.ts';
import { childrenOf, commentCount, placed } from '../views.ts';
import { dirColor, dirShort, mainDir } from '../krug.ts';
import { Icon } from './icons.tsx';
import { openPop } from './pop.tsx';
import { Scheduler } from './pickers.tsx';
import { openTask, UI } from './state.ts';
import { TaskMenu } from './TaskMenu.tsx';
import { pickPlace } from './Krug.tsx';
import { touchDragging } from '../touchdrag.ts';

export interface RowOpts {
  showProject?: boolean;
  depth?: number;
  hasKids?: boolean;
  collapsed?: boolean;
  onToggle?: () => void;
  drag?: {
    onDragStart: (e: DragEvent, t: Task) => void;
    onDragOver: (e: DragEvent, t: Task, el: HTMLElement) => void;
    onDrop: (e: DragEvent, t: Task) => void;
    onDragEnd: () => void;
    mark?: 'before' | 'after' | 'into' | null;
  };
  selected?: boolean;
  onSelect?: (t: Task, e: React.MouseEvent) => void;
  hideDate?: boolean;
  /** Не показывать направление дерева жизни (вид самого направления или цели). */
  hideDir?: boolean;
  /** Кнопка «Разложить» — выбор места в дереве прямо в строке (списки «Без места»): быстрее, чем тащить по одной. */
  placeBtn?: boolean;
  /** В ленте дня: время — слева в ленте, в строке его нет. */
  inPlan?: boolean;
  /** «Моё» (#/my): крестик в строке — убрать с плашки или из «Сегодня»; дело при этом остаётся в Делах. Виден и на
   *  телефоне (наведения там нет), кнопки наведения в этом виде спрятаны (glow.css, .my .tacts). */
  onRemove?: (t: Task) => void;
  removeTitle?: string;
  /** «Моё»: строка без шума — название, срок и проект (Саша 02.12: «давай уберём шум»); люди, «написать», метки,
   *  дерево, комментарии и заметка — в окне дела по тапу. */
  bare?: boolean;
  /** «Моё»: своя кнопка справа в строке открытого дела, перед крестиком (на «Сегодня» — «Мотор»: чем завёл дело). */
  aside?: (t: Task) => React.ReactNode;
}

export function Checkbox({ t, onDone }: { t: Task; onDone?: () => void }) {
  const p = t.priority ?? 4;
  const tick = ticking.has(t.id); // заливается: строка уйдёт через 290 мс (store.completeSoon)
  const done = t.status !== 'open';
  return (
    <button className={cls('cb', p < 4 && 'p' + p, (done || tick) && 'done', tick && 'tick')} aria-label={done ? 'Вернуть в работу' : 'Выполнить'}
      onClick={(e) => {
        e.stopPropagation();
        if (done) ops([{ op: 'task.reopen', id: t.id }]).catch(() => {});
        else {
          onDone?.();
          completeSoon(t, e.shiftKey);
        }
      }}>
      <i><Icon name="checkSm" size={14} sw={2} /></i>
    </button>
  );
}

export function Meta({ t, showProject, hideDate, hideDir, inPlan, bare }: { t: Task; showProject?: boolean; hideDate?: boolean; hideDir?: boolean; inPlan?: boolean; bare?: boolean }) {
  const today = S.today;
  const kids = childrenOf(t.id);
  const kidsDone = kids.filter((k) => k.status === 'done').length;
  const comments = commentCount(t.id);
  const proj = t.project_id ? S.projects.get(t.project_id) : null;
  const items = [];
  if (inPlan) {
    // время — слева в ленте дня
  } else if (t.due_date && hideDate && t.due_time) {
    items.push(<span key="d" className="m"><Icon name="alarm" size={12} />{t.due_time.slice(0, 5)}{t.recur ? <Icon name="repeat" size={12} /> : null}</span>);
  } else if (t.due_date && hideDate && t.recur) {
    items.push(<span key="d" className="m"><Icon name="repeat" size={12} /></span>);
  }
  if (t.due_date && !hideDate) {
    items.push(
      <span key="d" className={'m ' + dueTone(t.due_date, today, t.due_time, nowHm())}>
        <Icon name="calendar" size={12} />{dueWords(t.due_date, today)}{t.due_time ? ' ' + t.due_time.slice(0, 5) : ''}
        {t.recur ? <Icon name="repeat" size={12} /> : null}
      </span>,
    );
  }
  if (t.deadline) {
    const near = (Date.parse(t.deadline) - Date.parse(today)) / 864e5 < 7;
    items.push(<span key="dl" className={'m' + (t.deadline < today ? ' d-over' : near ? ' d-tom' : '')}><Icon name="deadline" size={12} />{deadlineWords(t.deadline, today)}</span>);
  }
  // «Моё» (02.12.2026): срок и дедлайн — выше, дальше только проект (и сделка — связь с CRM); без проекта — ничего,
  // «Входящие» в этом виде — тоже шум.
  if (bare) {
    if (proj) {
      items.push(
        <span key="pr" className="m where">
          {t.deal_id ? `${proj.name} / ${dealShort(t.deal_id)}` : proj.name}
          <span className="hash" style={{ color: projectColor(proj), fontSize: 13 }}>#</span>
        </span>,
      );
    }
    return items.length ? <div className="tmeta">{items}</div> : null;
  }
  // Длительность у дела без часа (23.11.2026): по ней лента дня считает, влезает ли день; у дела с часом она — в ленте.
  if (t.estimate_min && !t.due_time && t.status === 'open') items.push(<span key="est" className="m est">{t.estimate_min >= 60 ? `${Math.floor(t.estimate_min / 60)} ч${t.estimate_min % 60 ? ' ' + (t.estimate_min % 60) : ''}` : t.estimate_min + ' мин'}</span>);
  if (kids.length && !inPlan) items.push(<span key="k" className="m"><Icon name="sub" size={12} />{kidsDone}/{kids.length}</span>); // в ленте они «Внутри»
  if (comments) items.push(<span key="c" className="m"><Icon name="comment" size={12} />{comments}</span>);
  if (t.remind_at || t.remind_place) items.push(<span key="r" className="m" title={t.remind_place || ''}><Icon name="alarm" size={12} /></span>);
  if (t.person_id) {
    const who = personName(t.person_id);
    const w = t.ball === 'waiting' ? 'жду: ' : t.ball === 'agenda' ? 'обсудить: ' : '';
    // Сколько жду (waiting_since) и пора ли пнуть (nudge_on) — из прежних Дел: у Todoist этого нет.
    const days = t.ball === 'waiting' && t.waiting_since ? diffDays(today, t.waiting_since) : 0;
    items.push(<span key="p" className="m"><Icon name="user" size={12} />{w}{who}{days >= 2 ? ` · ${days} дн.` : ''}</span>);
    if (t.ball === 'waiting' && t.nudge_on && t.nudge_on <= today) items.push(<span key="n" className="m d-over"><Icon name="bell" size={12} />пнуть</span>);
    // Связь прямо из дела (23.11.2026): «написать» открывает чат Telegram, «позвонить» — номер; клик не открывает дело.
    if (t.status === 'open') {
      const tel = /позвон|набрать|созвон/i.test(t.title) ? telLink(t.person_id) : null;
      const tg = tgLink(t.person_id);
      if (tel) items.push(<a key="tel" className="m reach" href={tel} onClick={(e) => e.stopPropagation()} title="Позвонить"><Icon name="bell" size={12} />позвонить</a>);
      if (tg) items.push(<a key="tg" className="m reach" href={tg} target="_blank" rel="noopener" onClick={(e) => e.stopPropagation()} title="Написать в Telegram"><Icon name="send" size={12} />написать</a>);
    }
  }
  for (const l of t.labels || []) items.push(<span key={'l' + l} className="m lbl-chip" style={{ color: labelColor(l) }}><Icon name="tag" size={12} />{l}</span>);
  // Место в дереве жизни (23.11.2026): направление — светящейся точкой своего цвета, цель — рядом. В виде направления
  // или цели не повторяется (hideDir).
  // В проекте направление у всех одно (проекта) — там только цель, если задача висит на своей.
  const dk = hideDir || (!showProject && t.project_id) ? null : mainDir(t);
  if (dk) {
    items.push(
      <a key="dir" className="m dir-m" href={'#/dir/' + dk} onClick={(e) => e.stopPropagation()} style={{ '--dc': dirColor(dk) } as React.CSSProperties} title="Направление в дереве жизни">
        <i className="dir-dot" />{t.why_id && t.why_goal && t.why_title ? t.why_title : dirShort(dk)}
      </a>,
    );
  } else if (t.why_id && t.why_goal && t.why_title && !hideDir) items.push(<span key="w" className="m" title="Зачем"><Icon name="target" size={12} />{t.why_title}</span>);
  // Без проекта, но с местом в дереве — не «Входящие» (их там нет): место уже сказал чип направления.
  if (showProject && (proj || (!placed(t) && !inPlan))) { // в ленте дня «Входящие» у каждой строки — шум
    const where = t.deal_id ? `${proj?.name || ''} / ${dealShort(t.deal_id)}` : proj ? proj.name + (t.section_name ? ' / ' + t.section_name : '') : 'Входящие';
    items.push(
      <span key="pr" className="m where">
        {where}
        {proj ? <span className="hash" style={{ color: projectColor(proj), fontSize: 13 }}>#</span> : <Icon name="inbox" size={12} />}
      </span>,
    );
  }
  if (!items.length) return null;
  return <div className="tmeta">{items}</div>;
}

export function TaskRow({ t, opts = {} }: { t: Task; opts?: RowOpts }) {
  const ref = useRef<HTMLDivElement>(null);
  const [dx, setDx] = useState(0);
  const sw = useRef<{ x: number; y: number; id: number; on: boolean } | null>(null);
  const d = opts.drag;
  // Свайп на телефоне: вправо — выполнить, влево — срок (как у Todoist на Android).
  const down = (e: RPE) => {
    if (e.pointerType !== 'touch') return;
    sw.current = { x: e.clientX, y: e.clientY, id: e.pointerId, on: false };
  };
  const move = (e: RPE) => {
    const s = sw.current;
    if (!s) return;
    // Палец поднял строку долгим нажатием (touchdrag.ts) — это перетаскивание, не свайп.
    if (touchDragging()) { sw.current = null; setDx(0); return; }
    const mx = e.clientX - s.x, my = e.clientY - s.y;
    if (!s.on) {
      if (Math.abs(my) > 10) { sw.current = null; return; }
      if (Math.abs(mx) > 12) s.on = true;
    }
    if (s.on) setDx(mx);
  };
  const up = () => {
    const s = sw.current;
    sw.current = null;
    if (!s?.on) return;
    const w = ref.current?.offsetWidth || 300;
    if (dx > w * 0.3) {
      completeSoon(t);
    } else if (dx < -w * 0.3 && ref.current) {
      openPop(ref.current, (close) => <Scheduler tasks={[t]} value={t as any} close={close} onPick={(v) => setDue(t, v)} />, { cls: 'sched' });
    }
    setDx(0);
  };
  return (
    <div ref={ref} data-id={t.id}
      className={cls('task', opts.selected && 'sel', UI.focus === t.id && 'focus', t.status !== 'open' && 'closed',
        d?.mark === 'before' && 'drop-before', d?.mark === 'after' && 'drop-after', d?.mark === 'into' && 'drop-into')}
      style={{ marginLeft: (opts.depth || 0) * 28, ...(dx ? { transform: `translateX(${dx}px)`, transition: 'none' } : {}) }}
      draggable={!!d && t.status === 'open'}
      onDragStart={d ? (e) => d.onDragStart(e, t) : undefined}
      onDragOver={d ? (e) => d.onDragOver(e, t, ref.current!) : undefined}
      onDrop={d ? (e) => d.onDrop(e, t) : undefined}
      onDragEnd={d ? d.onDragEnd : undefined}
      onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={() => { sw.current = null; setDx(0); }}
      onClick={(e) => {
        if (opts.onSelect && (e.metaKey || e.ctrlKey || e.shiftKey)) {
          opts.onSelect(t, e);
          return;
        }
        openTask(t.id);
      }}
      onContextMenu={(e) => {
        e.preventDefault();
        openPop(new DOMRect(e.clientX, e.clientY, 0, 0), (close) => <TaskMenu t={t} close={close} />);
      }}>
      {d ? <span className="grip d-only" onClick={(e) => e.stopPropagation()}><Icon name="grip" size={16} /></span> : null}
      {opts.hasKids ? (
        <button className="tw" onClick={(e) => { e.stopPropagation(); opts.onToggle?.(); }} aria-label="Свернуть">
          <Icon name={opts.collapsed ? 'chevR' : 'chevD'} size={16} />
        </button>
      ) : null}
      <Checkbox t={t} />
      <div className="tbody">
        <div className="ttl">{t.title}</div>
        {t.notes && !opts.bare ? <div className="tdesc">{t.notes.split('\n')[0]}</div> : null}
        <Meta t={t} showProject={opts.showProject} hideDate={opts.hideDate} hideDir={opts.hideDir} inPlan={opts.inPlan} bare={opts.bare} />
        {opts.placeBtn && t.status === 'open' ? (
          <button className="place-btn" onClick={(e) => { e.stopPropagation(); pickPlace(e.currentTarget, t); }}><Icon name="tree" size={13} />Разложить</button>
        ) : null}
      </div>
      {opts.aside && t.status === 'open' ? opts.aside(t) : null}
      {opts.onRemove && t.status === 'open' ? (
        <button className="icon-btn sm row-rm" title={opts.removeTitle || 'Убрать'} aria-label={opts.removeTitle || 'Убрать'}
          onClick={(e) => { e.stopPropagation(); opts.onRemove!(t); }}><Icon name="x" size={16} /></button>
      ) : null}
      {t.status === 'open' ? (
        <div className="tacts d-only" onClick={(e) => e.stopPropagation()}>
          <button className="icon-btn sm" title="Изменить" onClick={() => openTask(t.id, true)}><Icon name="pencil" size={18} /></button>
          <button className="icon-btn sm" title="Срок" onClick={(e) => openPop(e.currentTarget, (close) => <Scheduler tasks={[t]} value={t as any} close={close} onPick={(v) => setDue(t, v)} />, { cls: 'sched' })}><Icon name="calendar" size={18} /></button>
          <button className="icon-btn sm" title="Комментарий" onClick={() => openTask(t.id, false, true)}><Icon name="comment" size={18} /></button>
          <button className="icon-btn sm" title="Ещё" onClick={(e) => openPop(e.currentTarget, (close) => <TaskMenu t={t} close={close} />)}><Icon name="more" size={18} /></button>
        </div>
      ) : null}
    </div>
  );
}
