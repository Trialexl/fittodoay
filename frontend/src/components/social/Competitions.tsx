import { useState } from 'react';
import { useAuth } from '@/state/AuthContext';
import { Modal } from '@/components/ui/Modal';
import { SocialAvatar } from './SocialAvatar';
import { ChallengeList, ChallengeDetail } from './Challenges';
import { count } from './common';
import { useMotivation, useMotivationWrite, type Motivation } from './motivation';

function dates(start: string, offset = 0, compact = false) {
  const from = new Date(start + 'T12:00:00');
  from.setDate(from.getDate() - offset * 7);
  const to = new Date(from);
  to.setDate(to.getDate() + 6);
  const fmt = (day: Date) =>
    day.toLocaleDateString('ru-RU', { day: 'numeric', month: compact ? 'short' : 'long' });
  return `${from.getMonth() === to.getMonth() ? from.getDate() : fmt(from)}–${fmt(to)}`;
}
function Board({ rows }: { rows: Motivation['ranking'] }) {
  const { user } = useAuth();
  return (
    <article className="mc-card mc-board">
      {!rows.length && <p>Пока нет участников с планом на эту неделю.</p>}
      {rows.map((row) => (
        <div key={row.id} className={'mc-person ' + (row.id === user?.id ? 'mc-aqua' : '')}>
          <strong className={row.rank === 1 ? 'mc-gold' : ''}>{row.rank}</strong>
          <SocialAvatar displayName={row.name} avatarUrl={row.avatar_url} />
          <div className="min-w-0 flex-1">
            <b>
              {row.name}
              {row.id === user?.id ? ' · вы' : ''}
            </b>
            <small>
              {row.done} из {row.planned} по плану
            </small>
          </div>
          <b>{row.percent}%</b>
        </div>
      ))}
    </article>
  );
}
function Ranking({ current }: { current: Motivation }) {
  const [week, setWeek] = useState<0 | 1>(0);
  const prev = useMotivation(week === 1 ? 1 : null);
  const [confirm, setConfirm] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  const write = useMotivationWrite();
  async function participate(joined: boolean) {
    setBusy(true);
    setError(false);
    try {
      await write('ranking', { joined });
      if (week === 1) await prev.mutate();
      setConfirm(false);
    } catch {
      setError(true);
    } finally {
      setBusy(false);
    }
  }
  const data = week === 0 ? current : prev.data;
  const errorText = error && (
    <p role="alert">Не удалось изменить участие. Попробуйте ещё раз.</p>
  );
  return (
    <>
      <h2>Рейтинг друзей</h2>
      <div className="mc-line my-3">
        {([0, 1] as const).map((w) => (
          <button
            key={w}
            disabled={busy}
            className={week === w ? 'mc-chip' : ''}
            aria-pressed={week === w}
            onClick={() => setWeek(w)}
          >
            {dates(current.week_start, w)}
          </button>
        ))}
      </div>
      {current.joined &&
        (data?.joined ? (
          <Board rows={data.ranking} />
        ) : prev.error ? (
          <button onClick={() => void prev.mutate()}>Повторить загрузку</button>
        ) : (
          <p>Загрузка…</p>
        ))}
      <article className="mc-card">
        <h3>Как считаем места</h3>
        <p>
          Завершённые тренировки делим на план недели. За дополнительные занятия бонусов нет.
          При равном проценте место общее.
        </p>
        <p>Только для участников. Упражнения, веса и закрытые записи не раскрываются.</p>
        <button
          className="mc-chip"
          disabled={busy}
          onClick={() => (current.joined ? void participate(false) : setConfirm(true))}
        >
          {current.joined ? 'Выйти из рейтинга' : 'Участвовать'}
        </button>
        {!confirm && errorText}
      </article>
      <Modal open={confirm} onClose={() => setConfirm(false)} title="Участие в рейтинге">
        <p>
          Участники увидят ваше имя, фото, число выполненных и запланированных тренировок и
          процент. Можно выйти в любой момент.
        </p>
        {errorText}
        <button className="mc-primary" disabled={busy} onClick={() => void participate(true)}>
          Подтвердить
        </button>
      </Modal>
    </>
  );
}
export function Competitions({
  profile,
  create,
  selected,
  select,
}: {
  profile: () => void;
  create: () => void;
  selected: number | null;
  select: (id: number | null) => void;
}) {
  const { data, error, mutate } = useMotivation();
  const [full, setFull] = useState(false);
  if (!data)
    return error ? (
      <button onClick={() => void mutate()}>Не удалось загрузить. Повторить</button>
    ) : (
      <p>Загрузка…</p>
    );
  const game = data.challenges.find((c) => c.id === selected && c.status !== 'invited');
  if (game)
    return (
      <section className="motivation">
        <button className="mc-aqua" onClick={() => select(null)}>
          ← Назад
        </button>
        <ChallengeDetail game={game} />
      </section>
    );
  const { me } = data;
  const percent = me.planned ? Math.min(100, Math.round((me.done / me.planned) * 100)) : 0;
  return (
    <section className="motivation">
      {full ? (
        <>
          <button className="mc-aqua" onClick={() => setFull(false)}>
            ← Назад
          </button>
          <Ranking current={data} />
        </>
      ) : (
        <>
          <article className="mc-card mc-hero">
            <b className="text-[11px] uppercase tracking-widest text-[#42e7de]">
              Моя неделя · {dates(data.week_start, 0, true)}
            </b>
            <div className="mc-line">
              <div>
                <strong className="block text-[38px] leading-tight tracking-tight">
                  {me.done} из {me.planned}
                </strong>
                <small>{me.planned ? 'тренировок по плану' : 'На неделю нет плана'}</small>
              </div>
              <div
                className="mc-ring"
                style={{ background: `conic-gradient(#42e7de ${percent}%,#ffffff24 0)` }}
              >
                <b>{percent}%</b>
              </div>
            </div>
            <div className="mc-line mt-4 border-t border-white/15 pt-2">
              <span className="text-[#ffcf74]">
                <svg
                  aria-hidden="true"
                  className="mr-1 inline"
                  width="20"
                  height="20"
                  viewBox="0 0 24 24"
                  stroke="currentColor"
                  fill="none"
                  strokeWidth="1.7"
                >
                  <path d="M11 2c5 4 9 10 8 14a7 7 0 1 1-13-5c4 5 7 0 5-9Z" />
                </svg>
                {count(me.streak, 'неделя', 'недели', 'недель')} подряд
              </span>
              <button onClick={profile}>
                Награды <span aria-hidden>›</span>
              </button>
            </div>
          </article>
          <div className="mc-line mc-heading">
            <h2>Рейтинг друзей</h2>
            <button className="mc-aqua" onClick={() => setFull(true)}>
              <span>Весь рейтинг</span> ›
            </button>
          </div>
          {data.joined ? (
            <Board rows={data.ranking.slice(0, 3)} />
          ) : (
            <article className="mc-card">
              <p>Участвуйте, чтобы сравнить выполнение плана с друзьями.</p>
              <button className="mc-chip" onClick={() => setFull(true)}>
                Участвовать
              </button>
            </article>
          )}
          <ChallengeList games={data.challenges} create={create} open={select} />
        </>
      )}
    </section>
  );
}
