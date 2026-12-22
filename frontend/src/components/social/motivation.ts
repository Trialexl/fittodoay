import useSWR from 'swr';
import { useAuth } from '@/state/AuthContext';
import { apiFetch } from '@/lib/api';

export type Challenge = {
  id: number;
  title: string;
  kind: 'personal' | 'race' | 'team';
  goal: number;
  start: string;
  end: string;
  status: 'active' | 'finished' | 'invited';
  members: { id: number; name: string; done: number }[];
  pending: number;
};
export type Motivation = {
  joined: boolean;
  week_start: string;
  me: { done: number; planned: number; streak: number };
  ranking: {
    id: number;
    name: string;
    avatar_url: string | null;
    done: number;
    planned: number;
    percent: number;
    rank: number;
  }[];
  challenges: Challenge[];
  awards: { title: string; description: string; earned: boolean }[];
};
export function useMotivation(week: 0 | 1 | null = 0) {
  const { user, token } = useAuth();
  const query = useSWR<Motivation>(
    user && token && week !== null ? [`/api/social/motivation/?week=${week}`, user.id] : null,
    ([path]: [string, number]) => apiFetch<Motivation>(path, { token }),
  );
  const invites = query.data?.challenges?.filter((c) => c.status === 'invited') ?? [];
  return { ...query, invites };
}
export function useMotivationWrite() {
  const { token } = useAuth();
  const { mutate } = useMotivation();
  return async (path: string, body: object) => {
    await apiFetch(`/api/social/motivation/${path}/`, {
      token,
      method: 'POST',
      body: JSON.stringify(body),
    });
    return mutate();
  };
}
