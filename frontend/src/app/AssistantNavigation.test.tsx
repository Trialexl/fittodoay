import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { SWRConfig } from "swr";
import AssistantLayout from "./(assistant)/layout";

const mocks = vi.hoisted(() => ({ path: "/technique-review", api: vi.fn() }));
vi.mock("next/navigation", () => ({ usePathname: () => mocks.path, useRouter: () => ({ replace: vi.fn() }) }));
vi.mock("@/state/AuthContext", () => ({ useAuth: () => ({ user: { id: 1 }, token: "qa", loading: false }) }));
vi.mock("@/state/ThemeContext", () => ({ useTheme: () => ({ designVersion: "v2" }) }));
vi.mock("@/lib/api", () => ({ apiFetch: mocks.api, ApiError: class extends Error {} }));
afterEach(cleanup);

it("retains the chat draft and review history when navigating back during an upload", async () => {
  const review = { id: 1, status: "completed", created_at: "2026-12-01", video_filename: "old.mp4",
    detected_exercise_confidence: null, score: null, result_json: {}, summary: "Первый разбор" };
  let finish!: (value: typeof review) => void;
  const upload = new Promise<typeof review>((resolve) => { finish = resolve; });
  mocks.api.mockImplementation(async (path, options) => {
    if (path === "/api/technique-reviews/") return options.method === "POST" ? upload : { items: [review] };
    if (path === "/api/programs/folders/") return [{ id: 3, name: "Сила" }];
    if (path === "/api/llm-agent/threads/") return { id: 7 };
    return [];
  });
  const tree = () => <SWRConfig value={{ provider: () => new Map() }}><AssistantLayout /></SWRConfig>;
  const { rerender } = render(tree());
  const visit = (name: string, href: string) => {
    expect(screen.getByRole("link", { name }).getAttribute("href")).toBe(href);
    mocks.path = href;
    rerender(tree());
    expect(screen.getByRole("link", { name }).getAttribute("aria-current")).toBe("page");
  };
  await screen.findByText("Первый разбор");
  visit("Чат", "/assistant");
  fireEvent.click(await screen.findByRole("button", { name: "Сила" }));
  fireEvent.change(await screen.findByRole("textbox"), { target: { value: "Черновик" } });
  visit("Проверка техники", "/technique-review");
  const file = new File(["video"], "new.mp4", { type: "video/mp4" });
  fireEvent.change(screen.getByLabelText(/Выберите видео подхода/), { target: { files: [file] } });
  fireEvent.click(screen.getByRole("button", { name: "Загрузить и разобрать" }));
  visit("Чат", "/assistant");
  expect((screen.getByRole("textbox") as HTMLTextAreaElement).value).toBe("Черновик");
  finish({ ...review, id: 2, video_filename: "new.mp4", summary: "Новый разбор" });
  await screen.findByText("Новый разбор");
  visit("Проверка техники", "/technique-review");
  expect(screen.getByRole("button", { name: /old.mp4/ })).toBeTruthy();
  expect(screen.getByRole("button", { name: /new.mp4/ })).toBeTruthy();
  expect(mocks.api.mock.calls.filter(([url]) => url === "/api/technique-reviews/")).toHaveLength(2);
});
