import { describe, expect, it } from "vitest";
import type { ProductionRecordRowView, ProductView, RecipeLineView, RecipeView } from "../api-types";
import { ApiError } from "./api";
import {
  beforeRuns,
  canBeMade,
  leftToMake,
  LOT_HINT,
  madeDraft,
  madeLine,
  madeText,
  namesALot,
  neededFor,
  readMade,
  shortage,
  stockChanges,
  withProduced,
  withUsed,
  type MadeDraft,
} from "./production";
import { withChange, withoutRow, withRow, type Ingredient } from "./recipes";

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

const line = (ingredientVariantId: number, productName: string, unitName: string, quantity: number, more: Partial<RecipeLineView> = {}): RecipeLineView => ({
  ingredientVariantId,
  productId: 3,
  productName,
  variantLabel: "",
  unitName,
  fractional: unitName === "kg",
  quantity,
  active: true,
  tracked: true,
  onHand: 1000,
  expired: 0,
  ...more,
});
const recipe = (more: Partial<RecipeView> = {}): RecipeView => ({
  productId: 1,
  variantId: 11,
  productName: "Tocino",
  variantLabel: "250 g",
  unitName: "Pack",
  fractional: false,
  yield: 48,
  tracked: true,
  lotsTracked: false,
  lines: [line(31, "Pork", "kg", 10), line(32, "Sugar", "kg", 1.5), line(33, "Casing", "pc", 50, { tracked: false, onHand: null, expired: null })],
  ...more,
});
const vinegar: Ingredient = { variantId: 34, name: "Vinegar", unit: "kg", fractional: true, active: true };
const used = (draft: MadeDraft) => draft.rows.map(({ ingredient, quantity }) => `${ingredient?.name} ${quantity}`);

// B29
describe("the form of what was made", () => {
  it("starts with everything the recipe takes, for what is left to make", () => {
    const draft = madeDraft(recipe(), "36");
    expect(draft.produced).toBe("36");
    expect(used(draft)).toEqual(["Pork 7.5", "Sugar 1.125", "Casing 38"]);
    expect(used(madeDraft(recipe(), ""))).toEqual(["Pork ", "Sugar ", "Casing "]);
    expect(madeDraft(recipe({ yield: null, lines: [] }), "5")).toEqual({ produced: "5", rows: [] });
  });

  it("fills what was used again for each quantity typed, and nothing for one that does not read", () => {
    const draft = madeDraft(recipe(), "36");
    const more = withProduced(draft, recipe(), "96");
    expect(more.produced).toBe("96");
    expect(used(more)).toEqual(["Pork 20", "Sugar 3", "Casing 100"]);
    for (const typed of ["", "0", "-3", "1.5", "ten", "99999999"]) {
      expect(withProduced(more, recipe(), typed).produced).toBe(typed);
      expect(used(withProduced(more, recipe(), typed))).toEqual(["Pork ", "Sugar ", "Casing "]);
    }
  });

  it("keeps what somebody typed as used, and a line somebody dropped stays away", () => {
    const typed = withUsed(madeDraft(recipe(), "36"), 0, "8");
    expect(used(typed)).toEqual(["Pork 8", "Sugar 1.125", "Casing 38"]);
    expect(used(withProduced(typed, recipe(), "96"))).toEqual(["Pork 8", "Sugar 3", "Casing 100"]);
    expect(used(withProduced(withoutRow(typed, 1), recipe(), "96"))).toEqual(["Pork 8", "Casing 100"]);
  });

  it("takes an ingredient the recipe lacks, which follows nothing", () => {
    const added = withChange(withRow(madeDraft(recipe(), "36")), 3, { ingredient: vinegar });
    const typed = withUsed(added, 3, "0.5");
    expect(used(withProduced(typed, recipe(), "96"))).toEqual(["Pork 20", "Sugar 3", "Casing 100", "Vinegar 0.5"]);
  });

  const read = (draft: MadeDraft, of?: Parameters<typeof readMade>[2], shown = recipe()) => readMade(draft, shown, of);
  const lines = [
    { ingredientVariantId: 31, used: 7.5 },
    { ingredientVariantId: 32, used: 1.125 },
    { ingredientVariantId: 33, used: 38 },
  ];

  it("is sent with the day it is for, or with none", () => {
    expect(read(madeDraft(recipe(), " 36 "), { forDate: "2027-02-14" })).toEqual({ ok: true, input: { variantId: 11, produced: 36, forDate: "2027-02-14", lines } });
    const none = read(madeDraft(recipe(), "36"));
    expect(none.ok && JSON.stringify(none.input)).toBe(JSON.stringify({ variantId: 11, produced: 36, lines }));
  });

  it("sends 0 for a line at 0 and nothing of a line that was dropped", () => {
    const draft = withoutRow(withUsed(madeDraft(recipe(), "36"), 0, "0"), 1);
    expect(read(draft)).toMatchObject({ ok: true, input: { lines: [{ ingredientVariantId: 31, used: 0 }, { ingredientVariantId: 33, used: 38 }] } });
    expect(read(madeDraft(recipe({ yield: null, lines: [] }), "5"))).toMatchObject({ ok: true, input: { produced: 5, lines: [] } });
  });

  it("sends the code of its lot as lotCode, and what names none as nothing", () => {
    expect(read(madeDraft(recipe(), "36"), { lot: { ok: true, input: { code: "A1", expiresOn: "2027-03-14" } } })).toMatchObject({ ok: true, input: { lotCode: "A1", expiresOn: "2027-03-14" } });
    const dated = read(madeDraft(recipe(), "36"), { lot: { ok: true, input: { code: undefined, expiresOn: "2027-03-14" } } });
    expect(dated.ok && JSON.stringify(dated.input)).toBe(JSON.stringify({ variantId: 11, produced: 36, expiresOn: "2027-03-14", lines }));
  });

  it("says under which field what does not read is", () => {
    const whole = "Enter a whole number from 1 to 9999999.";
    for (const produced of ["", "0", "1.5", "-1", "99999999"]) expect(read(madeDraft(recipe(), produced))).toEqual({ ok: false, errors: { produced: whole } });
    expect(read(madeDraft(recipe({ fractional: true }), "0"), {}, recipe({ fractional: true }))).toEqual({
      ok: false,
      errors: { produced: "Enter a number from 0.001 to 9999999.999, with up to 3 decimals." },
    });
    const wrong = withRow(withUsed(withUsed(madeDraft(recipe(), "36"), 0, "7.1234"), 2, "3.5"));
    expect(read(wrong, { lot: { ok: false, errors: { code: "Give a lot code or an expiry date." } } })).toEqual({
      ok: false,
      errors: {
        code: "Give a lot code or an expiry date.",
        rows: {
          0: { used: "Enter a number from 0 to 9999999.999, with up to 3 decimals." },
          2: { used: "Enter a whole number from 0 to 9999999." },
          3: { ingredient: "Choose an ingredient." },
        },
      },
    });
    // One that was typed empty is not one that waits for what was made.
    expect(read(withUsed(madeDraft(recipe(), "36"), 1, ""))).toMatchObject({ ok: false, errors: { rows: { 1: {} } } });
  });

  it("asks for a lot only where goods have one", () => {
    expect(namesALot({ tracked: true, lotsTracked: true })).toBe(true);
    for (const other of [{ tracked: true, lotsTracked: false }, { tracked: false, lotsTracked: true }, {}]) expect(namesALot(other)).toBe(false);
    expect(LOT_HINT).toBe("A lot this product already has is found by its code and date.");
  });
});

// B29
describe("what the form says of the stock", () => {
  const short = (onHand: number | null, expired: number | null, quantity = "20", fractional = true) => {
    const shown = recipe({ lines: [line(31, "Pork", fractional ? "kg" : "pc", 10, { tracked: onHand !== null, onHand, expired })] });
    return shortage(withUsed(madeDraft(shown, "96"), 0, quantity).rows[0], shown);
  };

  it("is how much an ingredient is short of what can be used of it", () => {
    expect(short(15, 0)).toBe("Pork: 15 on hand, this takes 20: 5 short");
    expect(short(19, 4)).toBe("Pork: 15 on hand (4 more are expired and are not taken), this takes 20: 5 short");
    expect(short(16, 1)).toBe("Pork: 15 on hand (1 more is expired and is not taken), this takes 20: 5 short");
    expect(short(-2, 0)).toBe("Pork: -2 on hand, this takes 20: 22 short");
    // 0.3 less 0.1 is not 0.2 in binary.
    expect(short(0.3, 0.1, "0.5")).toBe("Pork: 0.2 on hand (0.1 more are expired and are not taken), this takes 0.5: 0.3 short");
  });

  it("is nothing of what there is enough of, of what is not tracked and of what does not read", () => {
    expect(short(20, 0)).toBeNull();
    expect(short(24, 4)).toBeNull();
    expect(short(null, null)).toBeNull();
    for (const typed of ["", "0", "ten"]) expect(short(-5, 0, typed)).toBeNull();
    const shown = recipe();
    const added = withUsed(withChange(withRow(madeDraft(shown, "96")), 3, { ingredient: vinegar }), 3, "7");
    expect(shortage(added.rows[3], shown)).toBeNull();
  });

  const products = [{ stockTracked: true, variants: [{ id: 34 }] }] as unknown as ProductView[];

  it("is what a save adds and takes, of what is tracked", () => {
    const shown = recipe();
    expect(stockChanges(madeDraft(shown, "96"), shown, [])).toEqual(["+96 Pack Tocino · 250 g", "-20 kg Pork", "-3 kg Sugar"]);
    const none = withUsed(madeDraft(shown, "96"), 0, "0");
    expect(stockChanges(none, shown, [])).toEqual(["+96 Pack Tocino · 250 g", "-3 kg Sugar"]);
    expect(stockChanges(madeDraft(recipe({ tracked: false }), "96"), recipe({ tracked: false }), [])).toEqual(["-20 kg Pork", "-3 kg Sugar"]);
    expect(stockChanges(madeDraft(shown, ""), shown, [])).toEqual([]);
  });

  it("says it of an ingredient the recipe lacks by its product", () => {
    const shown = recipe({ lines: [] });
    const added = withUsed(withChange(withRow(madeDraft(shown, "96")), 0, { ingredient: vinegar }), 0, "0.5");
    expect(stockChanges(added, shown, products)).toEqual(["+96 Pack Tocino · 250 g", "-0.5 kg Vinegar"]);
    expect(stockChanges(added, shown, [])).toEqual(["+96 Pack Tocino · 250 g"]);
  });
});
