import { useEffect, useState } from 'react';
import { useSWRConfig } from 'swr';
import { useAuth } from '@/state/AuthContext';
import { Button } from '@/components/ui/Button';
import { Input } from '@/components/ui/Input';
import { apiFetch } from '@/lib/api';
import { Person, Tabs, card, muted, useList, type Page } from './common';
import type { Member, Status, FollowRequest } from './types';

export function Follow({ person }: { person: Member }) {
  const { user, token } = useAuth();
  const { mutate } = useSWRConfig();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  if (person.id === user?.id) return null;
  const status = person.follow_status ?? (person.is_following ? 'accepted' : null);
  const label =
    status === 'pending' ? 'Отменить заявку' : status ? 'Отписаться' : 'Подписаться';
  async function toggle() {
    setBusy(true);
    setError(false);
    try {
      const response = await apiFetch<{ status: Status }>(
        `/api/social/users/${person.id}/follow/`,
        { token, method: status ? 'DELETE' : 'POST' },
      );
      const next = status ? null : response.status;
      const patch = { follow_status: next, is_following: next === 'accepted' };
      await mutate<Page<Member>>(
        (key) =>
          typeof key === 'string' &&
          /^\/api\/social\/(users\/\?|followers\/|following\/)/.test(key),
        (data?: Page<Member>) =>
          data && {
            ...data,
            results: data.results.map((row) =>
              row.id === person.id ? { ...row, ...patch } : row,
            ),
          },
        { revalidate: false },
      );
      if (!next)
        await mutate<Page<Member>>(
          '/api/social/following/',
          (data?: Page<Member>) =>
            data && {
              ...data,
              results: data.results.filter((row) => row.id !== person.id),
            },
          false,
        );
      void mutate(`/api/social/profile/${person.id}/`);
      void mutate(`/api/social/profile/${user?.id}/`);
      void mutate('/api/social/feed/');
    } catch {
      setError(true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <div>
      {status === 'pending' && <p className={muted}>Заявка отправлена</p>}
      <Button
        variant={status ? 'secondary' : 'primary'}
        loading={busy}
        onClick={toggle}
        aria-label={`${label}${status === 'accepted' ? ' от' : !status ? ' на' : ''} ${person.display_name}`}
      >
        {label}
      </Button>
      {error && <p role="alert">Не удалось изменить подписку.</p>}
    </div>
  );
}
type Open = { open: (id: number) => void };
function Requests({ open }: Open) {
  const list = useList<FollowRequest>('/api/social/follow-requests/');
  const { token, user } = useAuth();
  const { mutate } = useSWRConfig();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  async function answer(id: number, action: 'accept' | 'reject') {
    setBusy(true);
    setError(false);
    try {
      await apiFetch(`/api/social/follow-requests/${id}/${action}/`, {
        token,
        method: 'POST',
      });
      await list.mutate(
        (data) =>
          data && { ...data, results: data.results.filter((row) => row.id !== id) },
        false,
      );
      void mutate(`/api/social/profile/${user?.id}/`);
      void mutate('/api/social/followers/');
    } catch {
      setError(true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <>
      {list.items.map(({ id, user: person }) => (
        <div key={id} className={card}>
          <Person person={person} open={open} />
          <div className="mt-3 flex flex-wrap gap-2">
            {(['accept', 'reject'] as const).map((action) => {
              const label = action === 'accept' ? 'Принять' : 'Отклонить';
              return (
                <Button
                  key={action}
                  disabled={busy}
                  variant={action === 'accept' ? 'primary' : 'secondary'}
                  aria-label={`${label} заявку ${person.display_name}`}
                  onClick={() => answer(id, action)}
                >
                  {label}
                </Button>
              );
            })}
          </div>
        </div>
      ))}
      {error && <p role="alert">Не удалось ответить на заявку.</p>}
      {list.data && !list.items.length && <p>Нет новых заявок.</p>}
      {list.controls}
    </>
  );
}
const groups = {
  search: 'Поиск',
  followers: 'Подписчики',
  following: 'Подписки',
  requests: 'Заявки',
};
function People({ path, empty, open }: Open & { path: string; empty: string }) {
  const list = useList<Member>(path);
  return (
    <>
      {list.items.map((person) => (
        <div
          key={person.id}
          className={card + ' flex flex-wrap items-center justify-between gap-3'}
        >
          <div className="min-w-0 flex-auto">
            <Person
              person={person}
              open={open}
              caption={[
                person.nickname && '@' + person.nickname,
                person.follows_me && 'Подписан на вас',
              ]
                .filter(Boolean)
                .join(' · ')}
            />
          </div>
          <Follow person={person} />
        </div>
      ))}
      {list.data && !list.items.length && <p>{empty}</p>}
      {list.controls}
    </>
  );
}
export function Friends({ open }: Open) {
  const [tab, setTab] = useState<keyof typeof groups>('search');
  const [raw, setRaw] = useState('');
  const [query, setQuery] = useState('');
  const text = raw.trim().replace(/^@/, '');
  useEffect(() => {
    const timer = setTimeout(() => setQuery(text), 300);
    return () => clearTimeout(timer);
  }, [text]);
  return (
    <section className="space-y-3">
      <Tabs name="Друзья" active={tab} options={groups} select={setTab} />
      {tab === 'requests' ? (
        <Requests open={open} />
      ) : tab === 'search' ? (
        <>
          <Input
            type="search"
            aria-label="Поиск людей"
            placeholder="Публичное имя или никнейм"
            value={raw}
            onChange={(e) => setRaw(e.target.value)}
          />
          {text.length < 3 ? (
            <p className={muted}>Введите не менее 3 символов.</p>
          ) : query === text ? (
            <People
              key={text}
              open={open}
              path={`/api/social/users/?q=${encodeURIComponent(text)}`}
              empty="Никого не нашли. Проверьте имя или никнейм."
            />
          ) : (
            <p>Ищем…</p>
          )}
        </>
      ) : (
        <People
          key={tab}
          open={open}
          path={`/api/social/${tab}/`}
          empty={
            tab === 'followers'
              ? 'Пока нет подписчиков.'
              : 'Вы пока ни на кого не подписаны.'
          }
        />
      )}
    </section>
  );
}
