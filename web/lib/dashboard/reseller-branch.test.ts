import { describe, expect, it } from "vitest";
import type { ResellerView } from "../api-types";
import { ApiError } from "./api";
import { CEBU, CLOSED, MAIN } from "./branches.fixtures";
import { moveChoices, movedMessage, moveFailure, withBranch } from "./reseller-branch";

// Plan PI15, B-W7: the owner moves a reseller to another branch.

const ROSA = { id: 4, name: "Aling Rosa", branchId: 3, lastOrderAt: "2026-11-15T02:00:00Z", deliveryDays: [2] } as ResellerView;
const refused = (status: number, errors?: Record<string, string>) => new ApiError({ status, errors });

describe("where a reseller can be moved", () => {
  it("is every other open branch", () => {
    expect(moveChoices([MAIN, CEBU, CLOSED], ROSA)).toEqual([{ id: 4, label: "Cebu" }]);
    expect(moveChoices([MAIN, CEBU, CLOSED], { branchId: 4 })).toEqual([{ id: 3, label: "Main" }]);
  });

  it("is nowhere while one is open, and before branches", () => {
    for (const branches of [[], [MAIN], [MAIN, CLOSED]]) expect(moveChoices(branches, ROSA)).toEqual([]);
  });
});

describe("a move", () => {
  it("changes only the branch of the row: the answer does not say when they last ordered", () => {
    const answer: ResellerView = { ...ROSA, branchId: 4, lastOrderAt: null };
    expect(withBranch(ROSA, answer)).toEqual({ ...ROSA, branchId: 4 });
  });

  it("is said with the branch they are at now", () => {
    expect(movedMessage({ name: "Aling Rosa", branchId: 4 }, [MAIN, CEBU])).toBe("Aling Rosa is now at Cebu");
  });

  it("is refused under the field, or in a toast", () => {
    expect(moveFailure(refused(422, { branchId: "This branch is closed" }))).toEqual({ field: "This branch is closed" });
    expect(moveFailure(refused(404))).toEqual({ toast: "This reseller or branch no longer exists. Reload and try again." });
    expect(moveFailure(refused(403))).toEqual({ toast: "Only the owner can do this" });
    expect(moveFailure(new TypeError("Failed to fetch"))).toEqual({ toast: "Could not save, try again" });
    expect(moveFailure(refused(401))).toEqual({});
  });
});
