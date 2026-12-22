import Link from 'next/link';
import { useEffect, useState } from 'react';
import { useAuth } from '@/state/AuthContext';

type Session = {
  date: string;
  label: string;
  mode: 'Отдых' | 'Выполнение' | 'Тренировка';
  until: number | null;
};
const key = (id: number) => `fit:workout-return:${id}`;
// A read-only projection. Checklist owns the actual timers and saved sets.
export function rememberWorkout(id: number, session: Session | null) {
  try {
    if (session)
      sessionStorage.setItem(
        key(id),
        JSON.stringify({ ...session, day: new Date().toDateString() }),
      );
    else sessionStorage.removeItem(key(id));
  } catch {
    /* Storage is optional. */
  }
}
export function WorkoutReturn() {
  const id = useAuth().user?.id;
  const [session, set] = useState<Session>();
  const [now, tick] = useState(Date.now);
  const [bottom, place] = useState(12);
  useEffect(() => {
    if (!id) return;
    try {
      const saved = JSON.parse(sessionStorage.getItem(key(id)) || 'null');
      if (
        saved?.day === new Date().toDateString() &&
        /^\d{4}-\d{2}-\d{2}$/.test(saved.date)
      )
        set(saved);
    } catch {
      /* No stored session. */
    }
  }, [id]);
  useEffect(() => {
    if (!session) return;
    const layout = () => {
      let edge = 12;
      document
        .querySelectorAll('.modern-bottom-nav,.global-music-player')
        .forEach((el) => {
          const rect = el.getBoundingClientRect();
          if (rect.height) edge = Math.max(edge, innerHeight - rect.top + 8);
        });
      place(edge);
    };
    layout();
    window.addEventListener('resize', layout);
    const timer = window.setInterval(() => {
      tick(Date.now());
      layout();
    }, 500);
    return () => {
      clearInterval(timer);
      window.removeEventListener('resize', layout);
    };
  }, [session]);
  if (!session) return null;
  const remaining = Math.max(0, Math.ceil(((session.until ?? 0) - now) / 1000));
  return (
    <Link
      href={`/workout?date=${session.date}`}
      className="workout-return"
      style={{ bottom }}
      aria-label={`Вернуться к тренировке: ${session.label}`}
    >
      <svg
        width="22"
        viewBox="0 0 24 24"
        stroke="currentColor"
        strokeWidth="2"
        aria-hidden
      >
        <path transform="rotate(-45 12 12)" d="M3 9v6M6 5v14M6 12h12M18 5v14M21 9v6" />
      </svg>
      <span className="min-w-0 flex-1">
        <b className="block truncate">{session.label}</b>
        <small>{remaining ? session.mode : 'Тренировка'} · вернуться</small>
      </span>
      {remaining > 0 && (
        <strong>
          {[Math.floor(remaining / 60), remaining % 60]
            .map((n) => String(n).padStart(2, '0'))
            .join(':')}
        </strong>
      )}{' '}
      →
    </Link>
  );
}
