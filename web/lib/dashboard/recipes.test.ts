import { describe, expect, it } from "vitest";
import type { ProductView, RecipeView } from "../api-types";
import { ApiError } from "./api";
import {
  choicesFor,
  ingredientsFor,
  readRecipe,
  recipeDraft,
  recipeFailure,
  recipePath,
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
