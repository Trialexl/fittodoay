import { Invite } from './Invite';
import { useEffect, useState } from 'react';
import { useSWRConfig } from 'swr';
import { useAuth } from '@/state/AuthContext';
import { Button } from '@/components/ui/Button';
import { Input } from '@/components/ui/Input';
import { apiFetch } from '@/lib/api';
import { usePrivacy, Person, Tabs, card, muted, useList, type Page } from './common';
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
      void mutate(`/api/social/profile/${person.id}/workouts/`, undefined, {
        revalidate: true,
      });
      void mutate(`/api/social/profile/${user?.id}/`);
      void mutate('/api/social/privacy/');
      void mutate('/api/social/friends/');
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
        (data) => data && { ...data, results: data.results.filter((row) => row.id !== id) },
        false,
      );
      void mutate(`/api/social/profile/${user?.id}/`);
      void mutate('/api/social/privacy/');
      void mutate('/api/social/friends/');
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
  friends: 'Взаимные',
  followers: 'Подписчики',
  following: 'Подписки',
  requests: 'Заявки',
};
export function RelationshipAction({
  person,
  done,
  action,
}: {
  person: Member;
  done: () => void;
  action: 'block' | 'unblock' | 'remove';
}) {
  const { token, user } = useAuth();
  const { mutate } = useSWRConfig();
  const [confirm, setConfirm] = useState(false);
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const remove = action === 'remove';
  const block = action === 'block';
  const label = remove ? 'Удалить из подписчиков' : block ? 'Заблокировать' : 'Разблокировать';
  async function submit() {
    setBusy(true);
    setFailed(false);
    try {
      await apiFetch(
        remove
          ? `/api/social/followers/${person.id}/`
          : `/api/social/users/${person.id}/block/`,
        { token, method: block ? 'POST' : 'DELETE' },
      );
      if (remove) {
        done();
        void mutate(
          (key) =>
            typeof key === 'string' &&
            /^\/api\/social\/(friends|profile|privacy|following|users)\//.test(key) &&
            key !== `/api/social/profile/${user?.id}/`,
          undefined,
          { revalidate: true },
        );
      } else {
        done();
        void mutate(
          (key) =>
            typeof key === 'string' &&
            key.startsWith('/api/social/') &&
            !key.startsWith('/api/social/motivation/') &&
            !key.startsWith('/api/social/privacy/') &&
            key !== `/api/social/profile/${user?.id}/`,
          undefined,
          { revalidate: true },
        );
        void mutate('/api/social/privacy/');
        void mutate(
          (key) =>
            Array.isArray(key) &&
            typeof key[0] === 'string' &&
            key[0].startsWith('/api/social/motivation/'),
          undefined,
          { revalidate: true },
        );
      }
    } catch {
      setFailed(true);
    } finally {
      setBusy(false);
    }
  }
  return confirm ? (
    <div className="w-full space-y-2">
      <p>
        {label}: {person.display_name}?
      </p>
      {!remove && (
        <p className={muted}>
          {block
            ? 'Обе подписки и заявки будут удалены. Вы не увидите друг друга.'
            : 'Подписки не восстановятся.'}
        </p>
      )}
      {failed && <p role="alert">Не удалось изменить список.</p>}
      <Button loading={busy} onClick={submit}>
        Подтвердить
      </Button>
      <Button disabled={busy} variant="ghost" onClick={() => setConfirm(false)}>
        Отмена
      </Button>
    </div>
  ) : (
    <Button variant="ghost" onClick={() => setConfirm(true)}>
      {label}
    </Button>
  );
}
function People({ path, empty, open }: Open & { path: string; empty: string }) {
  const list = useList<Member>(path);
  return (
    <>
      {list.items.map((person) => (
        <div key={person.id} className="person-row">
          <div className="min-w-0 flex-auto">
            <Person
              person={person}
              open={open}
              caption={[
                person.nickname && '@' + person.nickname,
                person.follows_me &&
                  (person.is_following ? 'Взаимная подписка' : 'Подписан на вас'),
              ]
                .filter(Boolean)
                .join(' · ')}
            />
          </div>
          <Follow person={person} />
          {path === '/api/social/followers/' && (
            <RelationshipAction
              action="remove"
              person={person}
              done={() =>
                void list.mutate(
                  (d) =>
                    d && {
                      ...d,
                      results: d.results.filter((row) => row.id !== person.id),
                    },
                  false,
                )
              }
            />
          )}
        </div>
      ))}
      {list.data && !list.items.length && <p>{empty}</p>}
      {list.controls}
    </>
  );
}
export function Friends({ open }: Open) {
  const [tab, setTab] = useState<keyof typeof groups>('friends');
  const { data } = usePrivacy();
  const options = { ...groups };
  for (const key of Object.keys(groups) as (keyof typeof groups)[]) {
    const total = data?.[`${key}_count`];
    if (total && total > 0) options[key] += ` · ${total}`;
  }
  const [raw, setRaw] = useState('');
  const [query, setQuery] = useState('');
  const text = raw.trim().replace(/^@/, '');
  useEffect(() => {
    const timer = setTimeout(() => setQuery(text), 300);
    return () => clearTimeout(timer);
  }, [text]);
  return (
    <section className="space-y-3">
      <div className="people-search">
        <div>
          <Input
            type="search"
            aria-label="Поиск людей"
            placeholder="Имя или никнейм"
            value={raw}
            onChange={(e) => setRaw(e.target.value)}
          />
        </div>
        <Invite />
      </div>
      {text ? (
        <>
          <Button variant="ghost" onClick={() => setRaw('')}>
            Закрыть поиск
          </Button>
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
        <>
          <Tabs name="Друзья" active={tab} options={options} select={setTab} />
          {tab === 'requests' ? (
            <Requests open={open} />
          ) : (
            <People
              key={tab}
              open={open}
              path={`/api/social/${tab}/`}
              empty={
                tab === 'friends'
                  ? 'Друзья — это взаимные подписки. Найдите человека по имени или пригласите его по ссылке.'
                  : tab === 'followers'
                    ? 'Пока нет подписчиков.'
                    : 'Вы пока ни на кого не подписаны.'
              }
            />
          )}
        </>
      )}
    </section>
  );
}
export function Blacklist() {
  const [show, setShow] = useState(false);
  const list = useList<Member>(show ? '/api/social/blocked/' : null);
  return (
    <div className="space-y-2">
      <Button variant="secondary" aria-expanded={show} onClick={() => setShow(!show)}>
        Чёрный список
      </Button>
      {show && (
        <>
          {list.items.map((person) => (
            <div key={person.id} className="flex flex-wrap gap-2 items-center justify-between">
              <strong>{person.display_name}</strong>
              <RelationshipAction
                person={person}
                action="unblock"
                done={() => setShow(true)}
              />
            </div>
          ))}
          {list.data && !list.items.length && <p>Чёрный список пуст.</p>}
          {list.controls}
        </>
      )}
    </div>
  );
}
