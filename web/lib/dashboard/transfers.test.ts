import { describe, expect, it } from "vitest";
import type { TransferLineView, TransferView } from "../api-types";
import { ApiError } from "./api";
import { CEBU, CLOSED, MAIN } from "./branches.fixtures";
import { beforeTransfers, transferSaid } from "./transfers";

// Plan PI15, C-W1: what the list of transfers says.

const line = (more: Partial<TransferLineView> = {}): TransferLineView => ({ variantId: 12, productName: "Tocino", variantLabel: "250 g", unitName: "Pack", quantity: 5, lotId: null, lotCode: "", expiresOn: null, ...more });
const transfer = (more: Partial<TransferView> = {}): TransferView => ({ id: 7, fromBranchId: 3, toBranchId: 4, at: "2027-02-14T02:00:00Z", note: "", actorName: "Liza", actorRole: "staff", lines: [line()], ...more });

describe("a transfer", () => {
  it("says from where to where, what went and who moved it", () => {
    expect(transferSaid(transfer(), [MAIN, CEBU])).toEqual({ way: "From Main to Cebu", goods: ["5 Pack Tocino · 250 g"], who: "Liza (staff)" });
  });

  it("names the lot goods were of", () => {
    const lines = [line({ quantity: 0.5 }), line({ lotId: 21, lotCode: "A1", expiresOn: "2027-02-20" }), line({ lotId: 22, expiresOn: "2027-02-21" })];
    expect(transferSaid(transfer({ lines }), [MAIN, CEBU]).goods).toEqual(["0.5 Pack Tocino · 250 g", "5 Pack Tocino · 250 g: A1, expires 20 Feb 2027", "5 Pack Tocino · 250 g: Expires 21 Feb 2027"]);
  });

  it("names a closed branch, and says so of one it does not know", () => {
    expect(transferSaid(transfer({ toBranchId: 5 }), [MAIN, CLOSED]).way).toBe("From Main to Davao");
    expect(transferSaid(transfer({ toBranchId: 99 }), [MAIN, CEBU]).way).toBe("From Main to another branch");
  });
});

describe("the list of transfers", () => {
  it("is not there yet on a 404, and any other failure is something else", () => {
    expect(beforeTransfers(new ApiError({ status: 404 }))).toBe(true);
    for (const error of [new ApiError({ status: 500 }), new TypeError("Failed to fetch"), null]) expect(beforeTransfers(error)).toBe(false);
  });
});
