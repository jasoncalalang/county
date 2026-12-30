import { describe, expect, it } from "vitest";
import type { ProductView, SellingUnitView, UnitView, VariantView } from "../api-types";
import { ApiError } from "./api";
import {
  containsText,
  putOnSale,
  putOnSaleQuestion,
  saleSwitch,
  sellingUnitEdit,
  sellingUnitFailure,
  sellingUnitInput,
  unitsFor,
  validateContains,
  withSellingUnit,
} from "./selling-units";

// Plan PI9, W9: the units a product is sold by. What one may contain, the requests that add and
// change one, the units a product can still be sold by, and what a refusal says.

const CONTAINS_MESSAGE = "Use a whole number from 2 to 1000.";
const PRICE_MESSAGE = "Enter a price above ₱0.00.";

function form(fields: Record<string, string>): FormData {
  const data = new FormData();
  for (const [key, value] of Object.entries(fields)) data.set(key, value);
  return data;
}

const unit = (id: number, name: string, active = true): UnitView => ({ id, name, fractional: false, active });
const sold = (id: number, unitId: number, contains: number, active = true): SellingUnitView => ({
  id,
  variantId: 8,
  unitId,
  unit: `Unit ${unitId}`,
  fractional: false,
  contains,
  price: 100,
  active,
});

describe("validateContains", () => {
  it("accepts whole numbers from 2 to 1000", () => {
    for (const text of ["2", "24", " 24 ", "1000"]) expect(validateContains(text), text).toBeNull();
  });

  it("refuses 1, more than 1000, a fraction and anything that is not a number", () => {
    for (const text of ["", " ", "0", "1", "1001", "-2", "2.5", "24.0", "1e2", "0x10", "1,000", "abc"]) {
      expect(validateContains(text), text).toBe(CONTAINS_MESSAGE);
    }
  });
});

describe("sellingUnitInput", () => {
  it("names the variant it is for, and reads the unit, how many it contains and its price", () => {
    expect(sellingUnitInput(8, form({ unitId: "7", quantity: " 24 ", price: "₱2,400.00" }))).toEqual({
      ok: true,
      input: { variantId: 8, unitId: 7, contains: 24, price: 2400 },
    });
  });

  it("names every field at fault", () => {
    expect(sellingUnitInput(8, form({}))).toEqual({
      ok: false,
      errors: { unitId: "Choose a unit", contains: CONTAINS_MESSAGE, price: PRICE_MESSAGE },
    });
    expect(sellingUnitInput(8, form({ unitId: "7", quantity: "1", price: "2400" }))).toEqual({
      ok: false,
      errors: { contains: CONTAINS_MESSAGE },
    });
    expect(sellingUnitInput(8, form({ unitId: "7", quantity: "24", price: "0" }))).toEqual({ ok: false, errors: { price: PRICE_MESSAGE } });
    expect(sellingUnitInput(8, form({ unitId: "x", quantity: "24", price: "1" }))).toEqual({ ok: false, errors: { unitId: "Choose a unit" } });
  });
});

describe("sellingUnitEdit", () => {
  it("reprices without saying anything of active, so that a new price never restores", () => {
    expect(sellingUnitEdit({ price: 2400 }, { price: 2500 })).toEqual({ price: 2500 });
  });

  it("retires and restores at the price it has", () => {
    expect(sellingUnitEdit({ price: 2400 }, { active: false })).toEqual({ price: 2400, active: false });
    expect(sellingUnitEdit({ price: 2400 }, { active: true })).toEqual({ price: 2400, active: true });
  });
});

describe("containsText", () => {
  it("says how many of the product's base unit one holds", () => {
    expect(containsText({ unit: "Pack" }, { unit: "Case", contains: 24 })).toBe("1 Case = 24 Pack");
  });

  it("says that the base unit is the one the others are counted in", () => {
    expect(containsText({ unit: "Pack" }, { unit: "Pack", contains: 1 })).toBe("Base unit");
  });
});

describe("unitsFor", () => {
  const units = [unit(1, "Pack"), unit(2, "Case"), unit(3, "Crate", false), unit(4, "Box"), unit(5, "Sack")];

  it("leaves out retired units, the base unit and the units the variant is already sold by", () => {
    expect(unitsFor([sold(10, 1, 1), sold(11, 2, 24)], units).map((u) => u.name)).toEqual(["Box", "Sack"]);
  });

  it("offers a unit again once the variant is no longer sold by it, and never its base unit", () => {
    expect(unitsFor([sold(10, 1, 1, false), sold(11, 2, 24, false)], units).map((u) => u.name)).toEqual(["Case", "Box", "Sack"]);
  });

  it("offers a unit that another variant of the product is sold by", () => {
    const other: SellingUnitView = { ...sold(13, 2, 24), variantId: 9 };
    expect(unitsFor([sold(10, 1, 1), sold(12, 4, 6)], units).map((u) => u.name)).toEqual(["Case", "Sack"]);
    expect(unitsFor([{ ...sold(14, 1, 1), variantId: 9 }, other], units).map((u) => u.name)).toEqual(["Box", "Sack"]);
  });
});

describe("withSellingUnit", () => {
  const base = sold(10, 1, 1);
  const product: ProductView = { id: 3, name: "Longganisa", unit: "Pack", unitId: 1, price: 100, active: true, minOrderQuantity: 0, sellingUnits: [base, sold(11, 2, 24)] };

  it("adds one after the others and replaces one that was saved", () => {
    expect(withSellingUnit(product, sold(12, 4, 6)).sellingUnits?.map((s) => s.id)).toEqual([10, 11, 12]);
    const saved = withSellingUnit(product, { ...sold(11, 2, 24), price: 250 });
    expect(saved.sellingUnits?.map((s) => s.price)).toEqual([100, 250]);
  });

  it("replaces the base unit, whose price is the product's", () => {
    expect(withSellingUnit(product, { ...base, price: 115 }).sellingUnits).toMatchObject([{ id: 10, price: 115 }, { id: 11, price: 100 }]);
  });

  it("leaves the product it was given as it was", () => {
    withSellingUnit(product, { ...base, price: 115 });
    expect(product.sellingUnits?.[0].price).toBe(100);
  });
});

describe("sellingUnitFailure", () => {
  const refused = (status: number, more: { detail?: string; errors?: Record<string, string> } = {}) => new ApiError({ status, ...more });

  it("puts each field's message on its field", () => {
    expect(sellingUnitFailure(refused(422, { errors: { unitId: "This unit is retired", contains: "Use a whole number from 2 to 1000" } }))).toEqual({
      unitId: "This unit is retired",
      contains: "Use a whole number from 2 to 1000",
    });
    expect(sellingUnitFailure(refused(422, { errors: { price: "must be greater than 0" } }))).toEqual({ price: "must be greater than 0" });
  });

  it("gives a message with no field of its own to the form: a unit in use again, an unreadable body", () => {
    expect(sellingUnitFailure(refused(422, { errors: { active: "This variant is already sold by this unit" } }))).toEqual({
      form: "This variant is already sold by this unit",
    });
    expect(sellingUnitFailure(refused(422, { errors: { body: "Send a selling unit" } }))).toEqual({ form: "Send a selling unit" });
  });

  it("says that a variant has no room for one more", () => {
    expect(sellingUnitFailure(refused(409, { detail: "A variant has at most 5 selling units" }))).toEqual({
      form: "A variant has at most 5 selling units, retired ones included. Restore one you have.",
    });
  });

  it("says when the product or the unit is gone, and nothing on a 401", () => {
    expect(sellingUnitFailure(refused(404))).toEqual({ form: "This product or unit no longer exists." });
    expect(sellingUnitFailure(refused(401))).toEqual({});
  });

  it("says who may on a 403, and try again for the rest", () => {
    expect(sellingUnitFailure(refused(403))).toEqual({ form: "Only the owner can do this" });
    expect(sellingUnitFailure(refused(409, { detail: "Something else" }))).toEqual({ form: "Could not save, try again" });
    expect(sellingUnitFailure(refused(500))).toEqual({ form: "Could not save, try again" });
    expect(sellingUnitFailure(new TypeError("Failed to fetch"))).toEqual({ form: "Could not save, try again" });
  });
});

// Plan PI13, A43: a unit that never had a price is on sale from the moment it gets one.
describe("a selling unit that never had a price", () => {
  const refused = (errors: Record<string, string>) => new ApiError({ status: 422, errors });

  it("takes one together with going on sale, as no new price of another unit does", () => {
    expect(putOnSale(50)).toEqual({ price: 50, active: true });
    expect(sellingUnitEdit({ price: 45 }, { price: 50 })).toEqual({ price: 50 });
  });

  it("has no switch: there is no price to restore it at", () => {
    expect(saleSwitch({ price: 0, active: false })).toBeNull();
    expect(saleSwitch({ price: 50, active: false })).toBe("Retired");
    expect(saleSwitch({ price: 50, active: true })).toBe("Active");
  });

  const variant = (active: boolean, label = "Brown") => ({ id: 8, productId: 1, label, active });
  const flour = (active: boolean, ...variants: VariantView[]) => ({ name: "Flour", active, variants });
  const kilo = (variantLabel = "Brown") => ({ variantId: 8, variantLabel, unit: "kg" });

  it("asks before every reseller sees it", () => {
    expect(putOnSaleQuestion(flour(true, variant(true, "")), kilo(""), 50)).toBe(
      "Sell Flour at ₱50.00 per kg? It will be on every reseller's price list.",
    );
    expect(putOnSaleQuestion(flour(true, variant(true)), { ...kilo(), unit: "Sack" }, 1200)).toBe(
      "Sell Flour · Brown at ₱1,200.00 per Sack? It will be on every reseller's price list.",
    );
    const another = { id: 9, productId: 1, label: "White", active: false };
    expect(putOnSaleQuestion(flour(true, another, variant(true)), kilo(), 50)).toContain("It will be on every reseller's price list.");
    const older = { name: "Flour", active: true };
    expect(putOnSaleQuestion(older, { unit: "kg" }, 50)).toBe("Sell Flour at ₱50.00 per kg? It will be on every reseller's price list.");
  });

  it("asks what has to be active first, when no reseller sees it until then", () => {
    expect(putOnSaleQuestion(flour(false, variant(true)), kilo(), 50)).toBe(
      "Sell Flour · Brown at ₱50.00 per kg? It goes on every reseller's price list when you make Flour active.",
    );
    expect(putOnSaleQuestion(flour(true, variant(false)), kilo(), 50)).toBe(
      "Sell Flour · Brown at ₱50.00 per kg? It goes on every reseller's price list when you make Flour · Brown active.",
    );
    expect(putOnSaleQuestion(flour(false, variant(false)), kilo(), 50)).toBe(
      "Sell Flour · Brown at ₱50.00 per kg? It goes on every reseller's price list when you make Flour and Flour · Brown active.",
    );
    expect(putOnSaleQuestion(flour(false, variant(false, "")), kilo(""), 50)).toBe(
      "Sell Flour at ₱50.00 per kg? It goes on every reseller's price list when you make Flour active.",
    );
  });

  it("says what a refusal is about: on the price, or for the form", () => {
    expect(sellingUnitFailure(refused({ active: "Put it on sale to give it a price" }))).toEqual({ form: "Put it on sale to give it a price" });
    expect(sellingUnitFailure(refused({ price: "Use a price above 0" }))).toEqual({ price: "Use a price above 0" });
  });
});
