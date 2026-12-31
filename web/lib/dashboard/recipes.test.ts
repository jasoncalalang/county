import { describe, expect, it } from "vitest";
import type { ProductionIngredientView, ProductionRunView, ProductView, RecipeView } from "../api-types";
import { ApiError } from "./api";
import { CEBU, CLOSED, MAIN } from "./branches.fixtures";
import {
  chooseFirst,
  choicesFor,
  ingredientsFor,
  ingredientsOfDay,
  ingredientText,
  needed,
  readRecipe,
  recipeDraft,
  recipeFailure,
  recipeLoadFailure,
  recipePath,
  stockText,
  withChange,
  withoutRow,
  withRow,
  type Ingredient,
  type RecipeDraft,
} from "./recipes";

// Plan PI13: what a variant is made of, as the owner writes it and the kitchen reads it.

const refused = (status: number, errors?: Record<string, string>, detail?: string) => new ApiError({ status, errors, detail });

const product = (id: number, name: string, unit: string, variants: [number, string, boolean][], over: Partial<ProductView> = {}): ProductView => ({
  id,
  name,
  unit,
  unitId: id,
  fractional: unit === "kg",
  price: 0,
  active: true,
  minOrderQuantity: 0,
  variants: variants.map(([variantId, label, active]) => ({ id: variantId, productId: id, label, active })),
  sellingUnits: [],
  ...over,
});

const pork: Ingredient = { variantId: 31, name: "Pork", unit: "kg", fractional: true, active: true };
const casing: Ingredient = { variantId: 33, name: "Casing", unit: "Piece", fractional: false, active: true };
const line = (ingredientVariantId: number, productName: string, unitName: string, quantity: number, active = true) => ({
  ingredientVariantId,
  productId: 3,
  productName,
  variantLabel: "",
  unitName,
  fractional: unitName === "kg",
  quantity,
  active,
});
const tocino: RecipeView = {
  productId: 1,
  variantId: 11,
  productName: "Tocino",
  variantLabel: "250 g",
  unitName: "Pack",
  fractional: false,
  yield: 48,
  lines: [line(31, "Pork", "kg", 10.5), line(33, "Casing", "Piece", 50)],
};
const PACK = { fractional: false };
const draft = (makes: string, ...rows: [Ingredient | null, string][]): RecipeDraft => ({
  yield: makes,
  rows: rows.map(([ingredient, quantity], key) => ({ key, ingredient, quantity })),
});
const WHOLE = "Enter a whole number from 1 to 9999999.";
const DECIMAL = "Enter a number from 0.001 to 9999999.999, with up to 3 decimals.";

// A34
describe("the recipe form", () => {
  it("reads and saves the recipe of one variant", () => {
    expect(recipePath(1, 11)).toBe("/products/1/variants/11/recipe");
    expect(() => recipePath(1, Number.NaN)).toThrow(RangeError);
    expect(() => recipePath(-1, 11)).toThrow(RangeError);
  });

  it("offers every variant in use as an ingredient, and never what it makes", () => {
    const products = [
      product(1, "Tocino", "Pack", [[11, "250 g", true], [12, "500 g", true]]),
      product(3, "Pork", "kg", [[31, "", true]]),
      product(4, "Flour", "kg", [[41, "White", true], [42, "Brown", false]]),
      product(5, "Lard", "kg", [[51, "", true]], { active: false }),
    ];
    expect(ingredientsFor(products, 11)).toEqual([
      { variantId: 12, name: "Tocino · 500 g", unit: "Pack", fractional: false, active: true },
      pork,
      { variantId: 41, name: "Flour · White", unit: "kg", fractional: true, active: true },
    ]);
  });

  it("starts from what is stored", () => {
    expect(recipeDraft(tocino)).toEqual(draft("48", [pork, "10.5"], [casing, "50"]));
  });

  it("starts with a line to fill in when nothing is stored", () => {
    expect(recipeDraft({ ...tocino, yield: null, lines: [] })).toEqual(draft("", [null, ""]));
  });

  it("adds, changes and drops a line, and each keeps the key it has", () => {
    const two = withRow(draft("48", [pork, "10"]));
    expect(two).toEqual(draft("48", [pork, "10"], [null, ""]));
    const chosen = withChange(two, 1, { ingredient: casing });
    expect(chosen).toEqual(draft("48", [pork, "10"], [casing, ""]));
    const left = withoutRow(chosen, 0);
    expect(left).toEqual({ yield: "48", rows: [{ key: 1, ingredient: casing, quantity: "" }] });
    expect(withRow(left).rows.map(({ key }) => key)).toEqual([1, 2]);
    expect(withRow({ yield: "48", rows: [] }).rows).toHaveLength(1);
  });

  it("holds 30 lines at the most", () => {
    const full = draft("48", ...Array.from({ length: 30 }, (): [Ingredient | null, string] => [null, ""]));
    expect(withRow(full)).toEqual(full);
  });

  it("offers no ingredient twice, and keeps a line's own when that is no longer in use", () => {
    const lard: Ingredient = { ...pork, variantId: 51, name: "Lard", active: false };
    const form = draft("48", [pork, "10"], [lard, "1"], [null, ""]);
    const names = (key: number) => choicesFor(form, key, [pork, casing]).map(({ name }) => name);
    expect(names(0)).toEqual(["Pork", "Casing"]);
    expect(names(1)).toEqual(["Casing", "Lard"]);
    expect(names(2)).toEqual(["Casing"]);
  });

  it("is sent with what it makes and what goes in", () => {
    expect(readRecipe(draft(" 48 ", [pork, "10.125"], [casing, " 50 "]), PACK)).toEqual({
      ok: true,
      input: { yield: 48, lines: [{ ingredientVariantId: 31, quantity: 10.125 }, { ingredientVariantId: 33, quantity: 50 }] },
    });
    expect(readRecipe(draft("0.001", [pork, "9999999.999"]), { fractional: true })).toEqual({
      ok: true,
      input: { yield: 0.001, lines: [{ ingredientVariantId: 31, quantity: 9999999.999 }] },
    });
  });

  it.each(["", "0", "-1", "48.5", "10000000", "1e3", "abc"])("does not make %j of a whole unit", (makes) => {
    expect(readRecipe(draft(makes, [pork, "10"]), PACK)).toEqual({ ok: false, errors: { yield: WHOLE } });
  });

  it.each(["", "0", "0.0001", "10000000", "1,5", "abc"])("does not take %j of a unit with decimals", (quantity) => {
    expect(readRecipe(draft("48", [casing, "50"], [pork, quantity]), PACK)).toEqual({ ok: false, errors: { rows: { 1: { quantity: DECIMAL } } } });
  });

  it("names every field at fault, each row's by its key", () => {
    expect(readRecipe({ yield: "x", rows: [{ key: 4, ingredient: null, quantity: "" }, { key: 7, ingredient: casing, quantity: "1.5" }] }, PACK)).toEqual({
      ok: false,
      errors: { yield: WHOLE, rows: { 4: { ingredient: "Choose an ingredient." }, 7: { quantity: WHOLE } } },
    });
  });

  it("is made of something", () => {
    expect(readRecipe(draft("48"), PACK)).toEqual({ ok: false, errors: { lines: "Use 1 to 30 ingredients." } });
  });

  it("puts a refused line on its row, wherever that has moved to", () => {
    const form: RecipeDraft = { yield: "48", rows: [{ key: 4, ingredient: pork, quantity: "10" }, { key: 7, ingredient: casing, quantity: "50" }] };
    expect(recipeFailure(refused(422, { "lines[1].quantity": "Use a whole number" }), form)).toEqual({ rows: { 7: { quantity: "Use a whole number" } } });
    expect(
      recipeFailure(refused(422, { yield: "Use 0.001 or more", "lines[0].ingredientVariantId": "This ingredient is no longer in use", "lines[0].quantity": "Use at most 9999999.999" }), form),
    ).toEqual({ yield: "Use 0.001 or more", rows: { 4: { ingredient: "This ingredient is no longer in use", quantity: "Use at most 9999999.999" } } });
    expect(recipeFailure(refused(422, { lines: "Name each ingredient once" }), form)).toEqual({ lines: "Name each ingredient once" });
  });

  it("says any other refusal under the form", () => {
    const form = draft("48", [pork, "10"]);
    expect(recipeFailure(refused(422, { body: "Malformed" }), form)).toEqual({ form: "Malformed" });
    expect(recipeFailure(refused(422, { "lines[9].quantity": "Use a whole number" }), form)).toEqual({ form: "Use a whole number" });
    expect(recipeFailure(refused(404), form)).toEqual({ form: "This product or an ingredient no longer exists." });
    expect(recipeFailure(refused(403), form)).toEqual({ form: "Only the owner can do this" });
    expect(recipeFailure(refused(500), form)).toEqual({ form: "Could not save, try again" });
    expect(recipeFailure(refused(401), form)).toEqual({});
  });
});

describe("what is needed", () => {
  // A35, with the vectors of the API's RecipeRulesTest (A1).
  it.each([
    [10, 96, 48, true, 20],
    [1.5, 96, 48, true, 3],
    [50, 96, 48, false, 100],
    [10, 50, 48, true, 10.417],
    [50, 50, 48, false, 53],
    [1, 1, 3, true, 0.333],
    [1, 2, 3, true, 0.667],
    [0.001, 1, 2, true, 0.001],
    [1, 6, 3, false, 2],
    [50, 48, 48, false, 50],
    [1, 0, 1, false, 0],
  ])("of %d a batch, for %d where a batch makes %d (decimals: %s) is %d", (quantity, made, makes, fractional, expected) => {
    expect(needed(quantity, made, makes, fractional)).toBe(expected);
  });

  it("is exact beyond what a double multiplies", () => {
    expect(needed(9999999.999, 9999999.999, 9999999.999, true)).toBe(9999999.999);
    expect(needed(0.1, 3, 0.3, false)).toBe(1);
  });
});

describe("the ingredients of a day", () => {
  const porkNeeded: ProductionIngredientView = { variantId: 31, productId: 3, productName: "Pork", variantLabel: "", unit: "kg", needed: 20, onHand: 15, expired: 0, shortBy: 5 };

  // A35
  it("say what is needed, there and missing", () => {
    expect(ingredientText(porkNeeded)).toBe("needs 20 kg, 15 on hand, short by 5");
    expect(ingredientText({ ...porkNeeded, onHand: 19, expired: 4 })).toBe("needs 20 kg, 19 on hand, 4 expired, short by 5");
    expect(ingredientText({ ...porkNeeded, onHand: 25, shortBy: 0 })).toBe("needs 20 kg, 25 on hand");
    expect(ingredientText({ ...porkNeeded, needed: 0.5, onHand: null, expired: null, shortBy: null })).toBe("needs 0.5 kg, not tracked");
  });

  // Plan PI15, B-W7: with no branch chosen the API says of no stock, tracked or not.
  it("say no more than what is needed while no branch is chosen", () => {
    expect(ingredientText({ ...porkNeeded, onHand: null, expired: null, shortBy: null }, true)).toBe("needs 20 kg");
    expect(ingredientText(porkNeeded, false)).toBe("needs 20 kg, 15 on hand, short by 5");
  });

  it("have a line that asks for a branch while two are open and none is chosen", () => {
    expect(chooseFirst([MAIN, CEBU], null)).toBe("Choose a branch to see what is on hand and what is short.");
    expect(chooseFirst([MAIN, CEBU], CEBU)).toBeNull();
    for (const open of [[], [MAIN], [MAIN, CLOSED]]) expect(chooseFirst(open, null)).toBeNull();
  });

  it("have the stock of what is made worded alike", () => {
    expect(stockText({ onHand: 12, expired: 0 })).toBe("12 on hand");
    expect(stockText({ onHand: -3, expired: 2 })).toBe("-3 on hand, 2 expired");
    expect(stockText({ onHand: null, expired: null })).toBeNull();
    expect(stockText({})).toBeNull();
  });

  // A36
  const day = (over: Partial<ProductionRunView>): ProductionRunView => ({
    date: "2026-12-30",
    lines: [
      { productId: 1, productName: "Tocino", variantId: 11, variantLabel: "250 g", unit: "Pack", quantity: 96, orderCount: 2, recipe: true, onHand: 0, expired: 0 },
      { productId: 2, productName: "Longganisa", variantId: 21, variantLabel: "", unit: "Pack", quantity: 5, orderCount: 1, recipe: false, onHand: null, expired: null },
    ],
    unconfirmedCount: 0,
    ...over,
  });

  it("come with the rows they leave out", () => {
    expect(ingredientsOfDay(day({ ingredients: [porkNeeded] }))).toEqual({ needs: [porkNeeded], without: ["Longganisa"] });
  });

  // Finding 3 of the review of PR B: they are for what is left to make.
  it("leave out no row that is made, and still one whose rest is not known", () => {
    const withoutOf = (left?: number | null) => {
      const { lines } = day({});
      return ingredientsOfDay(day({ ingredients: [porkNeeded], lines: [lines[0], { ...lines[1], left }] }))?.without;
    };
    expect(withoutOf(0)).toEqual([]);
    for (const left of [2, null, undefined]) expect(withoutOf(left)).toEqual(["Longganisa"]);
  });

  it("are not shown for an API release before recipes, nor for a day whose rows have none", () => {
    expect(ingredientsOfDay(day({}))).toBeNull();
    expect(ingredientsOfDay(day({ ingredients: [] }))).toBeNull();
  });
});

// A36
describe("a recipe that cannot be read", () => {
  it("is of an API release before recipes when there is no such path", () => {
    expect(recipeLoadFailure(refused(404))).toBe("unavailable");
  });

  it("is to be tried again otherwise", () => {
    expect(recipeLoadFailure(refused(500))).toBe("retry");
    expect(recipeLoadFailure(new TypeError("fetch failed"))).toBe("retry");
  });
});
