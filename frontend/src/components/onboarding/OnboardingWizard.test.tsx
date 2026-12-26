import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { SWRConfig } from "swr";
import { ApiError } from "@/lib/api";
import { HomePageClient } from "@/components/home/HomePageClient";
import Programs from "@/app/programs/page";
import { OnboardingWizard } from "./OnboardingWizard";
const mocks = vi.hoisted(() => ({
  push: vi.fn(),
  replace: vi.fn(),
  params: new URLSearchParams(),
  user: null as null | { id: number },
  login: vi.fn(),
  register: vi.fn(),
}));
vi.mock("next/navigation", () => ({
  useRouter: () => mocks,
  useSearchParams: () => mocks.params,
  usePathname: () => "/programs",
}));
vi.mock("@/state/AuthContext", () => ({ useAuth: () => ({ ...mocks, token: "test", loading: false }) }));
vi.mock("@/state/ThemeContext", () => ({ useTheme: () => ({ designVersion: "v1" }) }));
vi.mock("@/lib/api", async (original) => ({
  ...(await original<typeof import("@/lib/api")>()),
  apiFetch: async (path: string) => (path.endsWith("presets/") ? { results: [] } : []),
}));
afterEach(() => {
  cleanup();
  vi.clearAllMocks();
  mocks.params = new URLSearchParams();
  mocks.user = null;
});
it("opens the preset library from onboarding in classic design without hiding manual or AI routes", async () => {
  mocks.user = { id: 1 };
  render(<OnboardingWizard />);
  fireEvent.click(screen.getByText("Готовые программы"));
  expect(mocks.push).toHaveBeenCalledWith("/programs?start=presets");
  fireEvent.click(screen.getByText("Составить с AI"));
  expect(mocks.push).toHaveBeenCalledWith("/assistant/program");
  fireEvent.click(screen.getByText("Создать самостоятельно"));
  expect(mocks.push).toHaveBeenCalledWith("/programs?start=manual");
  cleanup();
  mocks.params.set("start", "presets");
  render(
    <SWRConfig value={{ provider: () => new Map() }}>
      <Programs />
    </SWRConfig>,
  );
  await screen.findByLabelText("Фильтры");
  fireEvent.click(screen.getByText("← Мои планы"));
  expect(screen.getByText("Новая программа")).toBeTruthy();
});
it.each([
  [false, "/onboarding"],
  [true, "/social?invite=42"],
] as const)("routes newly registered accounts, preserving invite=%s", async (invited, path) => {
  if (invited) mocks.params.set("invite", "42");
  mocks.login.mockRejectedValueOnce(new ApiError("new", 404, {}));
  render(<HomePageClient greetingFontClassName="" />);
  for (const [label, value] of [
    ["Email", "test@example.com"],
    ["Пароль", "test-only"],
  ])
    fireEvent.change(screen.getByLabelText(label), { target: { value } });
  fireEvent.click(screen.getByText("Начать тренировку"));
  await waitFor(() => expect(mocks.push).toHaveBeenCalledWith(path));
});
