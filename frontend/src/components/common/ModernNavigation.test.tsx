import { cleanup, render, screen } from "@testing-library/react";
import { SWRConfig } from "swr";
import { afterEach, expect, it, vi } from "vitest";

import { ModernNavigation } from "./ModernNavigation";

const api = vi.hoisted(() => vi.fn(() => Promise.resolve({ unread_count: 3, results: [] })));
vi.mock("@/lib/api", () => ({ apiFetch: api }));
vi.mock("next/navigation", () => ({ usePathname: () => "/social" }));
vi.mock("@/state/AuthContext", () => ({
  useAuth: () => ({
    user: { id: 1, email: "me@example.com", first_name: "Маша", avatar_url: "/api/social/avatar/1/" },
    token: "token",
    logout: vi.fn(),
  }),
}));

afterEach(cleanup);

it("exposes social navigation, unread badge and the user's photo", async () => {
  render(
    <SWRConfig value={{ provider: () => new Map(), dedupingInterval: 0 }}>
      <ModernNavigation onAppearance={vi.fn()} onFeedback={vi.fn()} onMcp={vi.fn()} />
    </SWRConfig>,
  );

  expect(await screen.findAllByRole("link", { name: "Сообщество, 3 непрочитанных" })).toHaveLength(2);
  expect(screen.getAllByRole("img", { name: "Маша" }).length).toBeGreaterThan(0);
  expect(api).toHaveBeenCalledWith("/api/social/notifications/", { token: "token" });
});
