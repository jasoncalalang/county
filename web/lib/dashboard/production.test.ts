import { describe, expect, it } from "vitest";
import type { ProductionRecordRowView } from "../api-types";
import { ApiError } from "./api";
import { beforeRuns, canBeMade, leftToMake, madeLine, madeText, neededFor } from "./production";

// Plan PI13 B: what the screens say of what was made, and the form that records it.

const refused = (status: number, detail?: string, errors?: Record<string, string>) => new ApiError({ status, detail, errors });

// B38
describe("a row of the day", () => {
  const row = (made?: number | null, left?: number | null) => ({ quantity: 96, made, left, variantId: 11 });

  it("says how much of it was made, and starts the form with the rest", () => {
    expect(madeText(row(60, 36))).toBe("made 60 of 96");
    expect(leftToMake(row(60, 36))).toBe("36");
    expect(leftToMake(row(0, 1.125))).toBe("1.125");
  });

  it("starts the form with nothing when nothing is left", () => {
    expect(madeText(row(96, 0))).toBe("made 96 of 96");
    expect(madeText(row(100, 0))).toBe("made 100 of 96");
    expect(leftToMake(row(96, 0))).toBe("");
  });

  it("reads as before when nothing was made, in an old unit and from an API before runs", () => {
    expect(madeText(row(0, 96))).toBeNull();
    for (const old of [row(null, null), row()]) {
      expect(madeText(old)).toBeNull();
      expect(leftToMake(old)).toBe("");
      expect(canBeMade(old)).toBe(false);
    }
    expect(canBeMade(row(0, 96))).toBe(true);
    expect(canBeMade(row(96, 0))).toBe(true);
  });
});

// B38
describe("what the ingredients are for", () => {
  const line = { productId: 1, productName: "Tocino", unit: "Pack", quantity: 96, orderCount: 1 };

  it("is what is left to make, or everything for an API before runs, which counts it all", () => {
    expect(neededFor({ lines: [{ ...line, made: 0, left: 96 }] })).toBe("Ingredients for what is left to make");
    expect(neededFor({ lines: [{ ...line, made: null, left: null }] })).toBe("Ingredients for what is left to make");
    expect(neededFor({ lines: [line] })).toBe("Ingredients for everything above");
  });
});

// B32
describe("an API before runs", () => {
  it("has no list of them, and any other failure is not that", () => {
    expect(beforeRuns(refused(404))).toBe(true);
    for (const other of [refused(500), refused(401), new Error("offline"), null]) expect(beforeRuns(other)).toBe(false);
  });
});

// B31
describe("a line of what was made", () => {
  const run: ProductionRecordRowView = {
    id: 7,
    at: "2027-02-13T23:00:00Z",
    forDate: "2027-02-14",
    variantId: 11,
    productName: "Tocino",
    variantLabel: "250 g",
    unitName: "Pack",
    produced: 96,
    actorName: "Ana",
    actorRole: "staff",
  };

  it("says what, for which day and who with the role", () => {
    expect(madeLine(run)).toEqual({ what: "96 Pack Tocino · 250 g", forDay: "for Sun, 14 Feb", who: "Ana (staff)" });
    expect(madeLine({ ...run, forDate: null, variantLabel: "", actorName: null, actorRole: "owner" })).toEqual({ what: "96 Pack Tocino", forDay: null, who: "Owner" });
  });

  it("lets no name turn the role around after it", () => {
    expect(madeLine({ ...run, actorName: "\u202eAna" }).who).toBe("Ana (staff)");
  });
});
