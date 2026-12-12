"use client";

import { useEffect, useMemo, useState } from "react";
import useSWR from "swr";

import { Button } from "@/components/ui/Button";
import { Input } from "@/components/ui/Input";
import { Modal } from "@/components/ui/Modal";
import { apiFetch } from "@/lib/api";
import { useAuth } from "@/state/AuthContext";

import { SocialAvatar } from "./SocialAvatar";
import {
  FeedItem,
  FollowRequest,
  SocialComment,
  SocialNotification,
  SocialProfile,
  WorkoutDetail,
  listFrom,
} from "./types";

const tabs = [
  ["feed", "Лента"],
  ["people", "Люди"],
  ["connections", "Связи"],
  ["notifications", "Уведомления"],
  ["profile", "Мой профиль"],
] as const;

type Tab = (typeof tabs)[number][0];

type NotificationsPayload = { unread_count?: number; results?: SocialNotification[] } | SocialNotification[];

const formatTonnage = (value: number) => `${new Intl.NumberFormat("ru-RU").format(value)} кг`;

function setLabel(set: { reps?: number | null; weight?: number | null; duration_seconds?: number | null; distance?: number | null }) {
  if (set.duration_seconds) return `${set.duration_seconds} сек`;
  if (set.distance) return `${set.distance} м`;
  if (set.reps != null && set.weight != null) return `${set.reps} × ${set.weight} кг`;
  if (set.reps != null) return `${set.reps} повторений`;
  return "Подход";
}

function FeedCard({ item, token, onOpen }: { item: FeedItem; token: string; onOpen: () => void }) {
  const [liked, setLiked] = useState(item.liked_by_me);
  const [likeCount, setLikeCount] = useState(item.like_count);
  const [saving, setSaving] = useState(false);

  const toggleLike = async () => {
    setSaving(true);
    try {
      const result = await apiFetch<{ liked_by_me?: boolean; like_count?: number }>(
        `/api/social/workouts/${item.id}/like/`,
        { method: liked ? "DELETE" : "POST", token },
      );
      setLiked(result.liked_by_me ?? !liked);
      setLikeCount(result.like_count ?? likeCount + (liked ? -1 : 1));
    } finally {
      setSaving(false);
    }
  };

  return (
    <article className="rounded-3xl border border-slate-200 bg-white p-4 shadow-sm dark:border-slate-700 dark:bg-slate-900 sm:p-5">
      <div className="flex items-center gap-3">
        <SocialAvatar displayName={item.owner.display_name} avatarUrl={item.owner.avatar_url} />
        <div className="min-w-0 flex-1">
          <h2 className="truncate font-semibold text-slate-900 dark:text-slate-100">{item.owner.display_name}</h2>
          <time className="text-xs text-slate-500" dateTime={item.date}>{new Date(`${item.date}T12:00:00`).toLocaleDateString("ru-RU")}</time>
        </div>
      </div>
      <button type="button" className="mt-4 block w-full text-left" onClick={onOpen} aria-label={`Открыть тренировку ${item.owner.display_name}`}>
        <p className="font-semibold text-slate-900 dark:text-slate-100">{item.program_name} · {item.day_name}</p>
        <div className="mt-2 flex flex-wrap gap-2">
          {item.muscles.map((muscle) => <span key={muscle} className="rounded-full bg-primary/10 px-2.5 py-1 text-xs text-primary">{muscle}</span>)}
        </div>
        <div className="mt-4 grid grid-cols-2 gap-3 text-sm text-slate-600 dark:text-slate-300">
          <span>{item.set_count} подходов</span>
          <span>{formatTonnage(item.tonnage)}</span>
        </div>
      </button>
      <div className="mt-4 flex items-center gap-2 border-t border-slate-100 pt-3 dark:border-slate-800">
        <button type="button" disabled={saving} onClick={toggleLike} aria-label={liked ? "Убрать отметку Нравится" : "Поставить отметку Нравится"} aria-pressed={liked} className="min-h-11 rounded-xl px-3 text-sm font-medium text-slate-600 hover:bg-primary/10 hover:text-primary dark:text-slate-300">
          {liked ? "♥" : "♡"} {likeCount}
        </button>
        <button type="button" onClick={onOpen} className="min-h-11 rounded-xl px-3 text-sm font-medium text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800" aria-label={`Открыть комментарии, ${item.comment_count}`}>
          Комментарии {item.comment_count}
        </button>
      </div>
    </article>
  );
}

function WorkoutDialog({ workout, token, onClose }: { workout: FeedItem | null; token: string; onClose: () => void }) {
  const detailKey = workout ? `/api/social/workouts/${workout.id}/` : null;
  const commentsKey = workout ? `/api/social/workouts/${workout.id}/comments/` : null;
  const { data: detail, error: detailError } = useSWR<WorkoutDetail>(detailKey, (path: string) => apiFetch(path, { token }));
  const { data: commentsPayload, mutate: mutateComments } = useSWR<SocialComment[] | { results?: SocialComment[] }>(commentsKey, (path: string) => apiFetch(path, { token }));
  const [commentText, setCommentText] = useState("");
  const [savingComment, setSavingComment] = useState(false);
  const comments = listFrom(commentsPayload);

  const addComment = async () => {
    const text = commentText.trim();
    if (!workout || !text) return;
    setSavingComment(true);
    try {
      const created = await apiFetch<SocialComment>(`/api/social/workouts/${workout.id}/comments/`, { method: "POST", token, body: JSON.stringify({ text }) });
      await mutateComments([...comments, created], false);
      setCommentText("");
    } finally {
      setSavingComment(false);
    }
  };

  const deleteComment = async (comment: SocialComment) => {
    await apiFetch(`/api/social/comments/${comment.id}/`, { method: "DELETE", token });
    await mutateComments(comments.filter((item) => item.id !== comment.id), false);
  };

  return (
    <Modal open={Boolean(workout)} onClose={onClose} title={workout ? `Тренировка ${workout.owner.display_name}` : "Тренировка"} className="max-w-3xl">
      {!detail && !detailError && <p role="status" className="py-8 text-center text-slate-500">Загружаем тренировку…</p>}
      {detailError && <p role="alert" className="rounded-xl bg-red-50 p-3 text-sm text-red-700">Не удалось загрузить тренировку.</p>}
      {detail && (detail.private || detail.can_view === false) && <p className="rounded-xl bg-slate-100 p-4 text-slate-600">Этот профиль закрыт.</p>}
      {detail && detail.can_view !== false && !detail.private && (
        <div className="space-y-5">
          <div className="space-y-3">
            {(detail.exercises ?? []).map((exercise, index) => (
              <section key={exercise.id ?? `${exercise.name}-${index}`} className="rounded-2xl bg-slate-50 p-4 dark:bg-slate-800">
                <h3 className="font-semibold">{exercise.name}</h3>
                <ul className="mt-2 space-y-1 text-sm text-slate-600 dark:text-slate-300">
                  {exercise.sets.map((set, setIndex) => <li key={setIndex}>{setIndex + 1}. {setLabel(set)}</li>)}
                </ul>
              </section>
            ))}
          </div>
          <section aria-labelledby="social-comments-title">
            <h3 id="social-comments-title" className="font-semibold">Комментарии</h3>
            <div className="mt-3 flex gap-2">
              <textarea value={commentText} onChange={(event) => setCommentText(event.target.value)} aria-label="Новый комментарий" className="form-textarea min-h-11 flex-1 text-sm" placeholder="Поддержите автора" />
              <Button onClick={addComment} loading={savingComment} disabled={!commentText.trim()} aria-label="Добавить комментарий">Отправить</Button>
            </div>
            <div className="mt-3 space-y-3">
              {comments.length === 0 && <p className="text-sm text-slate-500">Комментариев пока нет.</p>}
              {comments.map((comment) => (
                <div key={comment.id} className="flex gap-3 rounded-2xl border border-slate-100 p-3 dark:border-slate-800">
                  <SocialAvatar size="sm" displayName={comment.author.display_name} avatarUrl={comment.author.avatar_url} />
                  <div className="min-w-0 flex-1"><p className="text-sm font-semibold">{comment.author.display_name}</p><p className="text-sm text-slate-600 dark:text-slate-300">{comment.text ?? comment.body}</p></div>
                  {comment.can_delete && <button type="button" onClick={() => deleteComment(comment)} aria-label={`Удалить комментарий ${comment.text ?? comment.body ?? ""}`} className="min-h-11 self-start rounded-xl px-3 text-sm text-red-600 hover:bg-red-50">Удалить</button>}
                </div>
              ))}
            </div>
          </section>
        </div>
      )}
    </Modal>
  );
}

function PeopleSection({ token }: { token: string }) {
  const [query, setQuery] = useState("");
  const key = query.trim().length >= 3 ? `/api/social/users/?q=${encodeURIComponent(query.trim())}` : null;
  const { data, error, isLoading } = useSWR<SocialProfile[] | { results?: SocialProfile[] }>(key, (path: string) => apiFetch(path, { token }));
  const [people, setPeople] = useState<SocialProfile[]>([]);
  const [savingId, setSavingId] = useState<number | null>(null);

  useEffect(() => {
    setPeople(listFrom(data));
  }, [data]);

  const toggleFollow = async (person: SocialProfile) => {
    if (person.follow_requested) return;
    setSavingId(person.id);
    try {
      const method = person.is_following ? "DELETE" : "POST";
      const result = await apiFetch<Partial<SocialProfile>>(`/api/social/users/${person.id}/follow/`, { method, token });
      setPeople((current) => current.map((item) => item.id === person.id ? {
        ...item,
        is_following: result.is_following ?? (method === "POST" && !result.follow_requested),
        follow_requested: result.follow_requested ?? false,
      } : item));
    } finally {
      setSavingId(null);
    }
  };

  return (
    <section className="space-y-4" aria-label="Поиск людей">
      <div className="rounded-3xl bg-white p-4 shadow-sm dark:bg-slate-900">
        <Input type="search" label="Поиск людей" aria-label="Поиск людей" value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Минимум 3 символа" />
        {query.trim().length > 0 && query.trim().length < 3 && <p className="text-sm text-slate-500">Введите ещё {3 - query.trim().length} симв.</p>}
      </div>
      {isLoading && <p role="status" className="py-8 text-center text-slate-500">Ищем людей…</p>}
      {error && <p role="alert" className="rounded-2xl bg-red-50 p-4 text-red-700">Не удалось выполнить поиск.</p>}
      {key && !isLoading && !error && people.length === 0 && <p className="rounded-2xl bg-white p-6 text-center text-slate-500 dark:bg-slate-900">Никого не нашли.</p>}
      <div className="grid gap-3 sm:grid-cols-2">
        {people.map((person) => (
          <article key={person.id} className="flex items-center gap-3 rounded-2xl border border-slate-200 bg-white p-4 dark:border-slate-700 dark:bg-slate-900">
            <SocialAvatar displayName={person.display_name} avatarUrl={person.avatar_url} />
            <div className="min-w-0 flex-1"><p className="truncate font-semibold">{person.display_name}</p>{person.bio && <p className="truncate text-xs text-slate-500">{person.bio}</p>}</div>
            <Button
              variant={person.is_following ? "ghost" : "secondary"}
              disabled={savingId === person.id || person.follow_requested}
              onClick={() => toggleFollow(person)}
              aria-label={person.follow_requested ? `Заявка отправлена ${person.display_name}` : person.is_following ? `Отписаться от ${person.display_name}` : `Подписаться на ${person.display_name}`}
              className="shrink-0 px-3"
            >
              {person.follow_requested ? "Ожидает" : person.is_following ? "Отписаться" : "Подписаться"}
            </Button>
          </article>
        ))}
      </div>
    </section>
  );
}

function ConnectionsSection({ token }: { token: string }) {
  const [section, setSection] = useState<"followers" | "following" | "requests">("followers");
  const followers = useSWR<SocialProfile[] | { results?: SocialProfile[] }>("/api/social/followers/", (path: string) => apiFetch(path, { token }));
  const following = useSWR<SocialProfile[] | { results?: SocialProfile[] }>("/api/social/following/", (path: string) => apiFetch(path, { token }));
  const requests = useSWR<FollowRequest[] | { results?: FollowRequest[] }>("/api/social/follow-requests/", (path: string) => apiFetch(path, { token }));
  const [requestItems, setRequestItems] = useState<FollowRequest[]>([]);

  useEffect(() => setRequestItems(listFrom(requests.data)), [requests.data]);

  const answerRequest = async (request: FollowRequest, action: "accept" | "reject") => {
    await apiFetch(`/api/social/follow-requests/${request.id}/${action}/`, { method: "POST", token });
    setRequestItems((current) => current.filter((item) => item.id !== request.id));
  };

  const users = section === "followers" ? listFrom(followers.data) : listFrom(following.data);
  const loading = section === "followers" ? followers.isLoading : section === "following" ? following.isLoading : requests.isLoading;
  const error = section === "followers" ? followers.error : section === "following" ? following.error : requests.error;

  return (
    <section className="space-y-4">
      <div role="tablist" aria-label="Подписки и заявки" className="flex gap-2 rounded-2xl bg-white p-2 dark:bg-slate-900">
        {([['followers', 'Подписчики'], ['following', 'Подписки'], ['requests', 'Заявки']] as const).map(([id, label]) => (
          <button key={id} role="tab" aria-selected={section === id} onClick={() => setSection(id)} className={`min-h-11 flex-1 rounded-xl px-2 text-sm font-semibold ${section === id ? "bg-primary/10 text-primary" : "text-slate-500"}`}>{label}</button>
        ))}
      </div>
      {loading && <p role="status" className="py-8 text-center text-slate-500">Загружаем связи…</p>}
      {error && <p role="alert" className="rounded-2xl bg-red-50 p-4 text-red-700">Не удалось загрузить список.</p>}
      {!loading && !error && section !== "requests" && users.length === 0 && <p className="rounded-2xl bg-white p-6 text-center text-slate-500 dark:bg-slate-900">Список пока пуст.</p>}
      {!loading && !error && section === "requests" && requestItems.length === 0 && <p className="rounded-2xl bg-white p-6 text-center text-slate-500 dark:bg-slate-900">Новых заявок нет.</p>}
      <div className="grid gap-3 sm:grid-cols-2">
        {section !== "requests" && users.map((person) => (
          <article key={person.id} className="flex items-center gap-3 rounded-2xl bg-white p-4 shadow-sm dark:bg-slate-900">
            <SocialAvatar displayName={person.display_name} avatarUrl={person.avatar_url} />
            <p className="font-semibold">{person.display_name}</p>
          </article>
        ))}
        {section === "requests" && requestItems.map((request) => {
          const person = request.from_user ?? request.requester ?? request.user;
          if (!person) return null;
          return (
            <article key={request.id} className="rounded-2xl bg-white p-4 shadow-sm dark:bg-slate-900">
              <div className="flex items-center gap-3"><SocialAvatar displayName={person.display_name} avatarUrl={person.avatar_url} /><p className="font-semibold">{person.display_name}</p></div>
              <div className="mt-3 flex gap-2">
                <Button onClick={() => answerRequest(request, "accept")} aria-label={`Принять заявку ${person.display_name}`}>Принять</Button>
                <Button variant="ghost" onClick={() => answerRequest(request, "reject")} aria-label={`Отклонить заявку ${person.display_name}`}>Отклонить</Button>
              </div>
            </article>
          );
        })}
      </div>
    </section>
  );
}

function NotificationsSection({
  token,
  payload,
  onRead,
}: {
  token: string;
  payload?: NotificationsPayload;
  onRead: (next: NotificationsPayload) => void;
}) {
  const notifications = listFrom(payload);
  const unread = Array.isArray(payload) ? notifications.filter((item) => !item.is_read).length : payload?.unread_count ?? 0;
  const [saving, setSaving] = useState(false);

  const markRead = async () => {
    setSaving(true);
    try {
      await apiFetch("/api/social/notifications/read/", { method: "POST", token });
      onRead({ unread_count: 0, results: notifications.map((item) => ({ ...item, is_read: true })) });
    } finally {
      setSaving(false);
    }
  };

  return (
    <section className="space-y-4">
      <div className="flex items-center justify-between gap-3">
        <h2 className="text-lg font-semibold">Уведомления</h2>
        {unread > 0 && <Button variant="secondary" loading={saving} onClick={markRead} aria-label="Отметить все уведомления прочитанными">Прочитать все</Button>}
      </div>
      {notifications.length === 0 && <p className="rounded-2xl bg-white p-6 text-center text-slate-500 dark:bg-slate-900">Уведомлений пока нет.</p>}
      <div className="space-y-3">
        {notifications.map((notification) => (
          <article key={notification.id} className={`flex gap-3 rounded-2xl border p-4 ${notification.is_read ? "border-slate-200 bg-white dark:border-slate-700 dark:bg-slate-900" : "border-primary/20 bg-primary/5"}`}>
            {notification.actor && <SocialAvatar displayName={notification.actor.display_name} avatarUrl={notification.actor.avatar_url} />}
            <div className="min-w-0"><p className="text-sm font-medium">{notification.message ?? notification.text}</p><time className="mt-1 block text-xs text-slate-500">{new Date(notification.created_at).toLocaleString("ru-RU")}</time></div>
          </article>
        ))}
      </div>
    </section>
  );
}

function ProfileSection({
  token,
  profile,
  privacy,
  onProfileChange,
  onPrivacyChange,
}: {
  token: string;
  profile?: SocialProfile;
  privacy?: { is_private?: boolean };
  onProfileChange: (profile: SocialProfile) => void;
  onPrivacyChange: (privacy: { is_private: boolean }) => void;
}) {
  const [isPrivate, setIsPrivate] = useState(false);
  const [file, setFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<string | null>(null);
  const [avatarError, setAvatarError] = useState<string | null>(null);
  const [savingAvatar, setSavingAvatar] = useState(false);

  useEffect(() => setIsPrivate(Boolean(privacy?.is_private)), [privacy]);
  useEffect(() => () => { if (preview) URL.revokeObjectURL(preview); }, [preview]);

  const changePrivacy = async (next: boolean) => {
    setIsPrivate(next);
    try {
      const result = await apiFetch<{ is_private?: boolean }>("/api/social/privacy/", { method: "PATCH", token, body: JSON.stringify({ is_private: next }) });
      const value = result.is_private ?? next;
      setIsPrivate(value);
      onPrivacyChange({ is_private: value });
    } catch (error) {
      setIsPrivate(!next);
    }
  };

  const chooseAvatar = (next?: File) => {
    setAvatarError(null);
    setFile(null);
    if (preview) URL.revokeObjectURL(preview);
    setPreview(null);
    if (!next) return;
    if (!["image/jpeg", "image/png", "image/webp"].includes(next.type)) {
      setAvatarError("Поддерживаются JPG, PNG и WebP.");
      return;
    }
    if (next.size > 5 * 1024 * 1024) {
      setAvatarError("Размер аватара не должен превышать 5 МБ.");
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
      body.append("avatar", file);
      const result = await apiFetch<{ avatar_url?: string | null }>("/api/social/avatar/", { method: "POST", token, body });
      onProfileChange({ ...profile, avatar_url: result.avatar_url ?? profile.avatar_url });
      setFile(null);
      if (preview) URL.revokeObjectURL(preview);
      setPreview(null);
    } catch (error) {
      setAvatarError(error instanceof Error ? error.message : "Не удалось загрузить аватар.");
    } finally {
      setSavingAvatar(false);
    }
  };

  const deleteAvatar = async () => {
    if (!profile) return;
    setSavingAvatar(true);
    try {
      await apiFetch("/api/social/avatar/", { method: "DELETE", token });
      onProfileChange({ ...profile, avatar_url: null });
    } finally {
      setSavingAvatar(false);
    }
  };

  if (!profile) return <p role="status" className="py-10 text-center text-slate-500">Загружаем профиль…</p>;

  return (
    <section className="space-y-4">
      <div className="rounded-3xl bg-white p-5 shadow-sm dark:bg-slate-900">
        <div className="flex flex-col items-center gap-4 sm:flex-row sm:items-start">
          {preview ? <img src={preview} alt="Предпросмотр аватара" className="h-24 w-24 rounded-full object-cover" /> : <SocialAvatar size="xl" displayName={profile.display_name} avatarUrl={profile.avatar_url} />}
          <div className="min-w-0 flex-1 text-center sm:text-left">
            <h2 className="text-xl font-semibold">{profile.display_name}</h2>
            <div className="mt-3 flex flex-wrap justify-center gap-2 text-sm text-slate-600 dark:text-slate-300 sm:justify-start">
              <span className="rounded-full bg-slate-100 px-3 py-1 dark:bg-slate-800">{profile.workout_count ?? 0} тренировок</span>
              <span className="rounded-full bg-slate-100 px-3 py-1 dark:bg-slate-800">{profile.followers_count ?? 0} подписчика</span>
              <span className="rounded-full bg-slate-100 px-3 py-1 dark:bg-slate-800">{profile.following_count ?? 0} подписок</span>
            </div>
            <div className="mt-4 flex flex-wrap justify-center gap-2 sm:justify-start">
              <label className="ui-button inline-flex min-h-11 cursor-pointer items-center rounded-xl border border-primary/20 bg-primary/10 px-4 py-2 text-sm font-semibold text-primary">
                Выбрать фото
                <input className="sr-only" type="file" accept="image/jpeg,image/png,image/webp" aria-label="Загрузить аватар" onChange={(event) => chooseAvatar(event.target.files?.[0])} />
              </label>
              {file && <Button loading={savingAvatar} onClick={uploadAvatar} aria-label="Сохранить аватар">Сохранить</Button>}
              {profile.avatar_url && <Button variant="ghost" disabled={savingAvatar} onClick={deleteAvatar} aria-label="Удалить аватар">Удалить</Button>}
            </div>
            {avatarError && <p role="alert" className="mt-2 text-sm text-red-600">{avatarError}</p>}
          </div>
        </div>
      </div>
      <div className="rounded-3xl bg-white p-5 shadow-sm dark:bg-slate-900">
        <label className="flex min-h-12 cursor-pointer items-center justify-between gap-4">
          <span><strong className="block">Закрытый профиль</strong><span className="text-sm text-slate-500">Новые подписчики будут отправлять заявки.</span></span>
          <input type="checkbox" aria-label="Закрытый профиль" checked={isPrivate} onChange={(event) => void changePrivacy(event.target.checked)} className="h-5 w-5 accent-primary" />
        </label>
      </div>
    </section>
  );
}

export function SocialPage() {
  const { token, user } = useAuth();
  const [activeTab, setActiveTab] = useState<Tab>("feed");
  const [selectedWorkout, setSelectedWorkout] = useState<FeedItem | null>(null);
  const { data: feedPayload, error, isLoading } = useSWR<FeedItem[] | { results?: FeedItem[] }>(token ? "/api/social/feed/" : null, (path: string) => apiFetch(path, { token }));
  const { data: notifications, mutate: mutateNotifications } = useSWR<NotificationsPayload>(token ? "/api/social/notifications/" : null, (path: string) => apiFetch(path, { token }));
  const { data: profile, mutate: mutateProfile } = useSWR<SocialProfile>(user ? `/api/social/profile/${user.id}/` : null, (path: string) => apiFetch(path, { token }));
  const { data: privacy, mutate: mutatePrivacy } = useSWR<{ is_private?: boolean }>(token ? "/api/social/privacy/" : null, (path: string) => apiFetch(path, { token }));
  const feed = listFrom(feedPayload);
  const unread = useMemo(() => Array.isArray(notifications) ? notifications.filter((item: any) => !item.is_read).length : notifications?.unread_count ?? 0, [notifications]);

  if (!token || !user) return null;

  return (
    <main className="mx-auto w-full max-w-5xl space-y-5">
      <header className="ui-page-heading">
        <p className="text-sm uppercase tracking-widest text-primary">Сообщество</p>
        <h1 className="text-3xl font-semibold">Социальная лента</h1>
        <p className="text-slate-600 dark:text-slate-300">Делитесь прогрессом и поддерживайте друзей.</p>
      </header>
      <div className="-mx-1 overflow-x-auto px-1 pb-1">
        <div role="tablist" aria-label="Разделы сообщества" className="flex min-w-max gap-2">
          {tabs.map(([id, label]) => (
            <button key={id} role="tab" aria-selected={activeTab === id} onClick={() => setActiveTab(id)} className={`min-h-11 rounded-full px-4 text-sm font-semibold ${activeTab === id ? "bg-primary text-white" : "bg-white text-slate-600 shadow-sm dark:bg-slate-900 dark:text-slate-300"}`}>
              {label}{id === "notifications" && unread > 0 ? ` (${unread})` : ""}
            </button>
          ))}
        </div>
      </div>
      {activeTab === "feed" && (
        <section aria-label="Лента тренировок" className="grid gap-4 lg:grid-cols-2">
          {isLoading && <p role="status" className="col-span-full py-10 text-center text-slate-500">Загружаем ленту…</p>}
          {error && <p role="alert" className="col-span-full rounded-2xl bg-red-50 p-4 text-red-700">Не удалось загрузить ленту.</p>}
          {!isLoading && !error && feed.length === 0 && <p className="col-span-full rounded-2xl bg-white p-8 text-center text-slate-500 dark:bg-slate-900">В ленте пока нет тренировок.</p>}
          {feed.map((item) => <FeedCard key={item.id} item={item} token={token} onOpen={() => setSelectedWorkout(item)} />)}
        </section>
      )}
      {activeTab === "people" && <PeopleSection token={token} />}
      {activeTab === "connections" && <ConnectionsSection token={token} />}
      {activeTab === "notifications" && <NotificationsSection token={token} payload={notifications} onRead={(next) => void mutateNotifications(next, false)} />}
      {activeTab === "profile" && <ProfileSection token={token} profile={profile} privacy={privacy} onProfileChange={(next) => void mutateProfile(next, false)} onPrivacyChange={(next) => void mutatePrivacy(next, false)} />}
      {activeTab !== "feed" && activeTab !== "people" && activeTab !== "connections" && activeTab !== "notifications" && activeTab !== "profile" && <section className="rounded-3xl bg-white p-6 text-slate-500 dark:bg-slate-900">Раздел готовится.</section>}
      <WorkoutDialog workout={selectedWorkout} token={token} onClose={() => setSelectedWorkout(null)} />
    </main>
  );
}
