import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { SWRConfig } from "swr";
import { ExerciseCatalog } from "./ExerciseCatalog";

const mocks = vi.hoisted(() => ({ api: vi.fn() }));
vi.mock("@/state/AuthContext", () => ({ useAuth: () => ({ token: "test" }) }));
vi.mock("@/lib/api", async (original) => ({
  ...await original<typeof import("@/lib/api")>(),
  apiFetch: mocks.api,
  resolveApiUrl: (path: string) => path,
}));
afterEach(cleanup);

beforeEach(() => {
  mocks.api.mockReset().mockImplementation(async (path: string, options?: { method?: string }) => {
    if (path === "/api/exercises/facets/") return {
      total: 1,
      equipment: [
        { value: "dumbbell", label: "Гантели", count: 1 },
        { value: "cable", label: "Блок", count: 1 },
      ],
      difficulty: [{ value: "beginner", label: "Начальный", count: 1 }],
      category: [{ value: "strength", label: "Силовые", count: 1 }],
      muscles: [{ value: "Грудь", label: "Грудь", count: 1 }],
    };
    if (path.startsWith("/api/exercises/?")) return [{
      id: "Dumbbell_Press", name: "Жим гантелей", english_name: "Dumbbell Press",
      description: "Лягте на скамью и выжмите гантели.", target_muscles: "Грудь/Трицепс",
      primary_muscles: ["Грудь"], secondary_muscles: ["Трицепс"], equipment: "Гантели",
      category: "Силовые", difficulty: "Начальный",
      images: [{ order: 0, path: "press/0.jpg" }, { order: 1, path: "press/1.jpg" }],
      has_weight: true, has_time: false,
      default_sets: 3, default_reps: 10, default_weight: 12, default_time: null, default_rest: 60,
    }];
    if (path === "/api/programs/folders/") return [{ id: 7, name: "Основная", is_active: true }];
    if (path === "/api/programs/templates/") return [{
      id: 9,
      folder: 7,
      name: "Грудь",
      template_exercises: [
        { id: 31, sort_order: 1, exercise: { id: "Bench_Press", name: "Жим лёжа" } },
        { id: 32, sort_order: 2, exercise: { id: "Push_Up", name: "Отжимания" } },
      ],
    }];
    if (path === "/api/programs/template-exercises/" && options?.method === "POST") return { id: 20 };
    return [];
  });
});

const renderCatalog = () => render(<SWRConfig value={{ provider: () => new Map(), dedupingInterval: 0 }}><ExerciseCatalog /></SWRConfig>);

it("keeps filters compact and uses the existing scrollable information gallery", async () => {
  renderCatalog();
  expect(await screen.findByRole("heading", { name: "Жим гантелей" })).toBeTruthy();
  expect(screen.queryAllByRole("combobox")).toHaveLength(0);
  expect(screen.getAllByAltText(/Жим гантелей, изображение/)).toHaveLength(2);

  fireEvent.click(screen.getByRole("button", { name: "Открыть фильтры" }));
  fireEvent.click(await screen.findByRole("button", { name: /Гантели/ }));
  fireEvent.click(screen.getByRole("button", { name: /Блок/ }));
  await waitFor(() => expect(mocks.api.mock.calls.some(([path]) => (
    path.includes("equipment=dumbbell") && path.includes("equipment=cable")
  ))).toBe(true));
  fireEvent.click(screen.getByRole("button", { name: "Готово" }));
  expect(screen.getByRole("button", { name: "Гантели ×" })).toBeTruthy();
  expect(screen.getByRole("button", { name: "Блок ×" })).toBeTruthy();

  fireEvent.click(screen.getByRole("button", { name: "Информация: Жим гантелей" }));
  expect(await screen.findByRole("dialog", { name: "Жим гантелей" })).toBeTruthy();
  expect(screen.getByRole("button", { name: "Следующее изображение" })).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Следующее изображение" }));
  expect(screen.getByAltText("Жим гантелей — шаг 2")).toBeTruthy();
});

it("uses a three-step wizard and reuses the draggable exercise list", async () => {
  renderCatalog();
  await screen.findByRole("heading", { name: "Жим гантелей" });
  fireEvent.click(screen.getByRole("button", { name: "Добавить Жим гантелей в программу" }));

  expect(screen.queryByRole("button", { name: "Применить" })).toBeNull();
  expect(screen.getByText("1. Программа")).toBeTruthy();
  expect(screen.queryByText("2. День")).toBeNull();

  fireEvent.click(screen.getByRole("button", { name: /Основная/ }));
  expect(screen.getByText("Программа: Основная")).toBeTruthy();
  expect(screen.getByText("2. День")).toBeTruthy();
  expect(screen.queryByRole("button", { name: /Основная/ })).toBeNull();
  expect(screen.getByRole("button", { name: "Назад" })).toBeTruthy();

  fireEvent.click(screen.getByRole("button", { name: /Грудь/ }));
  expect(screen.getByText("День: Грудь")).toBeTruthy();
  expect(screen.getByText("3. Порядок упражнений")).toBeTruthy();
  expect(screen.getByText("Жим лёжа")).toBeTruthy();
  expect(screen.getByText("Отжимания")).toBeTruthy();
  expect(screen.getAllByText("Жим гантелей").length).toBeGreaterThan(1);
  expect(screen.getByRole("button", { name: "Перетащить Жим гантелей" })).toBeTruthy();
  const apply = screen.getByRole("button", { name: "Применить" });
  expect((apply as HTMLButtonElement).disabled).toBe(false);
  fireEvent.click(apply);

  await waitFor(() => expect(mocks.api).toHaveBeenCalledWith(
    "/api/programs/template-exercises/",
    expect.objectContaining({ method: "POST", token: "test", body: expect.stringContaining('"sort_order":3') }),
  ));
  expect(await screen.findByText("Упражнение добавлено: Основная → Грудь")).toBeTruthy();
});
