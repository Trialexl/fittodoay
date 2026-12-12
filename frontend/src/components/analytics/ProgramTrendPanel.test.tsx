import { render, screen } from "@testing-library/react";
import { expect, it, vi } from "vitest";

import { buildExerciseTooltipDetails } from "./ProgramTrendPanel";

vi.mock("@/state/AuthContext", () => ({ useAuth: () => ({ token: "test" }) }));
vi.mock("@/lib/api", () => ({ apiFetch: vi.fn() }));

it("exercise tooltip shows load, avg reps and avg weight with units and omits missing", () => {
  const details = buildExerciseTooltipDetails({
    load: 1240.54,
    avg_reps: 9.25,
    avg_weight: 27.5,
  });
  expect(details).toEqual([
    "Нагрузка: 1240.5",
    "Средние повторы: 9.3 повт.",
    "Средний вес: 27.5 кг",
  ]);
  expect(buildExerciseTooltipDetails({ load: 400, avg_reps: null, avg_weight: null })).toEqual([
    "Нагрузка: 400.0",
  ]);
});
