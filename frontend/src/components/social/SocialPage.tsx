'use client';
import { inviteId } from '@/components/social/inviteId';
import { useEffect, useRef, useState } from 'react';
import { useAuth } from '@/state/AuthContext';
import { FeedCard, WorkoutDialog, useFeed } from './Feed';
import { ChallengeCreator } from './Challenges';
import { Competitions } from './Competitions';
import { Header } from './Header';
import { ProfileDialog } from './ProfileDialog';
import { Friends } from './Friends';
import { DayPicker } from './Publication';
import { SocialAvatar } from './SocialAvatar';
import { WorkoutReturn } from './WorkoutReturn';
import { Tabs, card } from './common';
import { Button } from '@/components/ui/Button';
export function SocialPage() {
  const { user, token } = useAuth();
  return user && token ? <Community key={user.id} /> : null;
}
function Community() {
  const { user } = useAuth();
  const [tab, setTab] = useState<'feed' | 'friends' | 'competitions'>('feed');
  const [picker, setPicker] = useState(false);
  const [creating, setCreating] = useState(false);
  const [selected, setSelected] = useState<number | null>(null);
  const feed = useFeed();
  const seen = new Set<number>([user!.id]);
  const athletes = feed.items.filter(({ owner }) => {
    if (seen.has(owner.id)) return false;
    seen.add(owner.id);
    return true;
  });
  const feedY = useRef(0);
  function selectTab(next: typeof tab) {
    if (tab === 'feed' && next !== 'feed') feedY.current = window.scrollY;
    setSelected(null);
    setTab(next);
  }
  useEffect(() => {
    const y = tab === 'feed' ? feedY.current : 0;
    if (window.scrollY !== y) window.scrollTo(0, y);
  }, [tab]);
  const start = useRef<number | null>(null);
  type Layer = { kind: 'profile' | 'workout'; id: number; discussion?: boolean };
  const [layers, setLayers] = useState<Layer[]>(() => {
    const id =
      typeof window === 'undefined' ? null : inviteId(new URLSearchParams(location.search));
    return id ? [{ kind: 'profile', id }] : [];
  });
  const setProfile = (id: number) => setLayers((prev) => [...prev, { kind: 'profile', id }]);
  const setWorkout = (id: number, discussion = false) =>
    setLayers((prev) => [...prev, { kind: 'workout', id, discussion }]);
  const close = () => setLayers((prev) => prev.slice(0, -1));
  return (
    <main className="community mx-auto w-full min-w-0 max-w-xl space-y-2 pb-32 [overflow-wrap:anywhere]">
      <Header
        accepted={(id) => {
          selectTab('competitions');
          setSelected(id);
        }}
        open={setProfile}
        workout={setWorkout}
      />
      <div className="flex items-center justify-between">
        <Tabs
          name="Разделы сообщества"
          active={tab}
          select={selectTab}
          options={{ feed: 'Лента', friends: 'Друзья', competitions: 'Соревнования' }}
        />
        {tab === 'feed' && (
          <button
            title="Создать публикацию"
            aria-label="Создать публикацию"
            className="new-post"
            onClick={() => setPicker(true)}
          >
            +
          </button>
        )}
      </div>
      {picker && <DayPicker close={() => setPicker(false)} />}
      {tab === 'competitions' ? (
        <Competitions
          key={selected}
          selected={selected}
          select={setSelected}
          create={() => setCreating(true)}
          profile={() => setProfile(user!.id)}
        />
      ) : tab === 'friends' ? (
        <>
          <Friends open={setProfile} />
          <button className="mc-primary" onClick={() => setCreating(true)}>
            Создать челлендж
          </button>
        </>
      ) : (
        <section
          aria-label="Лента тренировок"
          className="grid gap-4 pb-8"
          onTouchStart={(e) => {
            start.current =
              window.scrollY <= 0 && e.touches.length === 1 ? e.touches[0].clientY : null;
          }}
          onTouchEnd={(e) => {
            if (
              start.current !== null &&
              e.changedTouches[0]?.clientY - start.current > 70 &&
              !feed.isValidating
            )
              void feed.mutate();
            start.current = null;
          }}
        >
          <div className="athletes" aria-label="Активные спортсмены">
            <button onClick={() => setPicker(true)} aria-label="Поделиться тренировкой">
              <SocialAvatar
                size="lg"
                displayName={user!.display_name || user!.first_name || 'Я'}
                avatarUrl={user!.avatar_url}
              />
              <b aria-hidden>+</b>
              <span>Создать</span>
            </button>
            {athletes.map(({ id, owner }) => (
              <button
                key={owner.id}
                aria-label={`Последняя тренировка: ${owner.display_name}`}
                onClick={() => setWorkout(id)}
              >
                <SocialAvatar
                  size="lg"
                  displayName={owner.display_name}
                  avatarUrl={owner.avatar_url}
                />
                <span>{owner.display_name.split(' ')[0]}</span>
              </button>
            ))}
          </div>
          {feed.data && feed.isValidating && <p role="status">Обновляем ленту…</p>}
          {feed.data && !feed.items.length && (
            <div className={card + ' space-y-3 text-center'}>
              <h2 className="text-lg font-semibold">В ленте пока нет тренировок</h2>
              <p>
                Подпишитесь на друзей, чтобы видеть их тренировки. В профиле можно выбрать,
                кому показывать свои.
              </p>
              <div className="flex flex-wrap justify-center gap-2">
                <Button onClick={() => selectTab('friends')}>Найти людей</Button>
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
      {layers.map(({ kind, id, discussion }, index) =>
        kind === 'workout' ? (
          <WorkoutDialog
            discussion={discussion}
            key={index}
            id={id}
            open={setProfile}
            close={close}
            update={feed.update}
          />
        ) : (
          <ProfileDialog
            key={index}
            id={id}
            open={setProfile}
            workout={setWorkout}
            close={close}
          />
        ),
      )}
      {creating && (
        <ChallengeCreator
          close={() => setCreating(false)}
          created={() => {
            setCreating(false);
            selectTab('competitions');
          }}
        />
      )}
      <WorkoutReturn />
    </main>
  );
}
