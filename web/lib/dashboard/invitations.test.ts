import { describe, expect, it, vi } from "vitest";
import type { OpenInvitationView } from "../api-types";
import { ApiError } from "./api";
import { loadInvitations } from "./invitations";

// The invitations a signed-in person can accept. An API from before staff has no such list and
// answers 404: the set-up screen then shows no cards and no error.

const invitation: OpenInvitationView = {
  id: 4,
  businessName: "Nena's",
  invitedAt: "2026-12-03T05:00:00Z",
  expiresAt: "2026-12-10T05:00:00Z",
};

describe("loadInvitations", () => {
  it("asks for the invitations and returns them", async () => {
    const get = vi.fn().mockResolvedValue([invitation]);
    expect(await loadInvitations(get)).toEqual([invitation]);
    expect(get).toHaveBeenCalledWith("/invitations");
  });

  it("is empty when there are none", async () => {
    expect(await loadInvitations(vi.fn().mockResolvedValue([]))).toEqual([]);
  });

  it("is empty on a 404: an older API has no invitations", async () => {
    expect(await loadInvitations(vi.fn().mockRejectedValue(new ApiError({ status: 404 })))).toEqual([]);
  });

  it("throws on any other failure, so the screen can tell it from none", async () => {
    await expect(loadInvitations(vi.fn().mockRejectedValue(new ApiError({ status: 500 })))).rejects.toBeInstanceOf(ApiError);
    await expect(loadInvitations(vi.fn().mockRejectedValue(new TypeError("network")))).rejects.toThrow("network");
  });
});
