import './community.css';
import { Widget, Breakdown } from './SocialWidget';
import { useEffect, useRef, useState } from 'react';
import useSWR, { useSWRConfig } from 'swr';
import { useAuth } from '@/state/AuthContext';
import { resolveApiUrl, apiFetch } from '@/lib/api';
import { Button } from '@/components/ui/Button';
import { Modal } from '@/components/ui/Modal';
import { Person, muted, count, dateLabel, useList } from './common';
import type { FeedItem, WorkoutDetail, SocialComment } from './types';

function Photo({ item, preview }: { item: FeedItem; preview?: string | null }) {
  const { token } = useAuth();
  const [src, setSrc] = useState('');
  useEffect(() => {
    if (!token || !item.photo_url || preview !== undefined) return;
    const controller = new AbortController();
    let url = '';
    fetch(resolveApiUrl(`/api/social/workouts/${item.id}/photo/`), {
      headers: { ['Authorization']: `Token ${token}` },
      signal: controller.signal,
      cache: 'no-store',
      redirect: 'error',
    })
      .then(async (response) => {
        if (!response.ok) return;
        const blob = await response.blob();
        if (controller.signal.aborted) return;
        url = URL.createObjectURL(blob);
        setSrc(url);
      })
      .catch(() => {});
    return () => {
      controller.abort();
      if (url) URL.revokeObjectURL(url);
    };
  }, [token, item.id, item.photo_url, preview]);
  const photo = preview === undefined ? src : preview;
  // eslint-disable-next-line @next/next/no-img-element
  return photo ? <img src={photo} alt="Фото тренировки" /> : null;
}
function Hero({ item, preview }: { item: FeedItem; preview?: string | null }) {
  const best = item.show_weights && item.record;
  return (
    <span className="workout-art">
      <svg viewBox="0 0 360 210" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
        <path
          stroke="#78efd8"
          opacity=".15"
          strokeWidth="1.5"
          d="M-30 184 270 -10M-30 164 250 -10M-30 144 230 -10M150 225 390 70M180 225 390 90"
        />
        <g
          transform="rotate(-29 224 94)"
          stroke="#80f3e0"
          strokeWidth="2.5"
          fill="#153d44"
        >
          <rect x="95" y="84" width="258" height="20" rx="8" />
          {[117, 140, 285, 308].map((x, i) => (
            <rect
              key={x}
              x={x}
              y={i === 0 || i === 3 ? 52 : 32}
              width="23"
              height={i === 0 || i === 3 ? 84 : 124}
              rx="10"
            />
          ))}
          <path d="M182 90h80M149 46v42M294 46v42" strokeLinecap="round" />
        </g>
      </svg>
      <Photo key={`${item.id}:${item.photo_url}`} item={item} preview={preview} />
      <span className="post-percent">{item.completion_percent}%</span>
      {best && (
        <b className="record-tag">
          <svg
            aria-hidden
            viewBox="0 0 24 24"
            stroke="currentColor"
            fill="none"
            strokeWidth="2"
            width="16"
          >
            <path d="M6 3H18V9Q12 21 6 9ZM6 5H2Q2 12 7 12M18 5H22Q22 12 17 12M12 15V21M7 21H17" />
          </svg>
          Личный рекорд
        </b>
      )}
      <span className="art-title">
        <strong>{item.day_name || item.program_name || 'Тренировка'}</strong>
        {best
          ? `${best.exercise_name} · ${best.weight} кг${best.reps != null ? ' × ' + best.reps : ''}`
          : item.day_name && item.program_name}
      </span>
    </span>
  );
}
export function Summary({
  item,
  compact = false,
  preview,
}: {
  item: FeedItem;
  compact?: boolean;
  preview?: string | null;
}) {
  const photo = preview === undefined ? item.photo_url : preview;
  if (item.widget && !photo) {
    return (
      <span className="block text-left">
        {item.caption && (
          <span
            className={
              'block whitespace-pre-wrap px-4 pb-3 ' + (compact ? 'line-clamp-3' : '')
            }
          >
            {item.caption}
          </span>
        )}
        <Widget item={item} widget={item.widget} compact={compact} />
        {!compact && item.muscles.length > 0 && (
          <span className={muted}>{item.muscles.join(' · ')}</span>
        )}
      </span>
    );
  }
  if (compact)
    return (
      <span className="block text-left">
        {item.caption && (
          <span className="whitespace-pre-wrap px-4 pb-3 line-clamp-3">
            {item.caption}
          </span>
        )}
        <Hero item={item} />
        <span className="post-stats">
          {item.duration_minutes != null && (
            <span>
              <strong>{item.duration_minutes} мин</strong>время
            </span>
          )}
          <span>
            {count(item.exercise_count, 'упражнение', 'упражнения', 'упражнений').replace(
              ' ',
              '\n',
            )}
          </span>
          <span>
            {count(item.set_count, 'подход', 'подхода', 'подходов').replace(' ', '\n')}
          </span>
          {item.show_tonnage !== false && item.tonnage != null && (
            <span>
              <strong>{item.tonnage.toLocaleString('ru-RU')} кг</strong>тоннаж
            </span>
          )}
        </span>
        <span className="sr-only">
          {[item.program_name, item.day_name].filter(Boolean).join(' · ')}
        </span>
      </span>
    );
  return (
    <div className="space-y-3 text-left">
      <Hero item={item} preview={preview} />
      <p className="font-semibold">
        {[item.program_name, item.day_name].filter(Boolean).join(' · ') || 'Тренировка'}
      </p>
      {item.caption && (
        <p className={'text-sm whitespace-pre-wrap ' + (compact ? 'line-clamp-3' : '')}>
          {item.caption}
        </p>
      )}
      <div className="grid grid-cols-2 gap-2 rounded-2xl bg-slate-50 p-3 text-sm dark:bg-slate-800">
        <span>
          {count(item.exercise_count, 'упражнение', 'упражнения', 'упражнений')}
        </span>
        <span>{count(item.set_count, 'подход', 'подхода', 'подходов')}</span>
        {item.show_tonnage !== false && item.tonnage != null && (
          <strong>{item.tonnage.toLocaleString('ru-RU')} кг</strong>
        )}
        {item.duration_minutes != null && <span>{item.duration_minutes} мин</span>}
        <span>
          Выполнено <strong className="text-primary">{item.completion_percent}%</strong>
        </span>
      </div>
      <div className="flex flex-wrap gap-2">
        {item.muscles.map((m) => (
          <span
            className="rounded-full bg-primary/10 px-2.5 py-1 text-xs text-primary"
            key={m}
          >
            {m}
          </span>
        ))}
      </div>
    </div>
  );
}
export function useFeed(path: string | null = '/api/social/feed/') {
  const feed = useList<FeedItem>(path);
  const { mutate } = useSWRConfig();
  function update(id: number, change: (row: FeedItem) => Partial<FeedItem>) {
    return mutate(
      (key) =>
        typeof key === 'string' &&
        /^\/api\/social\/(feed|profile\/\d+\/workouts)\/$/.test(key),
      (data?: import('./common').Page<FeedItem>) =>
        data && {
          ...data,
          results: data.results.map((row) =>
            row.id === id ? { ...row, ...change(row) } : row,
          ),
        },
      false,
    );
  }
  return { ...feed, update };
}
type Open = (id: number) => void;
export function FeedCard({
  item,
  actions,
  open,
  workout,
  update,
}: {
  item: FeedItem;
  actions?: React.ReactNode;
  open: Open;
  workout: (id: number, discussion?: boolean) => void;
  update: ReturnType<typeof useFeed>['update'];
}) {
  const { token, user } = useAuth();
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const latest = item.latest_comment;
  const input = useRef<HTMLInputElement>(null);
  const [text, setText] = useState('');
  const [error, setError] = useState(false);
  async function send() {
    if (!text.trim() || busy) return;
    setBusy(true);
    setError(false);
    try {
      const comment = await apiFetch<SocialComment>(
        `/api/social/workouts/${item.id}/comments/`,
        { token, method: 'POST', body: JSON.stringify({ text: text.trim() }) },
      );
      await update(item.id, (row) => ({
        latest_comment: comment,
        comment_count: row.comment_count + 1,
      }));
      setText('');
    } catch {
      setError(true);
    } finally {
      setBusy(false);
    }
  }
  const liked = item.liked_by_me;
  const fired = !!item.fired_by_me;
  async function fire() {
    setBusy(true);
    setFailed(false);
    try {
      const result = await apiFetch<{ fired: boolean; fire_count: number }>(
        `/api/social/workouts/${item.id}/fire/`,
        { token, method: fired ? 'DELETE' : 'POST' },
      );
      await update(item.id, () => ({
        fired_by_me: result.fired,
        fire_count: result.fire_count,
      }));
    } catch {
      setFailed(true);
    } finally {
      setBusy(false);
    }
  }
  async function toggle() {
    setBusy(true);
    setFailed(false);
    try {
      const result = await apiFetch<{ liked: boolean } | undefined>(
        `/api/social/workouts/${item.id}/like/`,
        { token, method: liked ? 'DELETE' : 'POST' },
      );
      await update(item.id, (row) => ({
        liked_by_me: result?.liked ?? !liked,
        like_count: Math.max(0, row.like_count + (liked ? -1 : 1)),
      }));
    } catch {
      setFailed(true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <article className="post-card">
      <Person person={item.owner} open={open} caption={dateLabel(item.date)} />
      <button
        className="block w-full"
        aria-label={`Открыть тренировку ${item.owner.display_name}`}
        onClick={() => workout(item.id)}
      >
        <Summary item={item} compact />
      </button>
      <div className="post-actions">
        <button
          className="min-h-11 px-2 aria-pressed:text-rose-500"
          disabled={busy || item.owner.id === user?.id}
          aria-pressed={liked}
          aria-label={liked ? 'Убрать отметку Нравится' : 'Поставить отметку Нравится'}
          onClick={toggle}
        >
          <svg
            viewBox="0 0 24 24"
            stroke="currentColor"
            strokeWidth="1.7"
            fill={liked ? 'currentColor' : 'none'}
            aria-hidden="true"
            className={
              'inline-block w-5 motion-safe:transition-transform ' +
              (liked ? 'scale-125' : '')
            }
          >
            <path d="M12 21 3 12C-2 5 7 0 12 6c5-6 14-1 9 6Z" />
          </svg>{' '}
          {item.like_count}
        </button>
        <button
          aria-pressed={fired}
          disabled={busy || item.owner.id === user?.id}
          aria-label={fired ? 'Убрать огонь' : 'Огонь'}
          onClick={fire}
          className="aria-pressed:text-orange-500"
        >
          <svg
            aria-hidden
            viewBox="0 0 24 24"
            fill={fired ? 'currentColor' : 'none'}
            stroke="currentColor"
            strokeWidth="1.8"
          >
            <path d="M12 2C21 9 23 21 12 22Q2 21 5 11Q12 18 12 2Z" />
          </svg>{' '}
          {item.fire_count ?? 0}
        </button>
        <button
          className="min-h-11"
          aria-label={`Открыть комментарии, ${item.comment_count}`}
          onClick={() => workout(item.id, true)}
        >
          <svg
            aria-hidden
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.7"
          >
            <path d="M4 17A10 10 0 1 1 9 21L2 22Z" />
          </svg>
          <span>{item.comment_count}</span>
        </button>
        <button
          className="ml-auto min-h-11 font-semibold text-primary"
          onClick={() => workout(item.id)}
        >
          Подробнее
        </button>
      </div>
      {actions && <div className="px-4 pb-2">{actions}</div>}
      {failed && <p role="alert">Не удалось изменить отметку.</p>}
      <div className="px-4 pb-2 text-sm">
        {latest && (
          <div className="flex items-baseline gap-2">
            <p className="flex-1 line-clamp-2">
              <button className="font-bold" onClick={() => open(latest.user.id)}>
                {latest.user.display_name}
              </button>{' '}
              <span>{latest.text}</span>
            </p>
            {item.comments_enabled !== false && (
              <button
                className="py-2 text-xs text-[var(--aqua)]"
                disabled={busy}
                onClick={() => {
                  setText(`@${latest.user.nickname || latest.user.display_name} `);
                  input.current?.focus();
                }}
              >
                Ответить
              </button>
            )}
          </div>
        )}
        {item.comments_enabled !== false && (
          <form
            className="flex items-center"
            onSubmit={(e) => {
              e.preventDefault();
              void send();
            }}
          >
            <input
              ref={input}
              disabled={busy}
              maxLength={1000}
              className="min-w-0 flex-1 bg-transparent py-3"
              aria-label={`Комментарий к тренировке ${item.owner.display_name}`}
              placeholder="Написать комментарий…"
              value={text}
              onChange={(e) => setText(e.target.value)}
            />
            {text.trim() && (
              <button
                aria-label="Отправить ответ"
                title="Отправить ответ"
                disabled={busy}
                className="w-11 h-11 text-xl text-[var(--aqua)]"
              >
                ➤
              </button>
            )}
          </form>
        )}
        {error && <p role="alert">Не удалось отправить. Попробуйте ещё раз.</p>}
      </div>
    </article>
  );
}
function setLabel({
  actual_reps: r,
  actual_weight: w,
  actual_time: t,
}: WorkoutDetail['sets'][number]) {
  return (
    [
      r != null
        ? w != null
          ? `${r} × ${w} кг`
          : `${r} повт.`
        : w != null
          ? `${w} кг`
          : null,
      t != null ? `${t} сек` : null,
    ]
      .filter(Boolean)
      .join(' · ') || '—'
  );
}
export function WorkoutDialog({
  id,
  discussion,
  open,
  close,
  update,
}: {
  id: number;
  discussion?: boolean;
  open: Open;
  close: () => void;
  update: ReturnType<typeof useFeed>['update'];
}) {
  const { token, user } = useAuth();
  const [editing, setEditing] = useState<SocialComment | null>(null);
  const path = `/api/social/workouts/${id}/`;
  const { data, error } = useSWR<WorkoutDetail>(path, (url: string) =>
    apiFetch(url, { token }),
  );
  const comments = useList<SocialComment>(data ? path + 'comments/' : null);
  const heading = useRef<HTMLHeadingElement>(null);
  const ready = !!comments.data;
  useEffect(() => {
    if (ready && discussion) {
      heading.current?.focus();
      heading.current?.scrollIntoView?.({ block: 'start' });
    }
  }, [ready, discussion]);
  const reply = useRef<HTMLTextAreaElement>(null);
  const [draft, setDraft] = useState('');
  const [failure, setFailure] = useState('');
  const [saving, setSaving] = useState(false);
  async function change(remove?: number) {
    const target = remove ? null : editing;
    const text = (target?.text ?? draft).trim();
    if (!remove && !text) return;
    setSaving(true);
    setFailure('');
    try {
      const result = remove
        ? await apiFetch<void>(`/api/social/comments/${remove}/`, {
            token,
            method: 'DELETE',
          })
        : await apiFetch<SocialComment>(
            target ? `/api/social/comments/${target.id}/` : path + 'comments/',
            {
              token,
              method: target ? 'PATCH' : 'POST',
              body: JSON.stringify({ text }),
            },
          );
      await comments.mutate(
        (current) =>
          current && {
            ...current,
            results: result
              ? target
                ? current.results.map((c) => (c.id === target.id ? result : c))
                : [...current.results, result]
              : current.results.filter((c) => c.id !== remove),
          },
        false,
      );
      if (target) {
        setEditing(null);
        await update(id, (row) =>
          row.latest_comment?.id === target.id && result
            ? { latest_comment: result }
            : {},
        );
        return;
      }
      if (remove === editing?.id) setEditing(null);
      if (!remove) setDraft('');
      await update(id, (row) => ({
        latest_comment:
          result || (row.latest_comment?.id === remove ? null : row.latest_comment),
        comment_count: Math.max(0, row.comment_count + (remove ? -1 : 1)),
      }));
    } catch {
      setFailure(
        remove
          ? 'Не удалось удалить комментарий.'
          : 'Не удалось отправить. Попробуйте ещё раз.',
      );
    } finally {
      setSaving(false);
    }
  }
  return (
    <Modal
      open
      onClose={close}
      title={data ? `Тренировка ${data.owner.display_name}` : 'Тренировка'}
      className="max-w-xl"
    >
      <div className="space-y-4 [overflow-wrap:anywhere]">
        {error ? (
          <p role="alert">Тренировка недоступна.</p>
        ) : !data ? (
          <p>Загрузка…</p>
        ) : (
          <>
            <Person person={data.owner} open={open} caption={dateLabel(data.date)} />
            <Summary item={data} />
            {data.widget?.rows.length ? (
              <Breakdown
                item={data}
                widget={data.widget}
                own={user?.id === data.owner.id}
              />
            ) : (
              <SetList data={data} />
            )}
            <h3 ref={heading} tabIndex={-1} className="font-semibold">
              Комментарии
            </h3>
            {comments.items.map((c) => (
              <div key={c.id} className="border-t pt-2">
                <Person person={c.user} open={open} caption={dateLabel(c.created_at)} />
                <p className="whitespace-pre-wrap">{c.text}</p>
                {data.comments_enabled !== false && user?.id === c.user.id && (
                  <button
                    className="min-h-11 mr-4 text-sm text-primary"
                    disabled={saving}
                    onClick={() => setEditing(c)}
                  >
                    Изменить
                  </button>
                )}
                {data.comments_enabled !== false && (
                  <button
                    className="min-h-11 mr-4 text-sm text-primary"
                    disabled={saving}
                    onClick={() => {
                      setEditing(null);
                      setDraft(`@${c.user.nickname || c.user.display_name} `);
                      reply.current?.focus();
                    }}
                  >
                    Ответить
                  </button>
                )}
                {c.can_delete && (
                  <button
                    className="min-h-11 text-sm text-red-500"
                    disabled={saving}
                    aria-label={`Удалить комментарий ${c.text}`}
                    onClick={() => change(c.id)}
                  >
                    Удалить
                  </button>
                )}
              </div>
            ))}
            {comments.controls}
            {failure && <p role="alert">{failure}</p>}
            {data.comments_enabled === false ? (
              <p className={muted}>Комментарии отключены</p>
            ) : (
              <>
                <textarea
                  ref={reply}
                  className="form-field w-full"
                  disabled={saving}
                  maxLength={1000}
                  aria-label={editing ? 'Изменить комментарий' : 'Новый комментарий'}
                  placeholder="Напишите комментарий"
                  value={editing?.text ?? draft}
                  onChange={(e) =>
                    editing
                      ? setEditing({ ...editing, text: e.target.value })
                      : setDraft(e.target.value)
                  }
                />

                <Button
                  disabled={!comments.data || !(editing?.text ?? draft).trim() || saving}
                  aria-label={editing ? 'Сохранить комментарий' : 'Добавить комментарий'}
                  onClick={() => change()}
                >
                  {editing ? 'Сохранить комментарий' : 'Отправить'}
                </Button>
                {editing && (
                  <Button
                    disabled={saving}
                    variant="ghost"
                    onClick={() => setEditing(null)}
                  >
                    Отмена
                  </Button>
                )}
              </>
            )}
          </>
        )}
      </div>
    </Modal>
  );
}
export function SetList({ data }: { data: WorkoutDetail }) {
  return (
    <>
      {data.sets.map((set, index) => (
        <div key={set.id}>
          {(!index || set.exercise_name !== data.sets[index - 1].exercise_name) && (
            <h3 className="font-semibold">{set.exercise_name || 'Упражнение'}</h3>
          )}
          <p className={muted}>
            Подход {set.set_index} ·{' '}
            {setLabel(
              data.show_weights === false ? { ...set, actual_weight: null } : set,
            )}
          </p>
        </div>
      ))}
    </>
  );
}
