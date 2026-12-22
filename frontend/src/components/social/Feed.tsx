import { useState } from 'react';
import useSWR from 'swr';
import { useAuth } from '@/state/AuthContext';
import { apiFetch } from '@/lib/api';
import { Button } from '@/components/ui/Button';
import { Modal } from '@/components/ui/Modal';
import { Person, card, muted, count, dateLabel, useList } from './common';
import type { FeedItem, WorkoutDetail, SocialComment } from './types';

export function Summary({ item,compact=false }: { item: FeedItem; compact?:boolean }) {
  return (
    <div className="space-y-3 text-left">
      <p className="font-semibold">
        {[item.program_name, item.day_name].filter(Boolean).join(' · ') || 'Тренировка'}
      </p>
      {item.caption && <p className={'text-sm whitespace-pre-wrap '+(compact?'line-clamp-3':'')}>{item.caption}</p>}
      <div className="grid grid-cols-2 gap-2 rounded-2xl bg-slate-50 p-3 text-sm dark:bg-slate-800">
        <span>
          {count(item.exercise_count, 'упражнение', 'упражнения', 'упражнений')}
        </span>
        <span>{count(item.set_count, 'подход', 'подхода', 'подходов')}</span>
        {item.tonnage!=null && <strong>{item.tonnage.toLocaleString('ru-RU')} кг</strong>}{item.duration_minutes!=null && <span>{item.duration_minutes} мин</span>}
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
export function useFeed() {
  const feed = useList<FeedItem>('/api/social/feed/');
  function update(id: number, change: (row: FeedItem) => Partial<FeedItem>) {
    return feed.mutate(
      (data) =>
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
  open,
  workout,
  update,
}: {
  item: FeedItem;
  open: Open;
  workout: Open;
  update: ReturnType<typeof useFeed>['update'];
}) {
  const { token, user } = useAuth();
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const liked = item.liked_by_me;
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
    <article className={card}>
      <Person person={item.owner} open={open} caption={dateLabel(item.date)} />
      <button
        className="my-3 block w-full"
        aria-label={`Открыть тренировку ${item.owner.display_name}`}
        onClick={() => workout(item.id)}
      >
        <Summary item={item} compact />
      </button>
      <div className="flex flex-wrap items-center gap-3 border-t border-slate-200 text-sm dark:border-slate-700">
        <button
          className="min-h-11 px-2 aria-pressed:text-rose-500"
          disabled={busy || item.owner.id === user?.id}
          aria-pressed={liked}
          aria-label={liked ? 'Убрать отметку Нравится' : 'Поставить отметку Нравится'}
          onClick={toggle}
        >
          <svg viewBox="0 0 24 24" stroke="currentColor" strokeWidth="1.7" fill={liked?'currentColor':'none'} aria-hidden="true" className={'inline-block w-5 motion-safe:transition-transform '+(liked?'scale-125':'')}><path d="M12 21 3 12C-2 5 7 0 12 6c5-6 14-1 9 6Z"/></svg> {item.like_count}
        </button>
        <button
          className="min-h-11"
          aria-label={`Открыть комментарии, ${item.comment_count}`}
          onClick={() => workout(item.id)}
        >
          Комментарии {item.comment_count}
        </button>
        <button
          className="ml-auto min-h-11 font-semibold text-primary"
          onClick={() => workout(item.id)}
        >
          Подробнее
        </button>
      </div>
      {failed && <p role="alert">Не удалось изменить отметку.</p>}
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
  open,
  close,
  update,
}: {
  id: number;
  open: Open;
  close: () => void;
  update: ReturnType<typeof useFeed>['update'];
}) {
  const { token,user } = useAuth();
 const [editing,setEditing]=useState<SocialComment|null>(null);
  const path = `/api/social/workouts/${id}/`;
  const { data, error } = useSWR<WorkoutDetail>(path, (url: string) =>
    apiFetch(url, { token }),
  );
  const comments = useList<SocialComment>(data ? path + 'comments/' : null);
  const [draft, setDraft] = useState('');
  const [failure, setFailure] = useState('');
  const [saving, setSaving] = useState(false);
  async function change(remove?: number) {
 const target=remove?null:editing;
 const text=(target?.text??draft).trim();
    if (!remove && !text) return;
    setSaving(true);
    setFailure('');
    try {
      const result = remove
        ? await apiFetch<void>(`/api/social/comments/${remove}/`, {
            token,
            method: 'DELETE',
          })
        : await apiFetch<SocialComment>(target?`/api/social/comments/${target.id}/`:path + 'comments/', {
            token,
            method: target?'PATCH':'POST',
            body: JSON.stringify({ text }),
          });
      await comments.mutate(
        (current) =>
          current && {
            ...current,
            results: result
              ? target?current.results.map(c=>c.id===target.id?result:c):[...current.results, result]
              : current.results.filter((c) => c.id !== remove),
          },
        false,
      );
      if(target){setEditing(null);return;} if(remove===editing?.id)setEditing(null); if (!remove) setDraft('');
      await update(id, (row) => ({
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
            <SetList data={data}/><h3 className="font-semibold">Комментарии</h3>
            {comments.items.map((c) => (
              <div key={c.id} className="border-t pt-2">
                <Person person={c.user} open={open} caption={dateLabel(c.created_at)} />
                <p className="whitespace-pre-wrap">{c.text}</p>
                {data.comments_enabled!==false && user?.id===c.user.id && <button className="min-h-11 mr-4 text-sm text-primary" disabled={saving} onClick={()=>setEditing(c)}>Изменить</button>}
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
            {comments.controls}{failure && <p role="alert">{failure}</p>}
 {data.comments_enabled===false?<p className={muted}>Комментарии отключены</p>:<>
            <textarea
              className="form-field w-full"
              disabled={saving}
              maxLength={1000} aria-label={editing?"Изменить комментарий":"Новый комментарий"}
              placeholder="Напишите комментарий"
              value={editing?.text??draft}
              onChange={(e) => editing?setEditing({...editing,text:e.target.value}):setDraft(e.target.value)}
            />

            <Button
              disabled={!comments.data || !(editing?.text??draft).trim() || saving}
              aria-label={editing?"Сохранить комментарий":"Добавить комментарий"}
              onClick={() => change()}
            >
              {editing?'Сохранить комментарий':'Отправить'}
            </Button>{editing&&<Button disabled={saving} variant="ghost" onClick={()=>setEditing(null)}>Отмена</Button>}</>}
          </>
        )}
      </div>
    </Modal>
  );
}
export function SetList({data}:{data:WorkoutDetail}){return <>{data.sets.map((set, index) => (
              <div key={set.id}>
                {(!index || set.exercise_name !== data.sets[index - 1].exercise_name) && (
                  <h3 className="font-semibold">{set.exercise_name || 'Упражнение'}</h3>
                )}
                <p className={muted}>
                  Подход {set.set_index} · {setLabel(set)}
                </p>
              </div>
            ))}
            </>}
