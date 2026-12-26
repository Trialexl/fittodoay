import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { SWRConfig } from "swr";
import { ProgramBoard } from "./ProgramBoard";

const mocks = vi.hoisted(() => ({ api: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));
vi.mock("@/state/AuthContext", () => ({ useAuth: () => ({ token: "test", user: { id: 1 } }) }));
vi.mock("@/state/ThemeContext", () => ({ useTheme: () => ({ designVersion: "v2" }) }));
vi.mock("@/lib/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/lib/api")>()),
  apiFetch: mocks.api,
}));
afterEach(cleanup);
beforeEach(() => {
  let applied = false;
  mocks.api.mockReset().mockImplementation(async (path: string) => {
    if (path === "/api/exercises/plank/") return { has_weight: false };
    if (path === "/api/programs/presets/")
      return { results: [preset, { ...preset, slug: "gym", title: "Сила", place: "Зал", minutes: 50 }] };
    if (path === "/api/programs/folders/")
      return [{ id: 1, name: "Основные", comment: "", is_active: true }];
    if (path.startsWith("/api/programs/templates/?"))
      return [
        {
          id: 2,
          name: "День спины",
          schedule_type: "weekly",
          schedule_config: { days_of_week: [0, 1] },
          is_active: true,
          template_exercises: applied
            ? [{ id: 3, is_active: true, exercise: { id: "row", name: "Тяга гантели" } }]
            : [],
        },
      ];
    if (path === "/api/llm-agent/threads/") return { id: 9 };
    if (path.includes("/messages/"))
      return [
        {
          id: 10,
          role: "assistant",
          content: "Подготовил изменения",
          actions: [{ type: "add_exercise", exercise_name: "Тяга гантели", day_id: 2 }],
          proposal_status: applied ? "applied" : "pending",
        },
      ];
    if (path.includes("/apply/")) {
      applied = true;
      return {
        applied: [
          { type: "add_exercise", template_exercise_id: 3 },
          { status: "skipped", reason: "remove_target_ambiguous" },
        ],
      };
    }
    return [];
  });
});
function board() {
  return render(
    <SWRConfig value={{ provider: () => new Map(), dedupingInterval: 0, revalidateOnFocus: false }}>
      <ProgramBoard />
    </SWRConfig>,
  );
}
it("collapses a V2 day on the first click and expands it on the next click", async () => {
  board();
  await screen.findByText("Упражнений пока нет.");
  fireEvent.click(screen.getByRole("button", { name: /День спины/ }));
  expect(screen.queryByText("Упражнений пока нет.")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: /День спины/ }));
  expect(screen.getByText("Упражнений пока нет.")).toBeTruthy();
});
it("keeps partial apply results visible and refreshes exercises without reloading", async () => {
  board();
  await screen.findByText("Упражнений пока нет.");
  fireEvent.click(screen.getByRole("button", { name: "AI" }));
  fireEvent.click(await screen.findByRole("button", { name: "Применить изменения" }));
  await screen.findByText("Применено: 1. Пропущено: 1.");
  expect(screen.getByRole("alert").textContent).toContain("однозначно");
  expect(screen.getByRole("heading", { name: "Чат по программе: Основные" })).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Закрыть" }));
  await screen.findByText("Тяга гантели");
  expect(screen.queryByText("Упражнений пока нет.")).toBeNull();
});
const move = {
  exercise_id: "a",
  name: "Жим",
  sets: 3,
  reps: 10,
  seconds: null,
  weight: null,
  rest: 60,
  tip: "Плавно",
  alternatives: [{ exercise_id: "b", name: "Отжимания" }],
};
const preset = {
  title: "Старт",
  slug: "start",
  version: 2,
  place: "Дом",
  level: "Новичок",
  goal: "Тонус",
  minutes: 25,
  weeks: 4,
  equipment: "Гантели",
  description: "Для дома",
  days: [
    { name: "Верх", weekday: 0, exercises: [move] },
    {
      name: "Кор",
      weekday: 3,
      exercises: [
        { ...move, exercise_id: "plank", name: "Планка", seconds: 20, reps: null, alternatives: [] },
      ],
    },
  ],
};
const click = (text: string) => fireEvent.click(screen.getByText(text));
const change = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
async function catalog() {
  board();
  fireEvent.click(await screen.findByText("Готовые программы"));
  await screen.findByText("Старт");
}
it("filters authenticated presets by all six facets without writes", async () => {
  await catalog();
  expect(mocks.api).toHaveBeenCalledWith(
    "/api/programs/presets/",
    expect.objectContaining({ token: "test" }),
  );
  click("Зал");
  expect(screen.queryByText("Старт")).toBeNull();
  click("Все");
  click("≤ 30 мин");
  expect(screen.queryByText("Сила")).toBeNull();
  fireEvent.click(screen.getByLabelText("Фильтры"));
  for (const [key, value] of Object.entries({
    Место: "Зал",
    Уровень: "Новичок",
    Цель: "Тонус",
    "Дней в неделю": "2",
    "До скольких минут": "25",
    Оборудование: "Гантели",
  }))
    change(key, value);
  click("Показать программы");
  expect(screen.getByText(/Совпадений нет/)).toBeTruthy();
  click("Сбросить");
  expect(screen.getByText("Сила")).toBeTruthy();
  expect(mocks.api.mock.calls.some(([, opts]) => opts.method === "POST")).toBe(false);
});
it("edits only the draft across days and restores the original on reopen", async () => {
  await catalog();
  click("Старт");
  click("Жим");
  expect(screen.getByText("Плавно")).toBeTruthy();
  change("Заменить упражнение", "b");
  change("Подходы", "4");
  change("Повторения", "8");
  change("Вес, кг", "12.5");
  change("Отдых, сек", "45");
  click("Сохранить");
  expect(screen.getByText("Отжимания")).toBeTruthy();
  expect(screen.getByText(/4 × 8 · 12.5 кг · 45/)).toBeTruthy();
  click("Чт · B");
  click("Планка");
  change("Секунды", "30");
  click("Сохранить");
  expect(screen.getByText(/3 × 30 сек/)).toBeTruthy();
  click("Пн · A");
  click("Отжимания");
  change("Заменить упражнение", "a");
  click("Отмена");
  expect(screen.getByText("Отжимания")).toBeTruthy();
  click("← Каталог");
  click("Старт");
  expect(screen.getByText("Жим")).toBeTruthy();
  expect(screen.queryByText("Добавить в мои планы")).toBeNull();
});
const copyLabel = "Добавить в мои планы";
const copyResult = { folder_id: 8, name: "Новая копия", is_active: false, calibration: true };
const posts = (endpoint: string) =>
  mocks.api.mock.calls
    .filter(([url]) => url === `/api/programs/presets/start/${endpoint}/`)
    .map(([, options]) => JSON.parse(options.body));
async function settings() {
  await catalog();
  click("Старт");
  click("Настроить программу");
  await screen.findByText(/Оставить обе активными/);
}
it("reschedules edits, warns on conflicts, retries the same inactive copy and refreshes plans", async () => {
  await catalog();
  click("Старт");
  click("Жим");
  change("Заменить упражнение", "b");
  change("Вес, кг", "10");
  click("Сохранить");
  click("Настроить программу");
  await screen.findByText(/Оставить обе активными/);
  click("Пн");
  expect(screen.getByRole("button", { name: copyLabel }).hasAttribute("disabled")).toBe(true);
  click("Вт");
  expect(screen.getByLabelText("Сохранить новую копию неактивной").matches(":checked")).toBe(true);
  click("Оставить обе активными");
  await screen.findByText(/Совпадают дни: Вт/);
  click("Сохранить новую копию неактивной");
  expect(posts("copy")).toHaveLength(0);
  mocks.api.mockRejectedValueOnce(new Error("Ошибка связи"));
  click(copyLabel);
  await screen.findByText("Ошибка связи");
  mocks.api
    .mockResolvedValueOnce(copyResult)
    .mockResolvedValueOnce([{ id: 8, name: "Новая копия", is_active: false }]);
  click(copyLabel);
  await screen.findByText(/Первая тренировка · калибровка/);
  expect(screen.getByText(/рекомендации/)).toBeTruthy();
  const copies = posts("copy");
  expect(copies).toHaveLength(2);
  expect(copies[1]).toEqual(copies[0]);
  expect(copies[0]).toEqual({
    version: 2,
    request_id: expect.stringMatching(/^[a-f0-9-]{36}$/),
    mode: "base",
    action: "inactive",
    days: [
      { ...preset.days[0], weekday: 1, exercises: [{ ...move, ...move.alternatives[0], weight: 10 }] },
      preset.days[1],
    ],
  });
  expect(
    mocks.api.mock.calls.filter(([url]) => url === "/api/programs/folders/").length,
  ).toBeGreaterThan(1);
  click("Посмотреть мои планы");
  expect(await screen.findByLabelText("Настроить программу: Новая копия")).toBeTruthy();
});
it("reviews historical and AI changes across the week before explicit replace", async () => {
  await settings();
  const proposal = {
    days: preset.days.map((d) => ({ ...d, exercises: d.exercises.map((m) => ({ ...m, sets: 2 })) })),
    notes: ["Уменьшили объём"],
  };
  mocks.api.mockResolvedValueOnce(proposal);
  click("По истории");
  await screen.findByText("Уменьшили объём");
  expect(screen.getByText(/3 × 20 сек.*→.*2 × 20 сек/)).toBeTruthy();
  expect(screen.queryByText(copyLabel)).toBeNull();
  click("Отмена");
  mocks.api.mockResolvedValueOnce(proposal);
  click("С AI");
  await screen.findByText("Принять изменения");
  expect(posts("preview")).toEqual(
    ["history", "ai"].map((mode) => ({ version: 2, mode, days: preset.days })),
  );
  click("Принять изменения");
  expect(posts("copy")).toHaveLength(0);
  click("← К программе");
  expect(screen.getByText(/2 × 10/)).toBeTruthy();
  click("Настроить программу");
  click("Приостановить текущие программы и начать новую");
  mocks.api.mockResolvedValueOnce({ ...copyResult, is_active: true });
  click(copyLabel);
  await screen.findByText(/Программа активна/);
  expect(posts("copy")[0]).toMatchObject({ days: proposal.days, action: "replace", mode: "ai" });
});
it("blocks obsolete drafts and reloads the catalog on 409", async () => {
  await settings();
  mocks.api.mockRejectedValueOnce(Object.assign(new Error("Версия устарела"), { status: 409 }));
  click(copyLabel);
  await screen.findByText("Версия устарела");
  expect(screen.queryByText(copyLabel)).toBeNull();
  mocks.api.mockResolvedValueOnce({ results: [{ ...preset, title: "Свежая версия", version: 3 }] });
  click("Обновить каталог");
  await screen.findByText("Свежая версия");
  expect(posts("copy")).toHaveLength(1);
});
it("enforces preset limits and omits load for movements without weight", async () => {
  await catalog();
  click("Старт");
  click("Жим");
  for (const [label, value] of [
    ["Подходы", "11"],
    ["Повторения", "101"],
    ["Отдых, сек", "0"],
    ["Вес, кг", "10000"],
  ]) {
    change(label, value);
    expect(screen.getByLabelText(label).matches(":invalid")).toBe(true);
  }
  change("Вес, кг", "2.25");
  expect(screen.getByLabelText("Вес, кг").matches(":valid")).toBe(true);
  click("Отмена");
  click("Чт · B");
  click("Планка");
  await screen.findByText("Свой вес");
  expect(screen.queryByLabelText("Вес, кг")).toBeNull();
  change("Секунды", "900");
  click("Сохранить");
  expect(screen.getByText(/3 × 900 сек/)).toBeTruthy();
});
it("focuses each step, accepts personal weight and combines explicitly without randomUUID on LAN", async () => {
  await settings();
  expect(document.activeElement).not.toBe(document.body);
  expect(document.activeElement?.textContent).toContain("Последний шаг");
  const days = preset.days.map((d, i) => (i ? d : { ...d, exercises: [{ ...move, weight: 22.5 }] }));
  mocks.api.mockResolvedValueOnce({ days, notes: ["По журналу"] });
  click("По истории");
  await screen.findByText("По журналу");
  expect(document.activeElement?.textContent).toContain("По журналу");
  click("Принять изменения");
  click("Оставить обе активными");
  await screen.findByText(/Совпадают дни: Пн/);
  const random = crypto.getRandomValues.bind(crypto);
  vi.stubGlobal("crypto", { getRandomValues: random });
  try {
    mocks.api.mockResolvedValueOnce({ ...copyResult, is_active: true, calibration: false });
    click(copyLabel);
    await screen.findByText(/Программа активна/);
    expect(posts("copy")[0]).toMatchObject({
      days,
      action: "combine",
      mode: "history",
      request_id: expect.stringMatching(
        /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/,
      ),
    });
    expect(screen.queryByText(/Первая тренировка · калибровка/)).toBeNull();
  } finally {
    vi.unstubAllGlobals();
  }
});
