import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";

import { AppHeader } from "./AppHeader";

const route = vi.hoisted(() => ({ path: "/workout", design: "v1" }));
vi.mock("next/navigation", () => ({ usePathname: () => route.path }));
vi.mock("@/state/AuthContext", () => ({ useAuth: () => ({ user: { id: 1, email: "me@example.com" }, logout: vi.fn() }) }));
vi.mock("@/state/ThemeContext", () => ({
  useTheme: () => ({ theme: "light", setTheme: vi.fn(), accentColor: "#a855f7", setAccentColor: vi.fn(), designVersion: route.design, loading: false, saving: false }),
}));
vi.mock("@/lib/api", () => ({ apiFetch: vi.fn() }));
vi.mock("./AppearanceSettings", () => ({ DesignVersionSettings: () => null }));
vi.mock("./McpSetupModal", () => ({ McpSetupModal: () => null }));

afterEach(() => {
  cleanup();
  route.path = "/workout";
  route.design = "v1";
});

it.each(["v1", "v2"])("keeps only Assistant active on the legacy technique route in %s", (design) => {
  route.path = "/technique-review";
  route.design = design;
  render(<AppHeader />);
  if (design === "v1") fireEvent.click(screen.getByRole("button", { name: "Открыть меню" }));
  expect(screen.queryAllByRole("link", { name: "Техника" })).toHaveLength(0);
  const links = screen.getAllByRole("link", { name: "Помощник" });
  expect(links).toHaveLength(design === "v1" ? 1 : 2);
  for (const link of links) {
    expect(link.getAttribute("href")).toBe("/assistant");
    expect(link.getAttribute("aria-current")).toBe("page");
  }
});

it("lists the social page in the v1 application menu", () => {
  render(<AppHeader />);
  fireEvent.click(screen.getByRole("button", { name: "Открыть меню" }));

  const link = screen.getByRole("link", { name: "Сообщество" });
  expect(link.getAttribute("href")).toBe("/social");
});
