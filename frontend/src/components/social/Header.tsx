import { useState } from 'react';
import { useAuth } from '@/state/AuthContext';
import { apiFetch } from '@/lib/api';
import { Modal } from '@/components/ui/Modal';
import { Button } from '@/components/ui/Button';
import { count, useList, dateLabel, muted } from './common';
import { SocialAvatar } from './SocialAvatar';
import { useMotivation, useMotivationWrite } from './motivation';
import type { Notice } from './types';
export function Header({
  open,
  workout,
  accepted,
}: {
  open: (id: number) => void;
  workout: (id: number) => void;
  accepted: (id: number) => void;
}) {
  const { user, token } = useAuth();
  const list = useList<Notice>('/api/social/notifications/');
  const { invites } = useMotivation();
  const write = useMotivationWrite();
  const [inviteError, setInviteError] = useState(false);
  const unread = (list.data?.unread_count ?? 0) + invites.length;
  async function respond(id: number, accept: boolean) {
    setBusy(true);
    setInviteError(false);
    try {
      await write(`challenges/${id}/respond`, { accept });
      if (accept) {
        setShow(false);
        accepted(id);
      }
    } catch {
      setInviteError(true);
    } finally {
      setBusy(false);
    }
  }
  const [show, setShow] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  async function mark(id?: number) {
    setBusy(true);
    setError(false);
    try {
      const result = await apiFetch<{ unread_count: number }>(
        '/api/social/notifications/read/',
        {
          token,
          method: 'POST',
          body: JSON.stringify(id ? { ids: [id] } : { all: true }),
        },
      );
      await list.mutate(
        (data) =>
          data && {
            ...data,
            unread_count: result.unread_count,
            results: data.results.map((n) =>
              !id || id === n.id ? { ...n, is_read: true } : n,
            ),
          },
        false,
      );
    } catch {
      setError(true);
    } finally {
      setBusy(false);
    }
  }
  function visit(n: Notice) {
    if (!n.is_read) void mark(n.id);
    if (n.workout_day_id) workout(n.workout_day_id);
    else if (n.actor) open(n.actor.id);
  }
  if (!user) return null;
  return (
    <header className="flex items-center gap-2">
      <h1 className="mr-auto text-xl font-bold sm:text-2xl">Сообщество</h1>
      <button
        title="Уведомления"
        aria-label={unread ? `Уведомления (${unread})` : 'Уведомления'}
        className="relative grid h-11 w-11 place-items-center rounded-full bg-white shadow-sm dark:bg-slate-900"
        onClick={() => setShow(true)}
      >
        <svg
          aria-hidden="true"
          viewBox="0 0 24 24"
          width="24"
          height="24"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.7"
          strokeLinecap="round"
        >
          <path d="M5 10a7 7 0 0 1 14 0c0 4 2 5 2 7H3c0-2 2-3 2-7M10 20q2 3 4 0" />
        </svg>
        {unread > 0 && (
          <span className="absolute -right-1 -top-1 rounded-full bg-rose-600 px-1.5 text-xs font-semibold text-white">
            {unread}
          </span>
        )}
      </button>
      <button
        className="h-11 w-11"
        title="Мой профиль"
        aria-label="Мой профиль"
        onClick={() => open(user.id)}
      >
        <SocialAvatar
          displayName={user.display_name || user.first_name || 'Я'}
          avatarUrl={user.avatar_url}
        />
      </button>
      <Modal
        open={show}
        onClose={() => setShow(false)}
        title="Уведомления"
        className="max-w-lg"
      >
        {inviteError && <p role="alert">Не удалось ответить на приглашение.</p>}
        {invites.map((game) => (
          <article key={game.id} className="motivation mc-card">
            <h3>
              Приглашение в {game.kind === 'team' ? 'команду' : 'соревнование'} «{game.title}»
            </h3>
            <p>
              Цель — {count(game.goal, 'тренировка', 'тренировки', 'тренировок')} за 7 дней{' '}
              {game.kind === 'team' ? 'на всех' : 'на человека'}. Участники увидят ваш счёт, но
              не содержание тренировок.
            </p>
            <button
              className="mc-primary"
              disabled={busy}
              onClick={() => respond(game.id, true)}
            >
              Принять
            </button>
            <button disabled={busy} onClick={() => respond(game.id, false)}>
              Отклонить
            </button>
          </article>
        ))}
        {(list.data?.unread_count ?? 0) > 0 && (
          <Button
            variant="secondary"
            disabled={busy}
            onClick={() => mark()}
            aria-label="Отметить все уведомления прочитанными"
          >
            Прочитать все
          </Button>
        )}
        {error && <p role="alert">Не удалось отметить прочитанным.</p>}
        {!invites.length && list.data && !list.items.length && <p>Пока нет уведомлений.</p>}
        {list.items.map((n) => (
          <button
            key={n.id}
            disabled={busy}
            className="flex w-full items-center gap-3 border-b py-3 text-left"
            onClick={() => visit(n)}
          >
            {n.actor && (
              <SocialAvatar
                displayName={n.actor.display_name}
                avatarUrl={n.actor.avatar_url}
              />
            )}
            <span className="min-w-0 flex-1 [overflow-wrap:anywhere]">
              <strong className="block">{n.actor?.display_name}</strong>
              <span className={n.is_read ? '' : 'font-semibold'}>
                {n.kind === 'like' && n.count > 1
                  ? count(n.count, 'отметка', 'отметки', 'отметок') + ' «Нравится»'
                  : n.message}
              </span>
              <span className={'block ' + muted}>{dateLabel(n.created_at)}</span>
            </span>
            {!n.is_read && (
              <span aria-label="Не прочитано" className="h-2 w-2 rounded-full bg-primary" />
            )}
          </button>
        ))}
        {list.controls}
      </Modal>
    </header>
  );
}
