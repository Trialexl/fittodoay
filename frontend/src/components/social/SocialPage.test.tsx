import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { SWRConfig } from "swr";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { SocialPage } from "./SocialPage";

const api = vi.hoisted(() => vi.fn());
vi.mock("@/lib/api", () => ({ apiFetch: api }));
vi.mock("@/state/AuthContext", () => ({
  useAuth: () => ({
    token: "social-token",
    user: { id: 1, email: "me@example.com", first_name: "Маша", avatar_url: "/me.jpg" },
  }),
}));

const feedItem = {
  id: 41,
  owner: { id: 2, display_name: "Анна", avatar_url: "/anna.jpg" },
  date: "2026-12-11",
  program_name: "Сила",
  day_name: "Ноги",
  set_count: 8,
  tonnage: 2450,
  muscles: ["Квадрицепс", "Ягодицы"],
  like_count: 3,
  comment_count: 1,
  liked_by_me: false,
};

function renderSocial() {
  return render(
    <SWRConfig value={{ provider: () => new Map(), dedupingInterval: 0 }}>
      <SocialPage />
    </SWRConfig>,
  );
}

beforeEach(() => {
  vi.stubGlobal("URL", { ...URL, createObjectURL: vi.fn(() => "blob:preview"), revokeObjectURL: vi.fn() });
  api.mockImplementation((path: string, options?: { method?: string; body?: unknown }) => {
    if (path === "/api/social/feed/") return Promise.resolve([feedItem]);
    if (path === "/api/social/notifications/" && !options?.method) return Promise.resolve({
      unread_count: 2,
      results: [{ id: 21, message: "Анна оценила тренировку", created_at: "2026-12-12T10:00:00Z", is_read: false, actor: { id: 2, display_name: "Анна", avatar_url: "/anna.jpg" } }],
    });
    if (path === "/api/social/notifications/read/" && options?.method === "POST") return Promise.resolve({ unread_count: 0 });
    if (path === "/api/social/profile/1/") return Promise.resolve({
      id: 1,
      display_name: "Маша",
      avatar_url: "/me.jpg",
      followers_count: 4,
      following_count: 5,
      workout_count: 12,
    });
    if (path === "/api/social/privacy/" && !options?.method) return Promise.resolve({ is_private: false });
    if (path === "/api/social/privacy/" && options?.method === "PATCH") return Promise.resolve({ is_private: true });
    if (path === "/api/social/avatar/" && options?.method === "POST") return Promise.resolve({ avatar_url: "/new-avatar.jpg" });
    if (path === "/api/social/avatar/" && options?.method === "DELETE") return Promise.resolve({ avatar_url: null });
    if (path === "/api/social/followers/") return Promise.resolve([{ id: 5, display_name: "Лена", avatar_url: null }]);
    if (path === "/api/social/following/") return Promise.resolve([{ id: 6, display_name: "Олег", avatar_url: null }]);
    if (path === "/api/social/follow-requests/") return Promise.resolve([{ id: 17, from_user: { id: 7, display_name: "Ира", avatar_url: null } }]);
    if (path === "/api/social/follow-requests/17/accept/" && options?.method === "POST") return Promise.resolve({});
    if (path === "/api/social/follow-requests/17/reject/" && options?.method === "POST") return Promise.resolve({});
    if (path.startsWith("/api/social/users/?q=")) return Promise.resolve([
      { id: 2, display_name: "Анна", avatar_url: "/anna.jpg", is_following: false, follow_requested: false },
      { id: 3, display_name: "Борис", avatar_url: null, is_following: true, follow_requested: false },
    ]);
    if (path === "/api/social/users/2/follow/" && options?.method === "POST") return Promise.resolve({ follow_requested: true });
    if (path === "/api/social/users/3/follow/" && options?.method === "DELETE") return Promise.resolve({ is_following: false });
    if (path === "/api/social/workouts/41/") return Promise.resolve({
      ...feedItem,
      can_view: true,
      exercises: [{ name: "Присед", sets: [{ reps: 10, weight: 60 }] }],
    });
    if (path === "/api/social/workouts/41/comments/" && options?.method === "POST") return Promise.resolve({ id: 10, author: { id: 1, display_name: "Маша", avatar_url: "/me.jpg" }, text: "Так держать", created_at: "2026-12-12T12:00:00Z", can_delete: true });
    if (path === "/api/social/workouts/41/comments/" && !options?.method) return Promise.resolve([
      { id: 9, author: { id: 1, display_name: "Маша", avatar_url: "/me.jpg" }, text: "Сильно!", created_at: "2026-12-11T12:00:00Z", can_delete: true },
    ]);
    if (path === "/api/social/comments/10/" && options?.method === "DELETE") return Promise.resolve({});
    if (path === "/api/social/workouts/41/like/" && options?.method === "POST") return Promise.resolve({ liked_by_me: true, like_count: 4 });
    throw new Error(`Unexpected API call: ${path} ${options?.method ?? "GET"}`);
  });
});

afterEach(() => {
  cleanup();
  api.mockReset();
  vi.unstubAllGlobals();
});

describe("SocialPage feed", () => {
  it("renders feed cards and opens workout details with comments", async () => {
    renderSocial();

    expect(await screen.findByText("Анна")).toBeTruthy();
    expect(screen.getByText("Сила · Ноги")).toBeTruthy();
    expect(screen.getByText("8 подходов")).toBeTruthy();
    expect(screen.getByText("2 450 кг")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Открыть тренировку Анна" }));

    expect(await screen.findByRole("dialog", { name: "Тренировка Анна" })).toBeTruthy();
    expect(screen.getByText("Присед")).toBeTruthy();
    expect(screen.getByText(/10 × 60 кг/)).toBeTruthy();
    expect(await screen.findByText("Сильно!")).toBeTruthy();
  });

  it("adds and deletes comments when can_delete is true", async () => {
    renderSocial();
    fireEvent.click(await screen.findByRole("button", { name: "Открыть тренировку Анна" }));
    await screen.findByRole("dialog", { name: "Тренировка Анна" });

    fireEvent.change(screen.getByRole("textbox", { name: "Новый комментарий" }), { target: { value: "Так держать" } });
    fireEvent.click(screen.getByRole("button", { name: "Добавить комментарий" }));
    expect(await screen.findByText("Так держать")).toBeTruthy();
    expect(api).toHaveBeenCalledWith(
      "/api/social/workouts/41/comments/",
      expect.objectContaining({ method: "POST", body: JSON.stringify({ text: "Так держать" }) }),
    );

    fireEvent.click(screen.getByRole("button", { name: "Удалить комментарий Так держать" }));
    await waitFor(() => expect(api).toHaveBeenCalledWith(
      "/api/social/comments/10/",
      expect.objectContaining({ method: "DELETE" }),
    ));
    expect(screen.queryByText("Так держать")).toBeNull();
  });

  it("shows profile stats and updates privacy and avatar", async () => {
    renderSocial();
    fireEvent.click(await screen.findByRole("tab", { name: "Мой профиль" }));

    expect(await screen.findByText("12 тренировок")).toBeTruthy();
    expect(screen.getByText("4 подписчика")).toBeTruthy();
    const privacy = screen.getByRole("checkbox", { name: "Закрытый профиль" });
    fireEvent.click(privacy);
    await waitFor(() => expect(api).toHaveBeenCalledWith(
      "/api/social/privacy/",
      expect.objectContaining({ method: "PATCH", body: JSON.stringify({ is_private: true }) }),
    ));

    const avatar = screen.getByLabelText("Загрузить аватар");
    const file = new File(["photo"], "avatar.webp", { type: "image/webp" });
    fireEvent.change(avatar, { target: { files: [file] } });
    expect(await screen.findByRole("img", { name: "Предпросмотр аватара" })).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Сохранить аватар" }));
    await waitFor(() => expect(api).toHaveBeenCalledWith(
      "/api/social/avatar/",
      expect.objectContaining({ method: "POST", body: expect.any(FormData) }),
    ));

    fireEvent.click(screen.getByRole("button", { name: "Удалить аватар" }));
    await waitFor(() => expect(api).toHaveBeenCalledWith(
      "/api/social/avatar/",
      expect.objectContaining({ method: "DELETE" }),
    ));
  });

  it("rejects avatars larger than five megabytes", async () => {
    renderSocial();
    fireEvent.click(await screen.findByRole("tab", { name: "Мой профиль" }));
    const tooLarge = new File([new Uint8Array(5 * 1024 * 1024 + 1)], "huge.png", { type: "image/png" });
    fireEvent.change(screen.getByLabelText("Загрузить аватар"), { target: { files: [tooLarge] } });
    expect(screen.getByRole("alert").textContent).toContain("5 МБ");
  });

  it("shows unread notifications and marks them read", async () => {
    renderSocial();
    const notificationsTab = await screen.findByRole("tab", { name: "Уведомления (2)" });
    fireEvent.click(notificationsTab);

    expect(await screen.findByText("Анна оценила тренировку")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Отметить все уведомления прочитанными" }));

    await waitFor(() => expect(api).toHaveBeenCalledWith(
      "/api/social/notifications/read/",
      expect.objectContaining({ method: "POST", token: "social-token" }),
    ));
    expect(screen.getByRole("tab", { name: "Уведомления" })).toBeTruthy();
  });

  it("loads followers, following and lets the user accept requests", async () => {
    renderSocial();
    fireEvent.click(screen.getByRole("tab", { name: "Связи" }));

    expect(await screen.findByText("Лена")).toBeTruthy();
    fireEvent.click(screen.getByRole("tab", { name: "Подписки" }));
    expect(await screen.findByText("Олег")).toBeTruthy();
    fireEvent.click(screen.getByRole("tab", { name: "Заявки" }));
    expect(await screen.findByText("Ира")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Принять заявку Ира" }));
    await waitFor(() => expect(api).toHaveBeenCalledWith(
      "/api/social/follow-requests/17/accept/",
      expect.objectContaining({ method: "POST", token: "social-token" }),
    ));
    expect(screen.queryByText("Ира")).toBeNull();
  });

  it("searches people from three characters and exposes follow states", async () => {
    renderSocial();
    fireEvent.click(screen.getByRole("tab", { name: "Люди" }));

    const search = screen.getByRole("searchbox", { name: "Поиск людей" });
    fireEvent.change(search, { target: { value: "Ан" } });
    expect(api.mock.calls.some(([path]) => String(path).startsWith("/api/social/users/?q="))).toBe(false);

    fireEvent.change(search, { target: { value: "Анн" } });
    expect(await screen.findByText("Борис")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Подписаться на Анна" }));
    await waitFor(() => expect(api).toHaveBeenCalledWith(
      "/api/social/users/2/follow/",
      expect.objectContaining({ method: "POST", token: "social-token" }),
    ));
    expect(screen.getByRole("button", { name: "Заявка отправлена Анна" })).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Отписаться от Борис" }));
    await waitFor(() => expect(api).toHaveBeenCalledWith(
      "/api/social/users/3/follow/",
      expect.objectContaining({ method: "DELETE", token: "social-token" }),
    ));
  });

  it("toggles a feed like through the social API", async () => {
    renderSocial();

    const like = await screen.findByRole("button", { name: "Поставить отметку Нравится" });
    fireEvent.click(like);

    await waitFor(() => expect(api).toHaveBeenCalledWith(
      "/api/social/workouts/41/like/",
      expect.objectContaining({ method: "POST", token: "social-token" }),
    ));
    expect(screen.getByRole("button", { name: "Убрать отметку Нравится" }).textContent).toContain("4");
  });
});
