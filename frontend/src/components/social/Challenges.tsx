import { useState } from 'react';
import { Modal } from '@/components/ui/Modal';
import { SocialAvatar } from './SocialAvatar';
import { count, useList } from './common';
import { type Challenge, useMotivationWrite } from './motivation';
import type { Member } from './types';

type Kind = Challenge['kind'];
const modes = {
  personal: ['Личный', 'Своя цель', 'Личная цель'],
  race: ['Соревновательный', 'Кто первым достигнет цели', 'Кто первым дойдёт до цели'],
  team: ['Командный', 'Одна цель на всех', 'Вклад команды'],
};
function Icon({ kind }: { kind: Kind }) {
  return (
    <span className={'mc-icon ' + (kind === 'race' ? 'mc-gold' : 'mc-aqua')}>
      <svg
        aria-hidden
        width="22"
        height="22"
        viewBox="0 0 24 24"
        stroke="currentColor"
        fill="none"
        strokeWidth="1.7"
        strokeLinejoin="round"
        strokeLinecap="round"
      >
        {kind === 'personal' ? (
          <>
            <circle cx="12" cy="12" r="10" />
            <circle cx="12" cy="12" r="6" />
            <circle cx="12" cy="12" r="2" />
          </>
        ) : kind === 'team' ? (
          <path d="M2 21 9 3l4 7 3-4 6 15Z" />
        ) : (
          <path d="M7 3h10v7a5 5 0 0 1-10 0ZM7 5H2q0 6 5 6M17 5h5q0 6-5 6M12 15v6M7 21h10" />
        )}
      </svg>
    </span>
  );
}
function Summary({ game, detail = false }: { game: Challenge; detail?: boolean }) {
  const { kind, title, members, goal, status } = game;
  const done = members.reduce(
    (n, m) => (kind === 'race' ? Math.max(n, m.done) : n + m.done),
    0,
  );
  return (
    <>
      <span className="mc-line">
        <Icon kind={kind} />
        <span className="min-w-0 flex-1">
          <b className="text-base">{title}</b>
          <small>
            {modes[kind][0]} · {status === 'finished' ? 'Завершён' : '7 дней'}
          </small>
        </span>
        {!detail && (
          <span aria-hidden className="text-xl">
            ›
          </span>
        )}
      </span>
      <span className="mc-bar">
        <span style={{ width: `${Math.min(100, (done / goal) * 100)}%` }} />
      </span>
      <span className="mc-line">
        <small>
          {kind === 'race' ? 'Лидер: ' : ''}
          {done} из {goal} тренировок
        </small>
        <span className="flex -space-x-2">
          {members.slice(0, 4).map((m) => (
            <SocialAvatar
              key={m.id}
              displayName={m.name}
              size="sm"
              className="!h-7 !w-7 !bg-slate-200 !text-slate-800"
            />
          ))}
          {members.length > 4 && <b className="pl-3">+{members.length - 4}</b>}
        </span>
      </span>
    </>
  );
}
export function ChallengeDetail({ game }: { game: Challenge }) {
  return (
    <>
      <article className="mc-card">
        <Summary game={game} detail />
      </article>
      <article className="mc-card">
        <h2>{modes[game.kind][2]}</h2>
        <p>
          {[game.start, game.end]
            .map((d) => new Date(d + 'T12:00:00').toLocaleDateString('ru-RU'))
            .join(' – ')}
        </p>
        {game.members.map((m) => (
          <div key={m.id} className="mc-person">
            <SocialAvatar displayName={m.name} />
            <b className="flex-1">{m.name}</b>
            <b className="mc-aqua">{m.done}</b>
          </div>
        ))}
        {game.pending > 0 && <p>Ожидают ответа: {game.pending}</p>}
        <p>
          {game.kind === 'personal'
            ? 'Результат виден только вам.'
            : 'Участникам видны только счётчики.'}
        </p>
      </article>
    </>
  );
}
export function ChallengeList({
  games,
  open,
  create,
}: {
  games: Challenge[];
  open: (id: number) => void;
  create: () => void;
}) {
  return (
    <>
      <div className="mc-line mc-heading">
        <h2>Мои челленджи</h2>
        <button className="mc-chip" onClick={create}>
          <span aria-hidden>＋ </span>
          <span>Создать</span>
        </button>
      </div>
      {games
        .filter((g) => g.status !== 'invited')
        .map((game) => (
          <button key={game.id} className="mc-card" onClick={() => open(game.id)}>
            <Summary game={game} />
          </button>
        ))}
    </>
  );
}
export function ChallengeCreator({
  close,
  created,
}: {
  close: () => void;
  created: () => void;
}) {
  const [kind, setKind] = useState<Kind | null>(null);
  const [title, setTitle] = useState('');
  const [goal, setGoal] = useState(2);
  const [ids, setIds] = useState<number[]>([]);
  const friends = useList<Member>(kind && kind !== 'personal' ? '/api/social/friends/' : null);
  const write = useMotivationWrite();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  const valid =
    title.trim() &&
    (kind === 'personal' || ids.length > 0) &&
    (kind !== 'team' || goal <= 7 * (ids.length + 1));
  async function save() {
    if (!valid || busy) return;
    setBusy(true);
    setError(false);
    try {
      await write('challenges', { kind, title: title.trim(), goal, friend_ids: ids });
      created();
    } catch {
      setError(true);
      setBusy(false);
    }
  }
  return (
    <div className="motivation">
      <Modal
        open
        title={kind ? `${modes[kind][0]} · 7 дней` : 'Какой челлендж?'}
        onClose={() => !busy && close()}
        className="sm:!max-w-lg"
        footer={
          kind && (
            <button disabled={!valid || busy} className="mc-primary" onClick={save}>
              Создать челлендж
            </button>
          )
        }
      >
        {!kind ? (
          (Object.keys(modes) as Kind[]).map((k) => (
            <button
              key={k}
              className="mc-card mc-line"
              onClick={() => {
                setKind(k);
                setGoal(k === 'team' ? 10 : 2);
              }}
            >
              <Icon kind={k} />
              <span className="flex-1">
                <b>{modes[k][0]}</b>
                <small>{modes[k][1]}</small>
              </span>
            </button>
          ))
        ) : (
          <div className="grid gap-3">
            <button
              className="mc-aqua text-left"
              disabled={busy}
              onClick={() => {
                setKind(null);
                setTitle('');
                setIds([]);
                setError(false);
              }}
            >
              ← Назад
            </button>
            <label>
              Название
              <input
                className="mc-field"
                maxLength={44}
                required
                placeholder="Название челленджа"
                value={title}
                onChange={(e) => setTitle(e.target.value)}
              />
            </label>
            <label>
              Цель · тренировок {kind === 'team' ? 'на всех' : 'на человека'}
              <select
                className="mc-field"
                value={goal}
                onChange={(e) => setGoal(Number(e.target.value))}
              >
                {(kind === 'team' ? [10, 15, 20] : [2, 3, 4, 5]).map((n) => (
                  <option key={n}>{n}</option>
                ))}
              </select>
            </label>
            {kind !== 'personal' && (
              <fieldset>
                <legend>Пригласить · {ids.length} из 20</legend>
                {friends.data && !friends.items.length && (
                  <p>Для приглашения нужны взаимные подписки.</p>
                )}
                {friends.items.map((f) => (
                  <label key={f.id} className="mc-person">
                    <SocialAvatar displayName={f.display_name} avatarUrl={f.avatar_url} />
                    <b className="flex-1">{f.display_name}</b>
                    <input
                      type="checkbox"
                      aria-label={f.display_name}
                      className="h-5 w-5"
                      checked={ids.includes(f.id)}
                      disabled={ids.length >= 20 && !ids.includes(f.id)}
                      onChange={(e) =>
                        setIds(
                          e.target.checked ? [...ids, f.id] : ids.filter((id) => id !== f.id),
                        )
                      }
                    />
                  </label>
                ))}
                {friends.controls}
                {kind === 'team' && goal > 7 * (ids.length + 1) && (
                  <p>
                    Пригласите ещё друзей: на человека можно запланировать до 7 тренировок.
                  </p>
                )}
                <p>Участники увидят ваш счёт, но не содержание тренировок.</p>
              </fieldset>
            )}
            {error && (
              <p role="alert">Не удалось создать челлендж. Проверьте цель и список друзей.</p>
            )}
          </div>
        )}
      </Modal>
    </div>
  );
}
