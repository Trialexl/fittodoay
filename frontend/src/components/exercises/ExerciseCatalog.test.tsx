import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { SWRConfig } from "swr";
import { ExerciseCatalog } from "./ExerciseCatalog";

const mocks = vi.hoisted(() => ({ api: vi.fn() }));
let customExercises: Array<Record<string, unknown>> = [];
vi.mock("@/state/AuthContext", () => ({ useAuth: () => ({ token: "test" }) }));
vi.mock("@/lib/api", async (original) => ({
  ...await original<typeof import("@/lib/api")>(),
  apiFetch: mocks.api,
  resolveApiUrl: (path: string) => path,
}));
afterEach(cleanup);

beforeEach(() => {
  customExercises = [];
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
    if (path === "/api/exercises/custom/" && options?.method === "POST") {
      const created = {
        id: 41, source: "custom", name: "Мой жим", description: "Моё движение",
        primary_muscles: ["Грудь"], target_muscles: "Грудь", equipment: "dumbbell",
        difficulty: "beginner", category: "strength", photo_url: null,
        has_weight: true, has_time: false, default_sets: 3, default_reps: 10,
        default_weight: null, default_time: null, default_rest: 60,
      };
      customExercises = [created];
      return created;
    }
    if (path === "/api/exercises/custom/") return customExercises;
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

it("creates a custom exercise from catalog facets with an optional photo", async () => {
  renderCatalog();
  await screen.findByRole("heading", { name: "Жим гантелей" });
  fireEvent.click(screen.getByRole("button", { name: "Создать упражнение" }));

  expect(screen.getByRole("dialog", { name: "Новое упражнение" })).toBeTruthy();
  fireEvent.change(screen.getByLabelText("Название"), { target: { value: "Мой жим" } });
  fireEvent.change(screen.getByLabelText("Описание"), { target: { value: "Моё движение" } });
  fireEvent.click(screen.getByRole("button", { name: /Грудь/ }));
  fireEvent.click(screen.getByRole("button", { name: /Гантели/ }));
  fireEvent.click(screen.getByRole("button", { name: /Начальный/ }));
  fireEvent.click(screen.getByRole("button", { name: /Силовые/ }));
  const photo = new File(["image"], "exercise.png", { type: "image/png" });
  fireEvent.change(screen.getByLabelText("Фото"), { target: { files: [photo] } });
  fireEvent.click(screen.getByRole("button", { name: "Создать" }));

  await waitFor(() => {
    const call = mocks.api.mock.calls.find(([path, options]) => (
      path === "/api/exercises/custom/" && options?.method === "POST"
    ));
    expect(call).toBeTruthy();
    const body = call?.[1]?.body as FormData;
    expect(body.get("name")).toBe("Мой жим");
    expect(body.getAll("primary_muscles")).toEqual(["Грудь"]);
    expect(body.get("equipment")).toBe("dumbbell");
    expect(body.get("difficulty")).toBe("beginner");
    expect(body.get("category")).toBe("strength");
    expect(body.get("photo")).toBe(photo);
  });
  expect(await screen.findByRole("heading", { name: "Мой жим" })).toBeTruthy();
});

it("edits and deletes only custom catalog exercises, prefilling multipart data with an optional photo", async () => {
  customExercises = [{
    id: 41, source: "custom", name: "Мой жим", description: "Моё движение",
    primary_muscles: ["Грудь"], target_muscles: "Грудь", equipment: "dumbbell",
    difficulty: "beginner", category: "strength", photo_url: null,
    has_weight: true, has_time: false, default_sets: 3, default_reps: 10,
    default_weight: null, default_time: null, default_rest: 60,
  }];
  renderCatalog();
  await screen.findByRole("heading", { name: "Мой жим" });
  expect(screen.queryByRole("button", { name: "Изменить Жим гантелей" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Удалить Жим гантелей" })).toBeNull();

  fireEvent.click(screen.getByRole("button", { name: "Изменить Мой жим" }));
  const dialog = await screen.findByRole("dialog", { name: "Редактировать упражнение" });
  expect((screen.getByLabelText("Название") as HTMLInputElement).value).toBe("Мой жим");
  expect((screen.getByLabelText("Описание") as HTMLTextAreaElement).value).toBe("Моё движение");
  expect(dialog).toBeTruthy();

  fireEvent.change(screen.getByLabelText("Название"), { target: { value: "Мой жим 2" } });
  fireEvent.change(screen.getByLabelText("Фото"), {
    target: { files: [new File(["image"], "updated.png", { type: "image/png" })] },
  });
  fireEvent.click(screen.getByRole("button", { name: "Сохранить" }));

  await waitFor(() => {
    const call = mocks.api.mock.calls.find(([path, options]) => (
      path === "/api/exercises/custom/41/" && options?.method === "PATCH"
    ));
    expect(call).toBeTruthy();
    const body = call?.[1]?.body as FormData;
    expect(body.get("name")).toBe("Мой жим 2");
    expect(body.get("description")).toBe("Моё движение");
    expect(body.get("photo")).toBeInstanceOf(File);
  });

  fireEvent.click(screen.getByRole("button", { name: "Удалить Мой жим" }));
  const confirm = await screen.findByRole("dialog", { name: "Удалить упражнение?" });
  expect(confirm).toBeTruthy();
  expect(mocks.api.mock.calls.some(([path, options]) => (
    path === "/api/exercises/custom/41/" && options?.method === "DELETE"
  ))).toBe(false);
  fireEvent.click(screen.getByRole("button", { name: "Удалить" }));
  await waitFor(() => expect(mocks.api).toHaveBeenCalledWith(
    "/api/exercises/custom/41/",
    expect.objectContaining({ method: "DELETE", token: "test" }),
  ));
});

it("adds a custom catalog exercise to a program through the same wizard", async () => {
  customExercises = [{
    id: 41, source: "custom", name: "Мой жим", description: "Моё движение",
    primary_muscles: ["Грудь"], target_muscles: "Грудь", equipment: "dumbbell",
    difficulty: "beginner", category: "strength", photo_url: null,
    has_weight: true, has_time: false, default_sets: 3, default_reps: 10,
    default_weight: null, default_time: null, default_rest: 60,
  }];
  renderCatalog();
  await screen.findByRole("heading", { name: "Мой жим" });
  fireEvent.click(screen.getByRole("button", { name: "Добавить Мой жим в программу" }));
  fireEvent.click(screen.getByRole("button", { name: /Основная/ }));
  fireEvent.click(screen.getByRole("button", { name: /Грудь/ }));
  fireEvent.click(screen.getByRole("button", { name: "Применить" }));

  await waitFor(() => {
    const call = mocks.api.mock.calls.find(([path, options]) => (
      path === "/api/programs/template-exercises/" && options?.method === "POST"
    ));
    const payload = JSON.parse(String(call?.[1]?.body));
    expect(payload.custom_exercise_id).toBe(41);
    expect(payload.exercise_id).toBeUndefined();
  });
});
