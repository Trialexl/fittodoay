import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { SWRConfig } from 'swr';
import WorkoutPage from './page';

const api = vi.hoisted(() => vi.fn());
vi.mock('@/lib/api', () => ({ apiFetch: api }));
vi.mock('@/state/AuthContext', () => ({ useAuth: () => ({ token: 'fixture', user: { id: 1 } }) }));
vi.mock('next/navigation', () => ({
  useRouter: () => ({}), useSearchParams: () => new URLSearchParams('date=2026-01-02'),
}));
vi.mock('@/components/workout/Checklist', () => ({ Checklist: () => null }));
vi.mock('@/components/workout/WorkoutCalendar', () => ({
  WorkoutCalendar: ({ onSelectDate }: { onSelectDate: (date: string) => void }) =>
    <button onClick={() => onSelectDate('2026-01-01')}>Вчера</button>,
}));

afterEach(cleanup);

it('shows only saved work and rest readings for the selected private day', async () => {
  api.mockImplementation(async (path: string) => {
    if (path.startsWith('/api/analytics/')) return { items: [] };
    if (path.startsWith('/api/workouts/plan/')) return {
      id: 1, date: path.split('=')[1], plan_snapshot: { folders: [{ templates: [{ exercises: [
        { template_exercise_id: 7, source: { name: 'Жим' }, sets: [] },
      ] }] }] },
    };
    if (path.endsWith('01-01')) return { samples: [], summary: { count: 0, avg: null, max: null } };
    return {
      samples: [
        { id: 'a', ts: 1700000000000, bpm: 142, phase: 'work', template_exercise_id: null, set_index: null },
        { id: 'b', ts: 1700000010000, bpm: 108, phase: 'rest', template_exercise_id: 7, set_index: 2 },
      ], summary: { count: 2, avg: 125, max: 142 },
    };
  });
  render(<SWRConfig value={{ provider: () => new Map() }}><WorkoutPage /></SWRConfig>);
  await screen.findByRole('region', { name: 'Пульс' });
  expect(api).toHaveBeenCalledWith('/api/workouts/pulse/?date=2026-01-02', { token: 'fixture' });
  expect(screen.getByText('Только вам')).toBeTruthy();
  expect(screen.getByText(/Средний 125/)).toBeTruthy();
  expect(screen.getByText(/На отдыхе в среднем 108 уд\/мин/)).toBeTruthy();
  const rows = screen.getAllByRole('listitem');
  expect(rows.map(row => row.textContent)).toMatchObject([
    expect.stringMatching(/Работа.*142/), expect.stringMatching(/Отдых.*Жим.*2.*108/),
  ]);
  fireEvent.click(screen.getByText('Вчера'));
  await waitFor(() => expect(api).toHaveBeenCalledWith('/api/workouts/pulse/?date=2026-01-01', { token: 'fixture' }));
  expect(screen.queryByRole('region', { name: 'Пульс' })).toBeNull();
});
