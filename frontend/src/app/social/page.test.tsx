import { cleanup, render, screen, waitFor } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";

import SocialRoute from "./page";

const mocks = vi.hoisted(() => ({ replace: vi.fn(), auth: { user: { id: 1 }, loading: false } as { user: { id: number } | null; loading: boolean } }));
vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: mocks.replace }) }));
vi.mock("@/state/AuthContext", () => ({ useAuth: () => mocks.auth }));
vi.mock("@/components/social/SocialPage", () => ({ SocialPage: () => <div>Social UI</div> }));

afterEach(() => { cleanup(); mocks.replace.mockReset(); mocks.auth = { user: { id: 1 }, loading: false }; });

it("renders the social application for an authenticated user", () => {
  render(<SocialRoute />);
  expect(screen.getByText("Social UI")).toBeTruthy();
});

it("redirects anonymous visitors to the landing page", async () => {
  mocks.auth = { user: null, loading: false };
  render(<SocialRoute />);
  await waitFor(() => expect(mocks.replace).toHaveBeenCalledWith("/"));
});
it('keeps only a numeric invitation through sign-in',()=>{
 history.replaceState(null,'','/social?invite=2&next=evil');mocks.auth={user:null,loading:false};render(<SocialRoute/>);history.replaceState(null,'','/');expect(mocks.replace).toHaveBeenCalledWith('/?invite=2');
});