import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { SWRConfig } from 'swr';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { SocialPage } from './SocialPage';

const api = vi.hoisted(() => vi.fn());
vi.mock('@/lib/api', () => ({ apiFetch: api,resolveApiUrl:(p:string)=>p }));
vi.mock('@/state/AuthContext', () => ({
  useAuth: () => ({
    token: 'social-token',
    user: { id: 1, email: 'me@example.com', first_name: 'Маша', avatar_url: '/me.jpg' },
  }),
}));

const feedItem = {
  id: 41,
  owner: { id: 2, display_name: 'Анна', avatar_url: '/anna.jpg' },
  date: '2026-12-11',
  program_name: 'Сила',
  day_name: 'Ноги',
  exercise_count: 3,
  completion_percent: 85,
  set_count: 8,
  tonnage: 2450,
  muscles: ['Квадрицепс', 'Ягодицы'],
  like_count: 3,
  comment_count: 1,
  liked_by_me: false,
};

function renderSocial(tab: 'feed' | 'friends' | null = 'feed') {
  const result = render(
    <SWRConfig value={{ provider: () => new Map(), dedupingInterval: 0 }}>
      <SocialPage />
    </SWRConfig>,
  );
  if (tab === 'friends') fireEvent.click(screen.getByRole('tab', { name: 'Друзья' }));
  return result;
}

beforeEach(() => {
  vi.stubGlobal(
    'URL',
    class extends URL {
      static createObjectURL = vi.fn(() => 'blob:preview');
      static revokeObjectURL = vi.fn();
    },
  );
  api.mockImplementation(
    (path: string, options?: { method?: string; body?: unknown }) => {
      if (path.startsWith('/api/social/motivation/?')) return Promise.resolve(motivation);
      if (path === '/api/social/feed/?cursor=two')
        return Promise.resolve({
          results: [feedItem, { ...feedItem, id: 42, day_name: 'Спина' }],
        });
      if (path === '/api/social/feed/')
        return Promise.resolve({
          next: 'https://example.org/api/social/feed/?cursor=two',
          results: [feedItem],
        });
      if (path === '/api/social/notifications/' && !options?.method)
        return Promise.resolve({
          unread_count: 2,
          results: [
            {
              id: 21,
              kind: 'like',
              workout_day_id: 41,
              message: 'Анна оценила тренировку',
              created_at: '2026-12-12T10:00:00Z',
              is_read: false,
              actor: { id: 2, display_name: 'Анна', avatar_url: '/anna.jpg' },
            },
          ],
        });
      if (path === '/api/social/notifications/read/' && options?.method === 'POST')
        return Promise.resolve({ unread_count: 0 });
      if (path === '/api/social/profile/2/')
        return Promise.resolve({
          id: 2,
          display_name: 'Анна',
          nickname: 'anna',
          follow_status: 'pending',
        });
      if (path === '/api/social/profile/1/')
        return Promise.resolve({
          id: 1,
          display_name: 'Маша',
          avatar_url: '/me.jpg',
          stats: {
            likes_received: 7,
            followers_count: 4,
            following_count: 5,
            workouts_count: 12,
          },
        });
      if (path === '/api/social/privacy/' && !options?.method)
        return Promise.resolve({
          workout_visibility: 'nobody',
          follow_policy: 'approval',
          display_name: 'Маша',
          nickname: null,
        });
      if (path === '/api/social/privacy/' && options?.method === 'PATCH')
        return Promise.resolve(JSON.parse(String(options.body)));
      if (path === '/api/social/avatar/' && options?.method === 'POST')
        return Promise.resolve({ avatar_url: '/new-avatar.jpg' });
      if (path === '/api/social/avatar/' && options?.method === 'DELETE')
        return Promise.resolve({ avatar_url: null });
      if(path==='/api/social/friends/')return Promise.resolve({results:[]});
 if (path === '/api/social/publications/') throw new Error('publications requested by default');
      if (path === '/api/social/followers/')
        return Promise.resolve({
          results: [{ id: 5, display_name: 'Лена', avatar_url: null }],
        });
      if (path === '/api/social/following/')
        return Promise.resolve({
          results: [{ id: 6, display_name: 'Олег', avatar_url: null }],
        });
      if (path === '/api/social/follow-requests/')
        return Promise.resolve({
          results: [{ id: 17, user: { id: 7, display_name: 'Ира', avatar_url: null } }],
        });
      if (path === '/api/social/follow-requests/17/accept/' && options?.method === 'POST')
        return Promise.resolve({});
      if (path === '/api/social/follow-requests/17/reject/' && options?.method === 'POST')
        return Promise.resolve({});
      if (path.startsWith('/api/social/users/?q='))
        return Promise.resolve({
          results: [
            {
              id: 2,
              display_name: 'Анна',
              avatar_url: '/anna.jpg',
              is_following: false,
              follow_status: null,
              nickname: 'anna',
            },
            {
              id: 3,
              display_name: 'Борис',
              avatar_url: null,
              is_following: true,
              follow_status: 'accepted',
            },
          ],
        });
      if (path === '/api/social/users/2/follow/' && options?.method === 'POST')
        return Promise.resolve({ status: 'pending' });
      if (path === '/api/social/users/2/follow/' && options?.method === 'DELETE')
        return Promise.resolve();
      if (path === '/api/social/users/3/follow/' && options?.method === 'DELETE')
        return Promise.resolve({ is_following: false });
      if (path === '/api/social/workouts/41/')
        return Promise.resolve({
          ...feedItem,
          can_view: true,
          sets: [
            {
              id: 1,
              exercise_name: 'Присед',
              set_index: 1,
              actual_reps: 10,
              actual_weight: 60,
            },
            { id: 2, exercise_name: 'Планка', set_index: 1, actual_time: 45 },
          ],
        });
      if (path === '/api/social/workouts/41/comments/' && options?.method === 'POST')
        return Promise.resolve({
          id: 10,
          user: { id: 1, display_name: 'Маша', avatar_url: '/me.jpg' },
          text: 'Так держать',
          created_at: '2026-12-12T12:00:00Z',
          can_delete: true,
        });
      if (path === '/api/social/workouts/41/comments/' && !options?.method)
        return Promise.resolve({
          results: [
            {
              id: 9,
              user: { id: 1, display_name: 'Маша', avatar_url: '/me.jpg' },
              text: 'Сильно!',
              created_at: '2026-12-11T12:00:00Z',
              can_delete: false,
            },
          ],
        });
      if (path === '/api/social/comments/10/' && options?.method === 'DELETE')
        return Promise.resolve(undefined);
      if (path === '/api/social/workouts/41/like/' && options?.method === 'POST')
        return Promise.resolve({ liked: true });
      throw new Error(`Unexpected API call: ${path} ${options?.method ?? 'GET'}`);
    },
  );
});

afterEach(() => {
  cleanup();
  api.mockReset();
  vi.unstubAllGlobals();
});

describe('SocialPage feed', () => {
  it('renders local today and yesterday across year boundaries', async () => {
    const { dateLabel } = await import('./common');
    const now = new Date(2026, 0, 1, 1);
    expect(dateLabel('2026-01-01', now)).toBe('Сегодня');
    expect(dateLabel('2025-12-31', now)).toBe('Вчера');
    expect(dateLabel('2025-12-30', now)).toContain('30 декабря');
  });
  it('pages the feed with real metrics and deduplicates workout ids', async () => {
    renderSocial();
    expect(await screen.findByText('85%')).toBeTruthy();
    expect(screen.getByText('3 упражнения')).toBeTruthy();
    fireEvent.click(screen.getByText('Показать ещё'));
    expect(await screen.findByText('Спина')).toBeTruthy();
    expect(screen.getAllByRole('article')).toHaveLength(2);
  });
  it('keeps failed comment drafts and hides unauthorized delete', async () => {
    renderSocial();
    fireEvent.click(await screen.findByLabelText('Открыть тренировку Анна'));
    await screen.findByText('Сильно!');
    expect(screen.queryByLabelText(/Удалить комментарий/)).toBeNull();
    const field = screen.getByLabelText('Новый комментарий');
    fireEvent.change(field, { target: { value: 'Ещё!' } });
    api.mockRejectedValueOnce(new Error());
    fireEvent.click(screen.getByLabelText('Добавить комментарий'));
    await screen.findByRole('alert');
    expect((field as HTMLInputElement).value).toBe('Ещё!');
  });
  it('renders feed cards and opens workout details with comments', async () => {
    renderSocial();

    expect(await screen.findByLabelText('Профиль: Анна')).toBeTruthy();
    expect(screen.getByText('Сила · Ноги')).toBeTruthy();
    expect(screen.getByText('8 подходов')).toBeTruthy();
    expect(screen.getByText('2 450 кг')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Открыть тренировку Анна' }));

    expect(await screen.findByRole('dialog', { name: 'Тренировка Анна' })).toBeTruthy();
    expect(screen.getByText('Присед')).toBeTruthy();
    expect(screen.getByText(/10 × 60 кг/)).toBeTruthy();
    expect(screen.getByText(/45 сек/)).toBeTruthy();
    expect(await screen.findByText('Сильно!')).toBeTruthy();
  });

  it('adds and deletes comments when can_delete is true', async () => {
    renderSocial();
    fireEvent.click(
      await screen.findByRole('button', { name: 'Открыть тренировку Анна' }),
    );
    await screen.findByRole('dialog', { name: 'Тренировка Анна' });

    fireEvent.change(screen.getByRole('textbox', { name: 'Новый комментарий' }), {
      target: { value: 'Так держать' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Добавить комментарий' }));
    expect(await within(screen.getByRole('dialog')).findByText('Так держать')).toBeTruthy();
    expect(api).toHaveBeenCalledWith(
      '/api/social/workouts/41/comments/',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ text: 'Так держать' }),
      }),
    );

    fireEvent.click(
      screen.getByRole('button', { name: 'Удалить комментарий Так держать' }),
    );
    await waitFor(() =>
      expect(api).toHaveBeenCalledWith(
        '/api/social/comments/10/',
        expect.objectContaining({ method: 'DELETE' }),
      ),
    );
    expect(screen.queryByText('Так держать')).toBeNull();
  });

  it('opens member profile without invented stats', async () => {
    renderSocial();
    fireEvent.click(await screen.findByLabelText('Профиль: Анна'));
    expect(await screen.findByText('@anna')).toBeTruthy();
    expect(screen.getByText('Отменить заявку')).toBeTruthy();
    expect(screen.queryByText(/0 тренировок/)).toBeNull();
  });
  it('shows profile stats and updates privacy and avatar', async () => {
    renderSocial();
    fireEvent.click(await screen.findByRole('button', { name: 'Мой профиль' }));

    expect(await screen.findByText('12 тренировок')).toBeTruthy();
    expect(screen.getByText('4 подписчика')).toBeTruthy();
    expect(screen.getByText('7 отметок «Нравится»')).toBeTruthy();
    const nick = await screen.findByLabelText('Никнейм');
    fireEvent.change(nick, { target: { value: 'ма' } });
    expect((screen.getByText('Сохранить профиль') as HTMLButtonElement).disabled).toBe(
      true,
    );
    fireEvent.change(nick, { target: { value: 'masha_1' } });
    fireEvent.click(screen.getByLabelText('Подписчики'));
    fireEvent.click(screen.getByLabelText('Без подтверждения'));
    fireEvent.click(screen.getByText('Сохранить профиль'));
    await screen.findByText('Изменения сохранены');
    const call = api.mock.calls.find(([, options]) => options?.method === 'PATCH');
    expect(call?.[0]).toBe('/api/social/privacy/');
    expect(JSON.parse(call?.[1].body)).toEqual({
      display_name: 'Маша',
      nickname: 'masha_1',
      follow_policy: 'open',
      workout_visibility: 'followers',
    });
    const avatar = screen.getByLabelText('Загрузить аватар');
    const file = new File(['photo'], 'avatar.webp', { type: 'image/webp' });
    fireEvent.change(avatar, { target: { files: [file] } });
    expect(await screen.findByRole('img', { name: 'Предпросмотр аватара' })).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Сохранить аватар' }));
    await waitFor(() =>
      expect(api).toHaveBeenCalledWith(
        '/api/social/avatar/',
        expect.objectContaining({ method: 'POST', body: expect.any(FormData) }),
      ),
    );

    fireEvent.click(screen.getByRole('button', { name: 'Удалить аватар' }));
    await waitFor(() =>
      expect(api).toHaveBeenCalledWith(
        '/api/social/avatar/',
        expect.objectContaining({ method: 'DELETE' }),
      ),
    );
  });

  it('rejects avatars larger than five megabytes', async () => {
    renderSocial();
    fireEvent.click(await screen.findByRole('button', { name: 'Мой профиль' }));
    const tooLarge = new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'huge.png', {
      type: 'image/png',
    });
    fireEvent.change(await screen.findByLabelText('Загрузить аватар'), {
      target: { files: [tooLarge] },
    });
    expect(screen.getByRole('alert').textContent).toContain('5 МБ');
  });

  it('shows unread notifications and marks them read', async () => {
    renderSocial();
    const notificationsTab = await screen.findByRole('button', {
      name: 'Уведомления (2)',
    });
    fireEvent.click(notificationsTab);

    expect(screen.getAllByText('Анна').length).toBeGreaterThan(1);
    expect(await screen.findByText('Анна оценила тренировку')).toBeTruthy();
    fireEvent.click(
      screen.getByRole('button', { name: 'Отметить все уведомления прочитанными' }),
    );

    await waitFor(() =>
      expect(api).toHaveBeenCalledWith(
        '/api/social/notifications/read/',
        expect.objectContaining({
          method: 'POST',
          token: 'social-token',
          body: JSON.stringify({ all: true }),
        }),
      ),
    );
    expect(screen.getByRole('button', { name: 'Уведомления' })).toBeTruthy();
    fireEvent.click(screen.getByText('Анна оценила тренировку'));
    expect(await screen.findByText('Присед')).toBeTruthy();
  });

  it('offers three primary tabs and actionable empty feed', async () => {
    const normal = api.getMockImplementation()!;
    api.mockImplementation((path, options) =>
      path === '/api/social/feed/'
        ? Promise.resolve({ results: [] })
        : normal(path, options),
    );
    renderSocial();
    expect(screen.getAllByRole('tab').map((tab) => tab.textContent)).toEqual([
      'Лента',
      'Друзья',
      'Соревнования',
    ]);
    expect(await screen.findByText('Профиль и приватность')).toBeTruthy();
    fireEvent.click(screen.getByText('Найти людей'));
    expect(screen.getByRole('searchbox')).toBeTruthy();
  });
  it('loads followers, following and lets the user accept requests', async () => {
    renderSocial();
    fireEvent.click(screen.getByRole('tab', { name: 'Друзья' }));
    fireEvent.click(screen.getByRole('tab', { name: 'Подписчики' }));

    expect(await screen.findByText('Лена')).toBeTruthy();
    fireEvent.click(screen.getByRole('tab', { name: 'Подписки' }));
    expect(await screen.findByText('Олег')).toBeTruthy();
    fireEvent.click(screen.getByRole('tab', { name: 'Заявки' }));
    expect(await screen.findByText('Ира')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Принять заявку Ира' }));
    await waitFor(() =>
      expect(api).toHaveBeenCalledWith(
        '/api/social/follow-requests/17/accept/',
        expect.objectContaining({ method: 'POST', token: 'social-token' }),
      ),
    );
    expect(screen.queryByText('Ира')).toBeNull();
  });

  it('searches people from three characters and exposes follow states', async () => {
    renderSocial();
    fireEvent.click(screen.getByRole('tab', { name: 'Друзья' }));

    const search = screen.getByRole('searchbox', { name: 'Поиск людей' });
    fireEvent.change(search, { target: { value: 'Ан' } });
    expect(
      api.mock.calls.some(([path]) => String(path).startsWith('/api/social/users/?q=')),
    ).toBe(false);

    fireEvent.change(search, { target: { value: 'Анн' } });
    expect(await screen.findByText('Борис')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Подписаться на Анна' }));
    await waitFor(() =>
      expect(api).toHaveBeenCalledWith(
        '/api/social/users/2/follow/',
        expect.objectContaining({ method: 'POST', token: 'social-token' }),
      ),
    );
    expect(screen.getByRole('button', { name: 'Отменить заявку Анна' })).toBeTruthy();

    fireEvent.click(screen.getByLabelText('Отменить заявку Анна'));
    await screen.findByLabelText('Подписаться на Анна');
    fireEvent.click(screen.getByRole('button', { name: 'Отписаться от Борис' }));
    await waitFor(() =>
      expect(api).toHaveBeenCalledWith(
        '/api/social/users/3/follow/',
        expect.objectContaining({ method: 'DELETE', token: 'social-token' }),
      ),
    );
  });

  it('toggles a feed like through the social API', async () => {
    renderSocial();

    const like = await screen.findByRole('button', {
      name: 'Поставить отметку Нравится',
    });
    fireEvent.click(like);

    await waitFor(() =>
      expect(api).toHaveBeenCalledWith(
        '/api/social/workouts/41/like/',
        expect.objectContaining({ method: 'POST', token: 'social-token' }),
      ),
    );
    expect(
      screen.getByRole('button', { name: 'Убрать отметку Нравится' }).textContent,
    ).toContain('4');
  });
});
it('shows caption, known duration and no private tonnage after pulling to refresh',async()=>{
 const normal=api.getMockImplementation()!;let calls=0;
 api.mockImplementation((p,o)=>p==='/api/social/feed/'?Promise.resolve({results:[{...feedItem,caption:`День ${++calls}`,duration_minutes:45,tonnage:null}]}):normal(p,o));
 renderSocial();await screen.findByText('День 1');screen.getByText('45 мин');expect(screen.queryByText(/кг/)).toBeNull();
 const feed=screen.getByLabelText('Лента тренировок');
 fireEvent.touchStart(feed,{touches:[{clientY:100}]});fireEvent.touchEnd(feed,{changedTouches:[{clientY:200}]});await screen.findByText('День 2');
});
it('opens feed first with one shortcut per athlete across pages',async()=>{
 renderSocial(null);
 const strip=await screen.findByLabelText('Активные спортсмены');
 fireEvent.click(await screen.findByText('Показать ещё'));
 await screen.findByText('Спина');
 expect(within(strip).getAllByRole('button')).toHaveLength(1);
 fireEvent.click(within(strip).getByLabelText('Последняя тренировка: Анна'));
 await screen.findByText('Сильно!');
});
it('edits own comment in place without changing count',async()=>{
 const normal=api.getMockImplementation()!;
 api.mockImplementation((p,o)=>p==='/api/social/comments/9/' && o.method==='PATCH'?Promise.resolve({id:9,user:{id:1,display_name:'Маша'},text:JSON.parse(o.body).text,created_at:'2026-12-11'}):normal(p,o));
 renderSocial();fireEvent.click(await screen.findByText('Подробнее'));fireEvent.click(await screen.findByText('Изменить'));
 fireEvent.change(screen.getByLabelText('Изменить комментарий'),{target:{value:'Отлично'}});fireEvent.click(screen.getByText('Сохранить комментарий'));await screen.findByText('Отлично');expect(screen.queryByText('Сильно!')).toBeNull();screen.getByLabelText('Открыть комментарии, 1');
});
it('keeps comments readable but removes composer when closed',async()=>{
 const normal=api.getMockImplementation()!;api.mockImplementation(async(p,o)=>p==='/api/social/workouts/41/'?{...await normal(p,o),comments_enabled:false}:normal(p,o));
 renderSocial();fireEvent.click(await screen.findByText('Подробнее'));await screen.findByText('Сильно!');expect(screen.queryByLabelText('Новый комментарий')).toBeNull();expect(screen.queryByText('Изменить')).toBeNull();screen.getByText('Комментарии отключены');
});
it('shows grouped likes and opens the linked workout',async()=>{
 const normal=api.getMockImplementation()!;api.mockImplementation(async(p,o)=>{const d=await normal(p,o);if(p==='/api/social/notifications/')d.results[0].count=6;return d});renderSocial();fireEvent.click(await screen.findByLabelText('Уведомления (2)'));fireEvent.click(await screen.findByText('6 отметок «Нравится»'));await screen.findByText('Присед');
});
it('lists mutual friends first with counts while keeping search visible',async()=>{
 const normal=api.getMockImplementation()!;api.mockImplementation(async(p,o)=>p==='/api/social/friends/'?{results:[{id:8,display_name:'Оля',is_following:true,follows_me:true}]}:p==='/api/social/privacy/'?{...await normal(p,o),friends_count:1,requests_count:2}:normal(p,o));renderSocial();fireEvent.click(screen.getByText('Друзья'));await screen.findByText('Оля');screen.getByRole('searchbox');screen.getByText('Взаимные · 1');screen.getByText('Заявки · 2');
});
it('removes a follower only after confirmation',async()=>{
 const normal=api.getMockImplementation()!;api.mockImplementation(async(p,o)=>p==='/api/social/followers/5/'&&o.method==='DELETE'?undefined:normal(p,o));renderSocial();fireEvent.click(screen.getByText('Друзья'));fireEvent.click(screen.getByText('Подписчики'));fireEvent.click(await screen.findByText('Удалить из подписчиков'));expect(api.mock.calls.some(([,o])=>o.method==='DELETE')).toBe(false);fireEvent.click(screen.getByText('Подтвердить'));await screen.findByText('Пока нет подписчиков.');
});
it('blocks via profile then unblocks in settings without following',async()=>{
 let blocked=false;const normal=api.getMockImplementation()!;api.mockImplementation(async(p,o)=>{if(p==='/api/social/users/2/block/'){blocked=o.method==='POST';return;}if(p==='/api/social/blocked/')return {results:blocked?[feedItem.owner]:[]};return normal(p,o)});renderSocial();fireEvent.click(await screen.findByLabelText('Профиль: Анна'));fireEvent.click(await screen.findByText('Заблокировать'));fireEvent.click(screen.getByText('Подтвердить'));await waitFor(()=>expect(screen.queryByRole('dialog')).toBeNull());expect(blocked).toBe(true);fireEvent.click(screen.getByLabelText('Мой профиль'));fireEvent.click(await screen.findByText('Чёрный список'));fireEvent.click(await screen.findByText('Разблокировать'));fireEvent.click(screen.getByText('Подтвердить'));await screen.findByText('Чёрный список пуст.');expect(blocked).toBe(false);expect(api.mock.calls.some(([p])=>p.endsWith('/follow/'))).toBe(false);
});
it('shares a local QR and copies the same HTTPS invite from friends and profile',async()=>{
 const writeText=vi.fn();Object.defineProperty(navigator,'clipboard',{value:{writeText},configurable:true});renderSocial();fireEvent.click(screen.getByText('Друзья'));fireEvent.click(screen.getByText('Пригласить'));expect(screen.getByLabelText('QR-код приглашения').tagName).toBe('svg');fireEvent.click(screen.getByText('Скопировать ссылку'));expect(writeText).toHaveBeenCalledWith(`https://${location.host}/social?invite=1`);fireEvent.click(screen.getByLabelText('Закрыть'));fireEvent.click(screen.getByLabelText('Мой профиль'));await screen.findByText('12 тренировок');expect(screen.getAllByText('Пригласить')).toHaveLength(2);
});
it('opens an invited profile without following automatically',async()=>{
 history.replaceState(null,'','/social?invite=2');renderSocial();history.replaceState(null,'','/');await screen.findByText('@anna');expect(api.mock.calls.every(([,o])=>!o.method)).toBe(true);
});
it('saves opt-in defaults then explicitly hides the archive and turns off auto',async()=>{
 renderSocial();fireEvent.click(screen.getByLabelText('Мой профиль'));fireEvent.click(await screen.findByLabelText('Друзья'));for(const name of ['Автопубликация','Вес в подходах','Тоннаж','Уведомления о тренировках друзей'])fireEvent.click(screen.getByLabelText(name));fireEvent.click(screen.getByText('Сохранить профиль'));await screen.findByText('Изменения сохранены');
 const writes=()=>api.mock.calls.filter(([,o])=>o.method==='PATCH').map(([,o])=>JSON.parse(o.body));expect(writes()[0]).toMatchObject({workout_visibility:'friends',auto_publish:true,show_tonnage:true,show_weights:true,notify_workouts:true});fireEvent.click(screen.getByLabelText('Только я'));screen.getByText(/включая архив/);fireEvent.click(screen.getByText('Сохранить профиль'));await screen.findByText('Изменения сохранены');expect(writes()[1]).toMatchObject({workout_visibility:'nobody',auto_publish:false});
});
it('edits then hides from my publications with fresh day details',async()=>{
 const normal=api.getMockImplementation()!;const item={...feedItem,owner:{id:1,display_name:'Маша'},published:true,audience:'followers',caption:'Вчера',comments_enabled:true};const path='/api/social/publications/2026-12-11/';api.mockImplementation(async(p,o)=>{if(p==='/api/social/publications/')return {results:item.published?[{...item}]:[]};if(p===path){if(o.method==='DELETE'){item.published=false;return;}if(o.method==='PUT')Object.assign(item,JSON.parse(o.body));return {...item,sets:[]}}return normal(p,o)});renderSocial();fireEvent.click(screen.getByLabelText('Мой профиль'));fireEvent.click(await screen.findByText('Мои публикации'));await screen.findByText('Опубликовано · Подписчики');fireEvent.click(screen.getByText('Изменить'));fireEvent.change(await screen.findByLabelText('Подпись'),{target:{value:'Новая подпись'}});fireEvent.click(screen.getByText('Сохранить публикацию'));await waitFor(()=>expect(screen.queryByLabelText('Подпись')).toBeNull());await screen.findByText('Новая подпись');fireEvent.click(screen.getByText('Скрыть'));await screen.findByText('Публикаций пока нет.');expect(item.published).toBe(false);
});
it('saves a publication to only me and converts it to unpublished',async()=>{
 let sent:{audience?:string}={};const normal=api.getMockImplementation()!;const path='/api/social/publications/2026-12-11/';api.mockImplementation(async(p,o)=>{if(p==='/api/social/publications/')return {results:[{...feedItem,owner:{id:1,display_name:'Маша'},...sent,published:sent?.audience!=='nobody',audience:sent?.audience??'friends'}]};if(p===path){if(o.method==='PUT'){sent=JSON.parse(o.body);return {...feedItem,owner:{id:1,display_name:'Маша'},...sent,published:false,sets:[]}}return {...feedItem,owner:{id:1,display_name:'Маша'},published:true,audience:'friends',sets:[]}}return normal(p,o)});renderSocial();fireEvent.click(screen.getByLabelText('Мой профиль'));fireEvent.click(await screen.findByText('Мои публикации'));fireEvent.click(await screen.findByText('Изменить'));await screen.findByLabelText('Подпись');fireEvent.click(within(screen.getByRole('dialog',{name:'Изменить публикацию'})).getByLabelText('Только я'));fireEvent.click(screen.getByText('Сохранить публикацию'));await screen.findByText('Поделиться');expect(sent.audience).toBe('nobody');
});
it('mixes published own days with athletes without create controls or self reactions', async () => {
  const normal = api.getMockImplementation()!;
  const own = {
    ...feedItem,
    id: 45,
    owner: { id: 1, display_name: 'Маша' },
    published: true,
    audience: 'friends',
  };
  api.mockImplementation(async (p, o) =>
    p === '/api/social/feed/'
      ? { results: [own, feedItem, { ...own, id: 47, published: false }] }
      : normal(p, o),
  );
  renderSocial();
  await screen.findByLabelText('Последняя тренировка: Анна');
  expect(screen.queryByLabelText(/Создать публикацию|Поделиться тренировкой/)).toBeNull();
  expect(screen.getAllByRole('article')).toHaveLength(2);
  const mine = within(screen.getAllByRole('article')[0]);
  for (const name of ['Огонь', 'Поставить отметку Нравится'])
    expect((mine.getByLabelText(name) as HTMLButtonElement).disabled).toBe(true);
  mine.getByText('Изменить');
  expect(api.mock.calls.some(([p]) => p.includes('publications/'))).toBe(false);
});
it('reacts to a record from feed', async () => {
  const normal = api.getMockImplementation()!;
  api.mockImplementation(async (p, o) =>
    p === '/api/social/feed/'
      ? {
          results: [
            {
              ...feedItem,
              show_weights: true,
              record: { exercise_name: 'Тяга', weight: 140, reps: 3 },
              fire_count: 4,
              fired_by_me: false,
            },
          ],
        }
      : p.endsWith('/fire/')
        ? { fired: o.method === 'POST', fire_count: o.method === 'POST' ? 5 : 4 }
        : normal(p, o),
  );
  renderSocial();
  await screen.findByText('Личный рекорд');
  screen.getByText(/Тяга · 140 кг × 3/);
  fireEvent.click(screen.getByLabelText('Огонь'));
  expect((await screen.findByLabelText('Убрать огонь')).textContent).toContain('5');
  fireEvent.click(screen.getByLabelText('Убрать огонь'));
  await screen.findByLabelText('Огонь');
  expect(api).toHaveBeenCalledWith('/api/social/workouts/41/fire/', {
    token: 'social-token',
    method: 'DELETE',
  });
});
it('replies inline and in detail', async () => {
  const normal = api.getMockImplementation()!;
  api.mockImplementation(async (p, o) =>
    p === '/api/social/feed/'
      ? {
          results: [
            {
              ...feedItem,
              latest_comment: { id: 5, user: feedItem.owner, text: 'Как дела?' },
            },
          ],
        }
      : normal(p, o),
  );
  renderSocial();
  await screen.findByText('Как дела?');
  fireEvent.click(screen.getByText('Ответить'));
  const input = screen.getByLabelText(
    'Комментарий к тренировке Анна',
  ) as HTMLInputElement;
  expect(input.value).toBe('@Анна ');
  fireEvent.change(input, { target: { value: '@Анна Отлично' } });
  fireEvent.click(screen.getByLabelText('Отправить ответ'));
  await screen.findByText('Так держать');
  expect(api).toHaveBeenCalledWith(
    '/api/social/workouts/41/comments/',
    expect.objectContaining({
      method: 'POST',
      body: JSON.stringify({ text: '@Анна Отлично' }),
    }),
  );
  fireEvent.click(screen.getByText('Подробнее'));
  await screen.findByText('Сильно!');
  fireEvent.click(within(screen.getByRole('dialog')).getByText('Ответить'));
  expect((screen.getByLabelText('Новый комментарий') as HTMLTextAreaElement).value).toBe(
    '@Маша ',
  );
});
it('opens full sports profile and recent workout', async () => {
  const normal = api.getMockImplementation()!;
  const date = new Date().toLocaleDateString('sv-SE');
  api.mockImplementation(async (p, o) =>
    p === '/api/social/profile/2/'
      ? {
          ...(await normal(p, o)),
          stats: {
            workouts_count: 9,
            weekly_streak: 3,
            activity: [{ date, set_count: 12 }],
            records: [{ date, exercise_name: 'Тяга', weight: 105, reps: 5 }],
            followers_count: 2,
            following_count: 3,
            likes_received: 7,
          },
        }
      : p === '/api/social/profile/2/workouts/'
        ? { results: [{ ...feedItem, caption: 'Финиш' }] }
        : normal(p, o),
  );
  renderSocial();
  fireEvent.click(await screen.findByLabelText('Профиль: Анна'));
  await screen.findByText('3 нед. подряд');
  screen.getByTitle(`${date} · 12 подходов`);
  screen.getByText('105 кг × 5');
  await screen.findByText('Финиш');
  fireEvent.click(within(screen.getByRole('dialog')).getByText('Подробнее'));
  await screen.findByText('Сильно!');
  fireEvent.click(
    within(screen.getByRole('dialog', { name: 'Тренировка Анна' })).getByLabelText(
      'Закрыть',
    ),
  );
  screen.getByText('Финиш');
});
it('loads authenticated workout photo', async () => {
  const normal = api.getMockImplementation()!;
  const fetcher = vi.fn(async () => new Response(new Blob(['jpeg'])));
  vi.stubGlobal('fetch', fetcher);
  api.mockImplementation(async (p, o) =>
    p === '/api/social/feed/'
      ? {
          results: [
            {
              ...feedItem,
              photo_url: 'https://remote.invalid/api/social/workouts/41/photo/',
            },
          ],
        }
      : normal(p, o),
  );
  renderSocial();
  expect((await screen.findByAltText('Фото тренировки')).getAttribute('src')).toBe(
    'blob:preview',
  );
  expect(fetcher).toHaveBeenCalledWith(
    '/api/social/workouts/41/photo/',
    expect.objectContaining({ headers: { Authorization: 'Token social-token' } }),
  );
  cleanup();
  expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:preview');
});
it('resizes publication image and sends raw jpeg', async () => {
  const normal = api.getMockImplementation()!;
  const day = {
    ...feedItem,
    owner: { id: 1, display_name: 'Маша' },
    published: true,
    audience: 'friends',
    sets: [],
  };
  api.mockImplementation(async (p, o) =>
    p === '/api/social/feed/'
      ? { results: [day] }
      : p.includes('publications/2026')
        ? {
            ...day,
            audience: 'friends',
            photo_url: o?.method === 'PUT' ? '/api/social/workouts/41/photo/' : null,
          }
        : normal(p, o),
  );
  vi.stubGlobal(
    'createImageBitmap',
    vi.fn(async () => ({ width: 3200, height: 1600, close: vi.fn() })),
  );
  const drawImage = vi.fn();
  const context = vi
    .spyOn(HTMLCanvasElement.prototype, 'getContext')
    .mockReturnValue({ drawImage } as unknown as CanvasRenderingContext2D);
  const jpeg = vi
    .spyOn(HTMLCanvasElement.prototype, 'toDataURL')
    .mockReturnValue('data:image/jpeg;base64,UkFX');
  try {
    renderSocial();
    fireEvent.click(await screen.findByText('Изменить'));
    fireEvent.change(await screen.findByLabelText('Фото публикации'), {
      target: { files: [new File(['test'], 'a.png', { type: 'image/png' })] },
    });
    await screen.findByAltText('Фото тренировки');
    expect(drawImage).toHaveBeenCalledWith(expect.anything(), 0, 0, 1600, 800);
    fireEvent.click(screen.getByText('Сохранить публикацию'));
    await waitFor(() =>
      expect(api).toHaveBeenCalledWith(
        '/api/social/publications/2026-12-11/',
        expect.objectContaining({
          method: 'PUT',
          body: expect.stringContaining('"photo_base64":"UkFX"'),
        }),
      ),
    );
  } finally {
    context.mockRestore();
    jpeg.mockRestore();
  }
});
it('omits empty friend badges', async () => {
  const normal = api.getMockImplementation()!;
  api.mockImplementation(async (p, o) =>
    p === '/api/social/privacy/'
      ? {
          ...(await normal(p, o)),
          requests_count: 0,
          friends_count: 0,
          followers_count: 0,
          following_count: 0,
        }
      : normal(p, o),
  );
  renderSocial('friends');
  await waitFor(() =>
    expect(api).toHaveBeenCalledWith('/api/social/privacy/', expect.anything()),
  );
  expect(screen.queryAllByText(/ · 0$/)).toHaveLength(0);
  screen.getByRole('searchbox');
  screen.getByText('Пригласить');
});
it('removes an existing workout photo explicitly', async () => {
  const normal = api.getMockImplementation()!;
  const day = {
    ...feedItem,
    owner: { id: 1, display_name: 'Маша' },
    published: true,
    audience: 'friends',
    photo_url: '/api/social/workouts/41/photo/',
    sets: [],
  };
  vi.stubGlobal(
    'fetch',
    vi.fn(async () => new Response(new Blob(['jpeg']))),
  );
  api.mockImplementation(async (p, o) =>
    p === '/api/social/feed/'
      ? { results: [day] }
      : p.includes('publications/2026')
        ? day
        : normal(p, o),
  );
  renderSocial();
  fireEvent.click(await screen.findByText('Изменить'));
  const preview = within(await screen.findByLabelText('Предпросмотр публикации'));
  await preview.findByAltText('Фото тренировки');
  fireEvent.click(screen.getByText('Удалить фото'));
  expect(preview.queryByAltText('Фото тренировки')).toBeNull();
  fireEvent.click(screen.getByText('Сохранить публикацию'));
  await screen.findByRole('alert');
  expect(api).toHaveBeenCalledWith(
    '/api/social/publications/2026-12-11/',
    expect.objectContaining({
      method: 'PUT',
      body: expect.stringContaining('"photo_base64":null'),
    }),
  );
});
it('refreshes sports profile when hiding a post', async () => {
  const normal = api.getMockImplementation()!;
  let published = true;
  const item = {
    ...feedItem,
    owner: { id: 1, display_name: 'Маша' },
    published: true,
    audience: 'friends',
    caption: 'Спрячь меня',
  };
  api.mockImplementation(async (p, o) => {
    if (p === '/api/social/profile/1/workouts/' || p === '/api/social/publications/')
      return { results: published ? [item] : [] };
    if (p.includes('publications/2026') && o.method === 'DELETE') {
      published = false;
      return;
    }
    return normal(p, o);
  });
  renderSocial();
  fireEvent.click(screen.getByLabelText('Мой профиль'));
  await screen.findByText('Спрячь меня');
  fireEvent.click(screen.getByText('Мои публикации'));
  fireEvent.click(await screen.findByText('Скрыть'));
  await screen.findByText('Публикаций пока нет.');
  expect(screen.queryByText('Спрячь меня')).toBeNull();
});
it('jumps to discussion instead of the set list', async () => {
  const normal = api.getMockImplementation()!;
  api.mockImplementation((p, o) => normal(p, o));
  renderSocial();
  fireEvent.click(await screen.findByLabelText('Открыть комментарии, 1'));
  await screen.findByText('Сильно!');
  expect(document.activeElement?.textContent).toBe('Комментарии');
});
it('returns to previous feed position after friends', async () => {
  const normal = api.getMockImplementation()!;
  api.mockImplementation((p, o) => normal(p, o));
  const scroll = vi.fn();
  vi.stubGlobal('scrollTo', scroll);
  renderSocial();
  await screen.findByText('Подробнее');
  vi.stubGlobal('scrollY', 412);
  fireEvent.click(screen.getByText('Друзья'));
  vi.stubGlobal('scrollY', 0);
  fireEvent.click(screen.getByText('Лента'));
  expect(scroll).toHaveBeenLastCalledWith(0, 412);
});
it('reaches privacy before scrolling through own posts', async () => {
  const normal = api.getMockImplementation()!;
  api.mockImplementation((p, o) => normal(p, o));
  renderSocial();
  fireEvent.click(screen.getByLabelText('Мой профиль'));
  fireEvent.click(await screen.findByLabelText('Настройки профиля'));
  expect(document.activeElement?.textContent).toBe('Профиль и приватность');
});
const motivation = {
  joined: false,
  week_start: '2026-12-21',
  me: { done: 3, planned: 4, streak: 6 },
  ranking: [],
  challenges: [],
  awards: [{ title: 'Первая сотня', description: 'Сто занятий', earned: true }],
};
function compete() {
  fireEvent.click(screen.getByRole('tab', { name: 'Соревнования' }));
}
it('opens competitions from the default feed and confirms ranking consent, switches weeks and leaves', async () => {
  let joined = false;
  const fallback = api.getMockImplementation()!;
  api.mockImplementation(async (path, options) => {
    if (path === '/api/social/motivation/ranking/') {
      joined = JSON.parse(options.body).joined;
      return {};
    }
    if (path.startsWith('/api/social/motivation/?'))
      return {
        ...motivation,
        joined,
        ranking: joined
          ? [
              {
                id: 1,
                name: path.endsWith('1') ? 'Прошлая' : 'Текущая',
                rank: 1,
                percent: 75,
                done: 3,
                planned: 4,
              },
            ]
          : [],
      };
    return fallback(path, options);
  });
  renderSocial();
  expect(screen.getByRole('tab', { name: 'Лента' }).getAttribute('aria-selected')).toBe(
    'true',
  );
  compete();
  await screen.findByText('75%');
  fireEvent.click(screen.getByText('Весь рейтинг'));
  fireEvent.click(screen.getByText('Участвовать'));
  expect(joined).toBe(false);
  fireEvent.click(screen.getByText('Подтвердить'));
  await screen.findByText(/Текущая/);
  fireEvent.click(screen.getByText(/14–20 декабря/));
  await screen.findByText(/Прошлая/);
  fireEvent.click(screen.getByText('Выйти из рейтинга'));
  await screen.findByText('Участвовать');
  expect(screen.queryByText(/Прошлая/)).toBeNull();
});
const game = {
  id: 72,
  start: '2026-12-21',
  end: '2026-12-27',
  status: 'active',
  pending: 1,
  members: [
    { id: 1, name: 'Маша', done: 1 },
    { id: 8, name: 'Оля', done: 2 },
  ],
};
it.each([
  ['personal', 'Личный', 2, 'Личная цель'],
  ['race', 'Соревновательный', 2, 'Кто первым дойдёт до цели'],
  ['team', 'Командный', 10, 'Вклад команды'],
] as const)(
  'creates %s challenge and reads server detail',
  async (kind, label, goal, detail) => {
    const fallback = api.getMockImplementation()!;
    let saved: { kind: string; goal: number; title: string; friend_ids: number[] } | undefined;
    api.mockImplementation(async (path, options) => {
      if (path === '/api/social/friends/')
        return {
          results: [
            { id: 8, display_name: 'Оля' },
            { id: 9, display_name: 'Ира' },
          ],
        };
      if (path === '/api/social/motivation/challenges/') {
        saved = JSON.parse(options.body);
        return {};
      }
      if (path.endsWith('motivation/?week=0'))
        return {
          ...motivation,
          challenges: saved
            ? [
                {
                  ...game,
                  ...saved,
                  members: kind === 'personal' ? game.members.slice(0, 1) : game.members,
                },
              ]
            : [],
        };
      return fallback(path, options);
    });
    renderSocial();
    compete();
    fireEvent.click(await screen.findByText('Создать'));
    fireEvent.click(screen.getByText(label));
    fireEvent.change(screen.getByPlaceholderText('Название челленджа'), {
      target: { value: ' Рывок ' },
    });
    const submit = screen.getByRole('button', { name: 'Создать челлендж' });
    if (kind !== 'personal') {
      expect(submit.hasAttribute('disabled')).toBe(true);
      fireEvent.click(await screen.findByRole('checkbox', { name: 'Оля' }));
    }
    fireEvent.click(submit);
    fireEvent.click(await screen.findByText('Рывок'));
    expect(saved).toEqual({
      kind,
      goal,
      title: 'Рывок',
      friend_ids: kind === 'personal' ? [] : [8],
    });
    screen.getByText(detail);
    screen.getByText(
      new RegExp(`${kind === 'personal' ? 1 : kind === 'race' ? 2 : 3} из ${goal} трениров`),
    );
  },
);
it.each([true, false])('handles challenge invite via bell, accept=%s', async (accept) => {
  const fallback = api.getMockImplementation()!;
  let answered: boolean | undefined;
  api.mockImplementation(async (path, options) => {
    if (
      path === '/api/social/motivation/challenges/72/respond/' &&
      options.method === 'POST'
    ) {
      answered = JSON.parse(options.body).accept;
      return {};
    }
    if (path.endsWith('motivation/?week=0'))
      return {
        ...motivation,
        challenges:
          answered === false
            ? []
            : [
                {
                  ...game,
                  title: 'Вместе',
                  kind: 'team',
                  goal: 10,
                  status: answered ? 'active' : 'invited',
                },
              ],
      };
    return fallback(path, options);
  });
  renderSocial();
  fireEvent.click(await screen.findByLabelText('Уведомления (3)'));
  screen.getByText(/Вместе/);
  fireEvent.click(screen.getByText(accept ? 'Принять' : 'Отклонить'));
  await screen.findByLabelText('Уведомления (2)');
  expect(answered).toBe(accept);
  if (accept) await screen.findByText('Вклад команды');
  else expect(screen.queryByText(/Вместе/)).toBeNull();
});
it('shows own awards and opens the earned detail from the weekly hero', async () => {
  renderSocial();
  compete();
  fireEvent.click(await screen.findByText(/Награды/));
  await screen.findByText('Мои достижения');
  fireEvent.click(screen.getByText('Первая сотня'));
  screen.getByText('Сто занятий');
});
const widget = {
  planned_sets: 10,
  completed_sets: 8,
  total_reps: 72,
  comparison: {
    previous_date: '2026-12-04',
    current_load: 1500,
    previous_load: 2000,
    delta_percent: -25,
    partial: true,
  },
  rows: [],
  recommendations: [],
};
it('shows a partial widget comparison and ordered breakdown without owner advice for friends', async () => {
  const normal = api.getMockImplementation()!;
  const day = { ...feedItem, widget, show_weights: true, show_tonnage: true };
  api.mockImplementation(async (p, o) => {
    if (p === '/api/social/feed/') return { results: [day] };
    if (p === '/api/social/workouts/41/')
      return {
        ...day,
        sets: [],
        widget: {
          ...widget,
          rows: [
            {
              name: 'Тяга',
              current: '45 кг × 10',
              previous: '40 кг × 10',
              badge: 'вес ↑',
            },
            { name: 'Выпады', current: '8 повт.', previous: null, badge: null },
          ],
          recommendations: ['Секрет'],
        },
      };
    return normal(p, o);
  });
  renderSocial();
  fireEvent.click(await screen.findByText('Разбор по упражнениям'));
  await screen.findByText('вес ↑');
  const post = within(screen.getByRole('article'));
  post.getByText('8 / 10');
  post.getByText('-25%');
  post.getByText(/общим упражнениям/);
  const rows = screen.getByRole('list', { name: 'Подходы' }).textContent!;
  expect(rows.indexOf('Тяга')).toBeLessThan(rows.indexOf('Выпады'));
  expect(rows).toContain('40 кг × 10');
  expect(rows).toContain('45 кг × 10');
  expect(screen.queryByText('Секрет')).toBeNull();
});
it('redacts own widget, keeps advice in detail only and restores widget after photo removal', async () => {
  const normal = api.getMockImplementation()!;
  const day = {
    ...feedItem,
    owner: { id: 1, display_name: 'Маша' },
    published: true,
    audience: 'friends',
    show_weights: false,
    show_tonnage: false,
    widget,
    photo_url: '/api/social/workouts/41/photo/',
    record: { exercise_name: 'Тяга', weight: 140, reps: 3 },
  };
  vi.stubGlobal(
    'fetch',
    vi.fn(async () => new Response(new Blob(['jpeg']))),
  );
  api.mockImplementation(async (p, o) => {
    if (p === '/api/social/feed/') return { results: [{ ...day }] };
    if (p.includes('publications/2026') || p === '/api/social/workouts/41/') {
      if (o.method === 'PUT') Object.assign(day, { photo_url: null });
      return {
        ...day,
        sets: [],
        widget: {
          ...widget,
          rows: [{ name: 'Тяга', current: '3 × 10', previous: null, badge: null }],
          recommendations: ['Совет автору'],
        },
      };
    }
    return normal(p, o);
  });
  renderSocial();
  await screen.findByAltText('Фото тренировки');
  expect(screen.queryByText('Разбор по упражнениям')).toBeNull();
  fireEvent.click(screen.getByText('Изменить'));
  fireEvent.click(await screen.findByText('Удалить фото'));
  const preview = screen.getByLabelText('Предпросмотр публикации');
  expect(preview.textContent).toContain('повторений');
  expect(preview.textContent).not.toMatch(/Совет автору|кг|25%/);
  fireEvent.click(screen.getByText('Сохранить публикацию'));
  fireEvent.click(await screen.findByText('Разбор по упражнениям'));
  await screen.findByText('Совет автору');
  expect(screen.getByRole('dialog').textContent).not.toMatch(/кг|25%|Предыдущая|ранее/);
  expect(screen.queryByAltText('Фото тренировки')).toBeNull();
});
it('does not claim plan completion when a legacy day has no plan', async () => {
  const normal = api.getMockImplementation()!;
  api.mockImplementation(async (p, o) =>
    p === '/api/social/feed/'
      ? {
          results: [
            {
              ...feedItem,
              completion_percent: 100,
              widget: { ...widget, comparison: null, planned_sets: null },
            },
          ],
        }
      : normal(p, o),
  );
  renderSocial();
  const post = await screen.findByRole('article');
  expect(post.textContent).not.toMatch(/План выполнен|по плану|8 \/ 0/);
  within(post).getByText('Тренировка завершена');
});
