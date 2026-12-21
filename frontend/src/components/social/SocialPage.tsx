'use client';
import { useState } from 'react';
import { useAuth } from '@/state/AuthContext';
import { FeedCard, WorkoutDialog, useFeed } from './Feed';
import { Header } from './Header';
import { ProfileDialog } from './ProfileDialog';
import { Friends } from './Friends';
import { Tabs, card } from './common';
import { Button } from '@/components/ui/Button';
export function SocialPage() {
  const { user, token } = useAuth();
  return user && token ? <Community key={user.id} /> : null;
}
function Community() {
  const { user } = useAuth();
  const [tab, setTab] = useState<'feed' | 'friends'>('feed');
  const feed = useFeed();
  const [workout, setWorkout] = useState<number | null>(null);
  const [profile, setProfile] = useState<number | null>(null);
  return (
    <main className="mx-auto w-full max-w-3xl space-y-4 [overflow-wrap:anywhere]">
      <Header open={setProfile} workout={setWorkout} />
      <Tabs
        name="Разделы сообщества"
        active={tab}
        select={setTab}
        options={{ feed: 'Лента', friends: 'Друзья' }}
      />
      {tab === 'friends' ? (
        <Friends open={setProfile} />
      ) : (
        <section aria-label="Лента тренировок" className="grid gap-4">
          {feed.data && !feed.items.length && (
            <div className={card + ' space-y-3 text-center'}>
              <h2 className="text-lg font-semibold">В ленте пока нет тренировок</h2>
              <p>
                Подпишитесь на друзей, чтобы видеть их тренировки. В профиле можно
                выбрать, кому показывать свои.
              </p>
              <div className="flex flex-wrap justify-center gap-2">
                <Button onClick={() => setTab('friends')}>Найти людей</Button>
                <Button variant="secondary" onClick={() => setProfile(user!.id)}>
                  Профиль и приватность
                </Button>
              </div>
            </div>
          )}
          {feed.items.map((item) => (
            <FeedCard
              key={item.id}
              item={item}
              open={setProfile}
              workout={setWorkout}
              update={feed.update}
            />
          ))}
          {feed.controls}
        </section>
      )}
      {workout != null && (
        <WorkoutDialog
          id={workout}
          open={setProfile}
          close={() => setWorkout(null)}
          update={feed.update}
        />
      )}
      {profile != null && <ProfileDialog id={profile} close={() => setProfile(null)} />}{' '}
    </main>
  );
}
