import { useState } from 'react';
import { Modal } from '@/components/ui/Modal';
import { useMotivation, type Motivation } from './motivation';

const icons: Record<string, string> = {
  'Без пропусков': 'M11 2c5 4 9 10 8 14a7 7 0 1 1-13-5c4 5 7 0 5-9Z',
  'Первая победа': 'M3 6l5 5 4-8 4 8 5-5-3 11H6Z M6 21h12',
  'Личный рекорд': 'M4 7v10M7 5v14M17 5v14M20 7v10M2 12h2M7 12h10M20 12h2',
};
export function Awards() {
  const { data, error, mutate } = useMotivation();
  const [award, setAward] = useState<Motivation['awards'][number] | null>(null);
  if (!data?.awards)
    return error ? <button onClick={() => void mutate()}>Загрузить награды</button> : null;
  return (
    <section className="motivation">
      <div className="mc-line mb-3">
        <h2>Мои достижения</h2>
        <small>
          {data.awards.filter((a) => a.earned).length} из {data.awards.length}
        </small>
      </div>
      <div className="grid grid-cols-2 gap-x-2">
        {data.awards.map((a) => (
          <button key={a.title} className="mc-card" onClick={() => setAward(a)}>
            <svg
              width="28"
              height="28"
              viewBox="0 0 24 24"
              stroke="currentColor"
              fill="none"
              strokeWidth="1.7"
              strokeLinecap="round"
              strokeLinejoin="round"
              aria-hidden
              className={
                'mb-2 ' +
                (!a.earned
                  ? 'text-slate-400'
                  : a.title === 'Личный рекорд'
                    ? 'mc-aqua'
                    : 'mc-gold')
              }
            >
              <path
                d={
                  icons[a.title] ??
                  'M8 11 3 2h6l3 6 3-6h6l-5 9 M12 10a6 6 0 1 1 0 12 6 6 0 1 1 0-12Z'
                }
              />
            </svg>
            <h3>{a.title}</h3>
            <small>{a.earned ? 'Получено' : 'Пока не получено'}</small>
          </button>
        ))}
      </div>
      <p>Здесь показаны ваши личные результаты.</p>
      {award && (
        <Modal open title={award.title} onClose={() => setAward(null)}>
          <b>{award.earned ? 'Получено' : 'Пока не получено'}</b>
          <p>{award.description}</p>
        </Modal>
      )}
    </section>
  );
}
