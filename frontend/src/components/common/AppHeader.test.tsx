import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";

import { AppHeader } from "./AppHeader";

vi.mock("next/navigation", () => ({ usePathname: () => "/workout" }));
vi.mock("@/state/AuthContext", () => ({ useAuth: () => ({ user: { id: 1, email: "me@example.com" }, logout: vi.fn() }) }));
vi.mock("@/state/ThemeContext", () => ({
  useTheme: () => ({ theme: "light", setTheme: vi.fn(), accentColor: "#a855f7", setAccentColor: vi.fn(), designVersion: "v1", loading: false, saving: false }),
}));
vi.mock("@/lib/api", () => ({ apiFetch: vi.fn() }));
vi.mock("./AppearanceSettings", () => ({ DesignVersionSettings: () => null }));
vi.mock("./McpSetupModal", () => ({ McpSetupModal: () => null }));

afterEach(cleanup);

it("lists the social page in the v1 application menu", () => {
  render(<AppHeader />);
  fireEvent.click(screen.getByRole("button", { name: "Открыть меню" }));

  const link = screen.getByRole("link", { name: "Сообщество" });
  expect(link.getAttribute("href")).toBe("/social");
});
