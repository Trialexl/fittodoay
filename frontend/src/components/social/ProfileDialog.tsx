import {Publications} from './Publication';
import {Invite} from './Invite';
import { useEffect, useState } from 'react';
import useSWR,{useSWRConfig} from 'swr';
import {Audience,Toggle} from './Visibility';
import { useAuth } from '@/state/AuthContext';
import { Button } from '@/components/ui/Button';
import { Input } from '@/components/ui/Input';
import { Modal } from '@/components/ui/Modal';
import { apiFetch } from '@/lib/api';
import { SocialAvatar } from './SocialAvatar';
import { count, muted } from './common';
import { Follow,RelationshipAction,Blacklist } from './Friends';
import type { Privacy, Profile } from './types';

function AvatarEditor({
  profile,
  change,
}: {
  profile: Profile;
  change: (avatar: string | null) => void;
}) {
  const { token } = useAuth();
  const [savingAvatar, setSavingAvatar] = useState(false);
  const [file, setFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<string | null>(null);
  const [avatarError, setAvatarError] = useState<string | null>(null);
  useEffect(
    () => () => {
      if (preview) URL.revokeObjectURL(preview);
    },
    [preview],
  );
  const chooseAvatar = (next?: File) => {
    setAvatarError(null);
    setFile(null);

    setPreview(null);
    if (!next) return;
    if (!['image/jpeg', 'image/png', 'image/webp'].includes(next.type)) {
      setAvatarError('Поддерживаются JPG, PNG и WebP.');
      return;
    }
    if (next.size > 5 * 1024 * 1024) {
      setAvatarError('Размер аватара не должен превышать 5 МБ.');
      return;
    }
    setFile(next);
    setPreview(URL.createObjectURL(next));
  };

  const uploadAvatar = async () => {
    if (!file || !profile) return;
    setSavingAvatar(true);
    try {
      const body = new FormData();
      body.append('avatar', file);
      const result = await apiFetch<{ avatar_url?: string | null }>(
        '/api/social/avatar/',
        { method: 'POST', token, body },
      );
      if (result.avatar_url) change(result.avatar_url + '?v=' + Date.now());
      setFile(null);

      setPreview(null);
    } catch (error) {
      setAvatarError(
        error instanceof Error ? error.message : 'Не удалось загрузить аватар.',
      );
    } finally {
      setSavingAvatar(false);
    }
  };

  const deleteAvatar = async () => {
    if (!profile) return;
    setSavingAvatar(true);
    try {
      await apiFetch('/api/social/avatar/', { method: 'DELETE', token });
      change(null);
      chooseAvatar();
    } catch {
      setAvatarError('Не удалось удалить аватар.');
    } finally {
      setSavingAvatar(false);
    }
  };
  return (
    <div className="flex flex-col items-center gap-2">
      {preview ? (
        // eslint-disable-next-line @next/next/no-img-element
        <img
          src={preview}
          alt="Предпросмотр аватара"
          className="h-24 w-24 rounded-full object-cover"
        />
      ) : (
        <SocialAvatar
          size="xl"
          displayName={profile.display_name}
          avatarUrl={profile.avatar_url}
        />
      )}
      <div className="mt-4 flex flex-wrap justify-center gap-2 sm:justify-start">
        <label className="ui-button inline-flex min-h-11 cursor-pointer items-center rounded-xl border border-primary/20 bg-primary/10 px-4 py-2 text-sm font-semibold text-primary">
          Выбрать фото
          <input
            className="sr-only"
            disabled={savingAvatar}
            type="file"
            accept="image/jpeg,image/png,image/webp"
            aria-label="Загрузить аватар"
            onChange={(event) => {
              chooseAvatar(event.target.files?.[0]);
              event.target.value = '';
            }}
          />
        </label>
        {file && (
          <Button
            loading={savingAvatar}
            onClick={uploadAvatar}
            aria-label="Сохранить аватар"
          >
            Сохранить
          </Button>
        )}
        {profile.avatar_url && (
          <Button
            variant="ghost"
            disabled={savingAvatar}
            onClick={deleteAvatar}
            aria-label="Удалить аватар"
          >
            Удалить
          </Button>
        )}
      </div>
      {avatarError && (
        <p role="alert" className="mt-2 text-sm text-red-600">
          {avatarError}
        </p>
      )}
    </div>
  );
}
function Editor({
  initial,
  saved,
}: {
  initial: Privacy;
  saved: (value: Privacy) => void;
}) {
  const { token } = useAuth();
  const {mutate:refresh}=useSWRConfig();const [hideAll,setHideAll]=useState(false);const [form, setForm] = useState(initial);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [done, setDone] = useState(false);
  function edit(values: Partial<Privacy>) {
    setForm({ ...form, ...values });
    setError('');
    setDone(false);
  }
  const badNick = !!form.nickname && !/^[a-zA-Z0-9_]{3,30}$/.test(form.nickname);
  const badName = form.display_name.includes('@');
  async function save() {
    setBusy(true);
    setError('');
    setDone(false);
    try {
      const result = await apiFetch<Privacy>('/api/social/privacy/', {
        token,
        method: 'PATCH',
        body: JSON.stringify({
          display_name: form.display_name.trim(),
          nickname: form.nickname || null,
          follow_policy: form.follow_policy,
          workout_visibility: hideAll || form.workout_visibility!==initial.workout_visibility?form.workout_visibility:undefined,
 auto_publish:form.auto_publish,show_weights:form.show_weights,show_tonnage:form.show_tonnage,notify_workouts:form.notify_workouts,
        }),
      });
      if(hideAll)void refresh(k=>typeof k==='string'&&/^\/api\/social\/(publications|feed|workouts)\//.test(k),undefined,{revalidate:true});setHideAll(false);saved(result);
      setForm(result);
      setDone(true);
    } catch (e) {
      const fields = (e as { payload?: { nickname?: string[]; display_name?: string[] } })
        .payload;
      setError(
        fields?.nickname?.[0] ||
          fields?.display_name?.[0] ||
          'Не удалось сохранить профиль. Попробуйте ещё раз.',
      );
    } finally {
      setBusy(false);
    }
  }
  return (
    <fieldset disabled={busy} className="min-w-0 space-y-3 border-t pt-4">
      <Input
        label="Публичное имя"
        maxLength={100}
        value={form.display_name}
        error={badName ? 'Введите имя без @' : undefined}
        onChange={(e) => edit({ display_name: e.target.value })}
      />
      <Input
        label="Никнейм"
        maxLength={30}
        autoCapitalize="none"
        value={form.nickname ?? ''}
        onChange={(e) => edit({ nickname: e.target.value })}
      />
      <p className={badNick ? 'text-sm text-red-500' : muted}>
        Необязательно. От 3 до 30 символов: латинские буквы, цифры и _.
      </p>
<Audience value={form.workout_visibility} friends={initial.friends_count} change={v=>{setHideAll(v==='nobody');edit(v==='nobody'?{workout_visibility:v,auto_publish:false}:{workout_visibility:v})}}/>
 {form.workout_visibility==='nobody'&&initial.workout_visibility==='nobody'&&<Toggle label="Скрыть все публикации" checked={hideAll} change={v=>{setHideAll(v);edit({auto_publish:false})}}/>}
 {hideAll?<p role="alert">Сохранение скроет все публикации, включая архив. Обратно их можно открыть только вручную.</p>:<p className={muted}>Новые настройки не публикуют прошлые тренировки.</p>}
 <Toggle label="Автопубликация" checked={form.auto_publish} disabled={form.workout_visibility==='nobody'} change={auto_publish=>edit({auto_publish})}/>
 <p className={muted}>Только после полного выполнения. Досрочные тренировки можно опубликовать вручную.</p>
 <Toggle label="Вес в подходах" checked={form.show_weights} change={show_weights=>edit({show_weights})}/>
 <Toggle label="Тоннаж" checked={form.show_tonnage} change={show_tonnage=>edit({show_tonnage})}/>
 <Toggle label="Уведомления о тренировках друзей" checked={form.notify_workouts} change={notify_workouts=>edit({notify_workouts})}/>
       <fieldset>
        <legend className="font-semibold">Новые подписки</legend>
        {(['approval', 'open'] as const).map((value) => (
          <label key={value} className="flex min-h-11 items-center gap-2">
            <input
              type="radio"
              name="policy"
              checked={form.follow_policy === value}
              onChange={() => edit({ follow_policy: value })}
            />
            {value === 'approval' ? 'По заявке' : 'Без подтверждения'}
          </label>
        ))}
      </fieldset>
      {form.follow_policy === 'open' && form.workout_visibility === 'followers' && (
        <p className={muted}>
          Любой пользователь сможет подписаться и увидеть ваши тренировки.
        </p>
      )}
      {done && <p role="status">Изменения сохранены</p>}
      {error && <p role="alert">{error}</p>}
      <Button
        className="w-full"
        loading={busy}
        disabled={badNick || badName}
        onClick={save}
      >
        Сохранить профиль
      </Button>
    </fieldset>
  );
}
export function ProfileDialog({ id, close }: { id: number; close: () => void }) {
  const { user, token, setUser } = useAuth();
  const own = user?.id === id;
  const {
    data: person,
    mutate,
    error,
  } = useSWR<Profile>(`/api/social/profile/${id}/`, (url: string) =>
    apiFetch(url, { token }),
  );
  const privacy = useSWR<Privacy>(own ? '/api/social/privacy/' : null, (url: string) =>
    apiFetch(url, { token }),
  );
  const stats = person?.stats;
  function avatar(avatar_url: string | null) {
    void mutate((current) => current && { ...current, avatar_url }, false);
    if (user && own) {
      const updated = { ...user, avatar_url };
      setUser?.(updated);
      localStorage.setItem('user', JSON.stringify(updated));
    }
  }
  return (
    <Modal
      open
      onClose={close}
      title={own ? 'Мой профиль' : 'Профиль'}
      className="max-w-lg"
    >
      <div className="space-y-4 [overflow-wrap:anywhere]">
        {error ? (
          <p role="alert">Не удалось загрузить профиль.</p>
        ) : !person ? (
          <p>Загрузка…</p>
        ) : (
          <>
            <div className="space-y-2 text-center">
              {own ? (
                <AvatarEditor profile={person} change={avatar} />
              ) : (
                <SocialAvatar
                  size="lg"
                  displayName={person.display_name}
                  avatarUrl={person.avatar_url}
                />
              )}
              <h3 className="text-lg font-semibold">{person.display_name}</h3>
              {person.nickname && <p className={muted}>@{person.nickname}</p>}
              {own?<><Invite/><Blacklist/></>:<><Follow person={person} /><RelationshipAction action="block" person={person} done={close}/></>}
            </div>
            {own&&<Publications/>}
            {stats ? (
              <div className="grid grid-cols-2 gap-2 rounded-xl bg-slate-50 p-3 text-sm dark:bg-slate-800">
                <span>
                  {count(stats.workouts_count, 'тренировка', 'тренировки', 'тренировок')}
                </span>
                <span>
                  {count(stats.likes_received, 'отметка', 'отметки', 'отметок')}{' '}
                  «Нравится»
                </span>
                <span>
                  {count(stats.followers_count, 'подписчик', 'подписчика', 'подписчиков')}
                </span>
                <span>
                  {count(stats.following_count, 'подписка', 'подписки', 'подписок')}
                </span>
              </div>
            ) : (
              <p className={muted}>Статистика недоступна.</p>
            )}
            {own &&
              (privacy.error ? (
                <p role="alert">Не удалось загрузить настройки приватности.</p>
              ) : privacy.data ? (
                <Editor
                  initial={privacy.data}
                  saved={(value) => {
                    void privacy.mutate(value, false);
                    void mutate();
                  }}
                />
              ) : (
                <p>Загрузка настроек…</p>
              ))}
          </>
        )}
      </div>
    </Modal>
  );
}