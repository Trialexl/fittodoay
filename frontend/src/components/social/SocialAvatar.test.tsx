import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";

import { SocialAvatar } from "./SocialAvatar";

afterEach(cleanup);

describe("SocialAvatar", () => {
  it("shows the profile photo with an accessible name", () => {
    render(<SocialAvatar displayName="Анна" avatarUrl="/api/social/avatar/7/" />);

    const image = screen.getByRole("img", { name: "Анна" });
    expect(image.getAttribute("src")).toBe("/api/social/avatar/7/");
  });

  it("falls back to the first display-name letter", () => {
    render(<SocialAvatar displayName="Борис" />);

    expect(screen.getByLabelText("Борис").textContent).toBe("Б");
  });
});
