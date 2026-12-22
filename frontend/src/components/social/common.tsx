import useSWR from 'swr';
import { useState } from 'react';
import { apiFetch } from '@/lib/api';
import { Button } from '@/components/ui/Button';
import { useAuth } from '@/state/AuthContext';
import { SocialAvatar } from './SocialAvatar';
import type { SocialOwner,Privacy } from './types';

export function usePrivacy(){const {token}=useAuth();return useSWR<Privacy>('/api/social/privacy/',(url:string)=>apiFetch(url,{token}))}
export const card =
  'rounded-3xl border border-slate-200 bg-white p-4 shadow-sm dark:border-slate-700 dark:bg-slate-900';
export const muted = 'text-sm text-slate-500 dark:text-slate-400';
export function dateLabel(iso: string, now = new Date()) {
  const day = new Date(iso.length === 10 ? iso + 'T12:00:00' : iso);
  if (day.toDateString() === now.toDateString()) return 'Сегодня';
  const yesterday = new Date(now);
  yesterday.setDate(now.getDate() - 1);
  if (day.toDateString() === yesterday.toDateString()) return 'Вчера';
  return day.toLocaleDateString('ru-RU', {
    day: 'numeric',
    month: 'long',
    year: 'numeric',
  });
}
const plural = new Intl.PluralRules('ru');
export function count(n: number, one: string, few: string, many: string) {
  const form = plural.select(n);
  return `${n} ${form === 'one' ? one : form === 'few' ? few : many}`;
}
export function Person({
  person,
  open,
  caption,
}: {
  person: SocialOwner;
  open: (id: number) => void;
  caption?: string;
}) {
  return (
    <button
      className="flex min-h-11 min-w-0 flex-1 items-center gap-3 text-left"
      aria-label={`Профиль: ${person.display_name}`}
      onClick={() => open(person.id)}
    >
      <SocialAvatar displayName={person.display_name} avatarUrl={person.avatar_url} />
      <span className="min-w-0">
        <strong className="block break-words">{person.display_name}</strong>
        {caption && <span className={muted}>{caption}</span>}
      </span>
    </button>
  );
}
export type Page<T> = { results: T[]; next?: string | null; unread_count?: number };
export function useList<T extends { id: number }>(path: string | null) {
  const { token } = useAuth();
  const query = useSWR<Page<T>>(path, (url: string) => apiFetch(url, { token }), {
    revalidateOnFocus: false,
  });
  const { data, error, mutate } = query;
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  async function more() {
    if (!data?.next || !path) return;
    setBusy(true);
    setFailed(false);
    try {
      // Follow only the cursor query, never forward credentials to a pagination host.
      const url = new URL(data.next, window.location.origin);
      const next = await apiFetch<Page<T>>(path.split('?')[0] + url.search, { token });
      await mutate(
        (current) =>
          current?.next === data.next && current
            ? {
                ...current,
                next: next.next,
                results: Array.from(
                  new Map(
                    [...current.results, ...next.results].map((row) => [row.id, row]),
                  ).values(),
                ),
              }
            : current,
        false,
      );
    } catch {
      setFailed(true);
    } finally {
      setBusy(false);
    }
  }
  const controls = (
    <div className="col-span-full text-center">
      {error ? (
        <Button variant="secondary" onClick={() => void mutate()}>
          Не удалось загрузить. Повторить
        </Button>
      ) : !data && path ? (
        <p role="status">Загрузка…</p>
      ) : data?.next ? (
        <Button variant="secondary" loading={busy} onClick={more}>
          {failed ? 'Повторить загрузку' : 'Показать ещё'}
        </Button>
      ) : null}
    </div>
  );
  return { ...query, items: data?.results ?? [], controls };
}
export function Tabs<T extends string>({
  name,
  options,
  active,
  select,
}: {
  name: string;
  options: Record<T, string>;
  active: T;
  select: (id: T) => void;
}) {
  return (
    <div
      role="tablist"
      aria-label={name}
      className="flex flex-wrap gap-1 rounded-2xl bg-slate-100 p-1 dark:bg-slate-800"
    >
      {(Object.keys(options) as T[]).map((id) => (
        <button
          key={id}
          role="tab"
          aria-selected={id === active}
          onClick={() => select(id)}
          className="min-h-11 flex-1 rounded-xl px-2 text-sm font-semibold aria-selected:bg-primary aria-selected:text-white"
        >
          {options[id]}
        </button>
      ))}
    </div>
  );
}