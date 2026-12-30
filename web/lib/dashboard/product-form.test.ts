import { describe, expect, it } from "vitest";
import type { ProductView, SellingUnitView, UnitView } from "../api-types";
import { ApiError } from "./api";
import { priceInitial } from "./price";
import {
  addNotForSaleFailure,
  addProductFailure,
  basePrice,
  basePriceEdit,
  firstPrice,
  minimumInitial,
  minimumLabel,
  notForSale,
  priceCell,
  productBody,
  productChange,
  readNotForSaleForm,
  readProductForm,
  saveProductFailure,
  validateProductMinimum,
  validateProductName,
  validateProductPrice,
} from "./product-form";

// The products page's form logic: what the owner typed into a request, the messages under the
// fields, and what a refusal from the API says. These pin what the page did before it moved.

const NAME_MESSAGE = "Use 1 to 80 characters.";
const PRICE_MESSAGE = "Enter a price above ₱0.00.";
const WHOLE_MESSAGE = "Enter a whole number from 0 to 9999";
const DECIMAL_MESSAGE = "Enter a number from 0 to 9999, with up to 3 decimals";

const product = (over: Partial<ProductView> = {}): ProductView => ({
  id: 1,
  name: "Pandesal",
  unit: "Pack",
  unitId: 1,
  fractional: false,
  price: 120,
  active: true,
  minOrderQuantity: 0,
  ...over,
});

const PACK = 1;
const GRAM = 2;
const units: UnitView[] = [
  { id: PACK, name: "Pack", fractional: false, active: true },
  { id: GRAM, name: "Gram", fractional: true, active: true },
];

function form(fields: Record<string, string>): FormData {
  const data = new FormData();
  for (const [key, value] of Object.entries(fields)) data.set(key, value);
  return data;
}

describe("validateProductName", () => {
  it("accepts 1 to 80 characters once trimmed", () => {
    expect(validateProductName("Pandesal")).toBeNull();
    expect(validateProductName("  x  ")).toBeNull();
    expect(validateProductName("a".repeat(80))).toBeNull();
    expect(validateProductName(`  ${"a".repeat(80)}  `)).toBeNull();
  });

  it("asks for 1 to 80 characters when it is empty, blank or longer", () => {
    expect(validateProductName("")).toBe(NAME_MESSAGE);
    expect(validateProductName("   ")).toBe(NAME_MESSAGE);
    expect(validateProductName("a".repeat(81))).toBe(NAME_MESSAGE);
  });
});

describe("validateProductPrice", () => {
  it("accepts a price readPrice accepts", () => {
    expect(validateProductPrice("120")).toBeNull();
    expect(validateProductPrice("₱1,200.50")).toBeNull();
  });

  it("asks for a price above zero otherwise", () => {
    for (const bad of ["", "abc", "0", "-5", "1e5", "1.234", "10000000000"]) expect(validateProductPrice(bad)).toBe(PRICE_MESSAGE);
  });
});

describe("validateProductMinimum", () => {
  it("reads an empty box, blanks and zero as no minimum", () => {
    for (const fractional of [true, false]) {
      for (const none of ["", "   ", "0", "0.000"]) expect(validateProductMinimum(none, fractional)).toBeNull();
    }
  });

  it("accepts a whole number for every unit and a fraction where the unit takes one", () => {
    expect(validateProductMinimum("5", false)).toBeNull();
    expect(validateProductMinimum("9999", false)).toBeNull();
    expect(validateProductMinimum("5.0", true)).toBeNull();
    expect(validateProductMinimum("2.5", true)).toBeNull();
    expect(validateProductMinimum("0.001", true)).toBeNull();
    expect(validateProductMinimum("9999", true)).toBeNull();
  });

  it("asks for a whole number when the unit takes no fractions", () => {
    expect(validateProductMinimum("2.5", false)).toBe(WHOLE_MESSAGE);
  });

  it("refuses a negative, one above 9999, a fourth decimal and text", () => {
    for (const bad of ["-1", "10000", "1.2345", "abc", "1e3", "2,5"]) {
      expect(validateProductMinimum(bad, true)).toBe(DECIMAL_MESSAGE);
      expect(validateProductMinimum(bad, false)).toBe(WHOLE_MESSAGE);
    }
  });
});

describe("minimumLabel", () => {
  it("says None for no minimum", () => {
    expect(minimumLabel({ minOrderQuantity: 0, unit: "kg" })).toBe("None");
  });

  it("gives the minimum with the product's unit, without trailing zeros", () => {
    expect(minimumLabel({ minOrderQuantity: 5, unit: "kg" })).toBe("5 kg");
    expect(minimumLabel({ minOrderQuantity: 2.5, unit: "kg" })).toBe("2.5 kg");
    expect(minimumLabel({ minOrderQuantity: 12, unit: "pack" })).toBe("12 pack");
    expect(minimumLabel({ minOrderQuantity: 0.001, unit: "kg" })).toBe("0.001 kg");
  });
});

describe("minimumInitial", () => {
  it("starts an inline edit empty when there is no minimum", () => {
    expect(minimumInitial({ minOrderQuantity: 0 })).toBe("");
  });

  it("starts it from the minimum as a plain number, without trailing zeros", () => {
    expect(minimumInitial({ minOrderQuantity: 5 })).toBe("5");
    expect(minimumInitial({ minOrderQuantity: 2.5 })).toBe("2.5");
    expect(minimumInitial({ minOrderQuantity: 0.001 })).toBe("0.001");
  });

  it("reads back as the same minimum", () => {
    for (const minOrderQuantity of [0, 5, 2.5, 9999]) {
      expect(productChange("minimum", minimumInitial({ minOrderQuantity }), product({ unit: "Gram", fractional: true, minOrderQuantity: 1 }))).toEqual({ minOrderQuantity });
    }
  });
});

describe("readProductForm", () => {
  it("builds an active product from the name, unit and price", () => {
    const read = readProductForm(form({ name: "  Pandesal  ", unitId: String(GRAM), price: "₱ 1,200.50" }), units);
    expect(read).toEqual({ ok: true, input: { name: "Pandesal", unitId: GRAM, price: 1200.5, active: true, minOrderQuantity: 0 } });
  });

  it("accepts a name of exactly 80 characters", () => {
    const name = "a".repeat(80);
    expect(readProductForm(form({ name, unitId: String(PACK), price: "5" }), units)).toMatchObject({ ok: true, input: { name } });
  });

  it("names the field when the name is missing, blank or too long", () => {
    for (const name of ["", "   ", "a".repeat(81)]) {
      expect(readProductForm(form({ name, unitId: String(PACK), price: "5" }), units)).toEqual({ ok: false, errors: { name: NAME_MESSAGE } });
    }
  });

  it("names the field when the price does not read", () => {
    for (const price of ["", "abc", "0", "1e5", "1.234", "10000000000"]) {
      expect(readProductForm(form({ name: "Pandesal", unitId: String(PACK), price }), units)).toEqual({ ok: false, errors: { price: PRICE_MESSAGE } });
    }
  });

  it("reports the name and the price together", () => {
    expect(readProductForm(form({ name: "", unitId: String(PACK), price: "" }), units)).toEqual({
      ok: false,
      errors: { name: NAME_MESSAGE, price: PRICE_MESSAGE },
    });
  });

  it("carries the minimum, an empty box being none", () => {
    const read = readProductForm(form({ name: "Tocino", unitId: String(GRAM), price: "320", minOrderQuantity: " 2.5 " }), units);
    expect(read).toEqual({ ok: true, input: { name: "Tocino", unitId: GRAM, price: 320, active: true, minOrderQuantity: 2.5 } });
    expect(readProductForm(form({ name: "Tocino", unitId: String(GRAM), price: "320", minOrderQuantity: "" }), units)).toMatchObject({
      input: { minOrderQuantity: 0 },
    });
    expect(readProductForm(form({ name: "Tocino", unitId: String(GRAM), price: "320" }), units)).toMatchObject({ input: { minOrderQuantity: 0 } });
  });

  it("names the minimum when it does not read for the unit, with the other fields", () => {
    expect(readProductForm(form({ name: "Pandesal", unitId: String(PACK), price: "5", minOrderQuantity: "2.5" }), units)).toEqual({
      ok: false,
      errors: { minOrderQuantity: WHOLE_MESSAGE },
    });
    expect(readProductForm(form({ name: "", unitId: String(GRAM), price: "", minOrderQuantity: "10000" }), units)).toEqual({
      ok: false,
      errors: { name: NAME_MESSAGE, price: PRICE_MESSAGE, minOrderQuantity: DECIMAL_MESSAGE },
    });
  });

  it("treats a missing price field like an empty one", () => {
    expect(readProductForm(form({ name: "Pandesal", unitId: String(PACK) }), units)).toEqual({ ok: false, errors: { price: PRICE_MESSAGE } });
  });

  it("asks for a unit when none is chosen, or one that is not on offer", () => {
    for (const unitId of ["", "9", "abc"]) {
      expect(readProductForm(form({ name: "Pandesal", unitId, price: "5" }), units)).toEqual({ ok: false, errors: { unit: "Choose a unit" } });
    }
    expect(readProductForm(form({ name: "Pandesal", price: "5" }), units)).toEqual({ ok: false, errors: { unit: "Choose a unit" } });
  });

  it("does not judge a minimum before there is a unit to judge it by", () => {
    expect(readProductForm(form({ name: "Pandesal", unitId: "", price: "5", minOrderQuantity: "2.5" }), units)).toEqual({
      ok: false,
      errors: { unit: "Choose a unit" },
    });
  });
});

describe("productChange", () => {
  it("changes the name to the trimmed text", () => {
    expect(productChange("name", "  Pan de coco ", product())).toEqual({ name: "Pan de coco" });
  });

  it("changes the minimum to the number typed, an empty box being none", () => {
    expect(productChange("minimum", "2.5", product({ unit: "Gram", fractional: true }))).toEqual({ minOrderQuantity: 2.5 });
    expect(productChange("minimum", " 12 ", product())).toEqual({ minOrderQuantity: 12 });
    expect(productChange("minimum", "", product({ minOrderQuantity: 5 }))).toEqual({ minOrderQuantity: 0 });
    expect(productChange("minimum", "0", product({ minOrderQuantity: 5 }))).toEqual({ minOrderQuantity: 0 });
  });

  it("keeps the product's minimum when the text does not read for its unit", () => {
    expect(productChange("minimum", "abc", product({ minOrderQuantity: 5 }))).toEqual({ minOrderQuantity: 5 });
    expect(productChange("minimum", "2.5", product({ minOrderQuantity: 5 }))).toEqual({ minOrderQuantity: 5 });
  });

  it("reads a kg product's minimum with decimals when the API does not say what its unit takes", () => {
    expect(productChange("minimum", "2.5", product({ unit: "kg", fractional: undefined }))).toEqual({ minOrderQuantity: 2.5 });
  });
});

// Plan PI10, F2: a product's price is changed on its selling unit, never by saving the product.
describe("productBody", () => {
  it("sends the whole product without its price, with the change on top", () => {
    const body = productBody(product({ name: "Pandesal", unitId: GRAM, price: 120, active: true }), { name: "Ensaymada" });
    expect(body).toEqual({ name: "Ensaymada", unitId: GRAM, active: true, minOrderQuantity: 0 });
  });

  it("sends the product's own minimum, so a save of another field keeps it", () => {
    expect(productBody(product({ minOrderQuantity: 2.5 }), { name: "Ensaymada" })).toMatchObject({ minOrderQuantity: 2.5 });
    expect(productBody(product({ minOrderQuantity: 2.5 }), { minOrderQuantity: 0 })).toMatchObject({ minOrderQuantity: 0 });
  });

  it("does not send the product's id or price, and a change of unit or activity wins", () => {
    expect(productBody(product({ id: 9 }), { unitId: GRAM, active: false })).toEqual({ name: "Pandesal", unitId: GRAM, active: false, minOrderQuantity: 0 });
  });
});

describe("the price on a product's row", () => {
  const sold = (id: number, variantId: number, contains: number, price: number): SellingUnitView => ({
    id,
    variantId,
    unitId: contains,
    unit: contains === 1 ? "Pack" : "Case",
    fractional: false,
    contains,
    price,
    active: true,
  });
  const one = product({ id: 3, sellingUnits: [sold(21, 8, 1, 110), sold(22, 8, 24, 2400)] });
  const two = product({ id: 3, sellingUnits: [sold(21, 8, 1, 110), sold(22, 8, 24, 2400), sold(23, 9, 1, 215)] });

  it("is that of the base unit when the product has one variant", () => {
    expect(basePrice(one)).toEqual(sold(21, 8, 1, 110));
    expect(priceCell(one)).toBe("₱110.00");
  });

  it("is no price, only how many variants there are, when each has its own", () => {
    expect(basePrice(two)).toBeNull();
    expect(priceCell(two)).toBe("2 variants");
  });

  it("is saved on the base selling unit, whose state it leaves to what is stored", () => {
    expect(basePriceEdit(one, " ₱115.50 ")).toEqual({ path: "/products/3/selling-units/21", body: { price: 115.5 } });
  });

  it("is not saved when it does not read, or when there are several", () => {
    for (const text of ["", "abc", "0", "1.234"]) expect(basePriceEdit(one, text)).toBeNull();
    expect(basePriceEdit(two, "115")).toBeNull();
  });
});

describe("addProductFailure", () => {
  it("says the name is taken on a 409", () => {
    expect(addProductFailure(new ApiError({ status: 409 }))).toEqual({ name: "An active product already has this name." });
  });

  it("puts the API's messages under their fields, a body message in the form", () => {
    const error = new ApiError({ status: 422, errors: { name: "Too long", price: "Too high", body: "Malformed" } });
    expect(addProductFailure(error)).toEqual({ name: "Too long", price: "Too high", form: "Malformed" });
  });

  it("shows a refused minimum under its own field", () => {
    const error = new ApiError({ status: 422, errors: { minOrderQuantity: "Use up to 3 decimal places and no more than 9999" } });
    expect(addProductFailure(error)).toEqual({ minOrderQuantity: "Use up to 3 decimal places and no more than 9999" });
  });

  it("shows a refused unit under its own field, as this API release or the one before names it", () => {
    expect(addProductFailure(new ApiError({ status: 422, errors: { unitId: "This unit is retired" } }))).toEqual({ unit: "This unit is retired" });
    expect(addProductFailure(new ApiError({ status: 422, errors: { unit: "must not be null" } }))).toEqual({ unit: "must not be null" });
  });

  it("shows the unit's message and the name's together", () => {
    const error = new ApiError({ status: 422, errors: { name: "Too long", unitId: "This unit is retired" } });
    expect(addProductFailure(error)).toEqual({ name: "Too long", unit: "This unit is retired" });
  });

  it("reads a 409 before any field messages", () => {
    expect(addProductFailure(new ApiError({ status: 409, errors: { price: "Too high" } }))).toEqual({
      name: "An active product already has this name.",
    });
  });

  it("asks to try again for anything else", () => {
    expect(addProductFailure(new ApiError({ status: 500 }))).toEqual({ form: "Could not save, try again" });
    expect(addProductFailure(new ApiError({ status: 401 }))).toEqual({ form: "Could not save, try again" });
    expect(addProductFailure(new TypeError("fetch failed"))).toEqual({ form: "Could not save, try again" });
  });
});

describe("saveProductFailure", () => {
  it("says the unit is locked when a unit change meets a 409", () => {
    expect(saveProductFailure(new ApiError({ status: 409 }), { unitId: GRAM })).toBe("This product is in use; its unit cannot change.");
  });

  it("says the name is taken when any other change meets a 409", () => {
    expect(saveProductFailure(new ApiError({ status: 409 }), { name: "Pandesal" })).toBe("Another active product has that name.");
    expect(saveProductFailure(new ApiError({ status: 409 }), { active: true })).toBe("Another active product has that name.");
  });

  it("reads a 409 before any field messages", () => {
    expect(saveProductFailure(new ApiError({ status: 409, errors: { price: "Too high" } }), { name: "Pandesal" })).toBe(
      "Another active product has that name.",
    );
  });

  it("shows the first field message the API gave", () => {
    const error = new ApiError({ status: 422, errors: { price: "Too high", name: "Too long" } });
    expect(saveProductFailure(error, { name: "Pandesal" })).toBe("Too high");
  });

  // Passes when written: the first field message is already what is shown.
  it("shows the API's message about a refused minimum", () => {
    const error = new ApiError({ status: 422, errors: { minOrderQuantity: "Use a whole number: this product is sold by the pc" } });
    expect(saveProductFailure(error, { minOrderQuantity: 2.5 })).toBe("Use a whole number: this product is sold by the pc");
  });

  it("says nothing on a 401: the owner is already on the way to sign in", () => {
    expect(saveProductFailure(new ApiError({ status: 401 }), { active: false })).toBeNull();
  });

  it("asks to try again for anything else", () => {
    expect(saveProductFailure(new ApiError({ status: 500 }), { active: false })).toBe("Could not save, try again");
    expect(saveProductFailure(new ApiError({ status: 422 }), { active: false })).toBe("Could not save, try again");
    expect(saveProductFailure(new TypeError("fetch failed"), { active: false })).toBe("Could not save, try again");
  });
});

// Plan PI13, A33: a product the business uses and does not sell, such as flour.
describe("a product that is not for sale", () => {
  const KILO = 3;
  const kilo: UnitView = { id: KILO, name: "kg", fractional: true, active: true };
  const sold = (id: number, over: Partial<SellingUnitView> = {}): SellingUnitView => ({
    id,
    variantId: 8,
    variantLabel: "",
    unitId: KILO,
    unit: "kg",
    fractional: true,
    contains: 1,
    price: 0,
    active: false,
    ...over,
  });
  const sack = sold(12, { unitId: 9, unit: "Sack", contains: 25, price: 1200, active: true });
  const flour = (sellingUnits: SellingUnitView[], variants = [{ id: 8, productId: 1, label: "", active: true }]) =>
    product({ name: "Flour", unit: "kg", unitId: KILO, price: 0, variants, sellingUnits });

  it("is one that no active variant is sold by any unit of", () => {
    expect(notForSale(flour([sold(11)]))).toBe(true);
    expect(notForSale(flour([sold(11, { price: 50 })]))).toBe(true);
    expect(notForSale(flour([sold(11, { price: 50, active: true })]))).toBe(false);
  });

  it("is not flour with its sack on sale, whose kg has no price", () => {
    expect(notForSale(flour([sold(11), sack]))).toBe(false);
  });

  it("is one whose only active unit is of a retired variant", () => {
    const variants = [
      { id: 8, productId: 1, label: "White", active: true },
      { id: 9, productId: 1, label: "Brown", active: false },
    ];
    expect(notForSale(flour([sold(11), sold(13, { variantId: 9, price: 60, active: true })], variants))).toBe(true);
    expect(notForSale(flour([sold(11, { price: 50, active: true }), sold(13, { variantId: 9 })], variants))).toBe(false);
  });

  it("is not told of a product of an API release that names no units", () => {
    expect(notForSale(product())).toBe(false);
  });

  it("has no price to show until it gets one", () => {
    expect(priceCell(flour([sold(11), sack]))).toBe("No price");
    expect(priceCell(flour([sold(11, { price: 50 })]))).toBe("₱50.00");
  });

  it("starts an edit of that from nothing, and of a price from the price", () => {
    expect(priceInitial(sold(11))).toBe("");
    expect(priceInitial(sold(11, { price: 50 }))).toBe("50.00");
  });

  it("gets its first price on its base unit, which a later one does not ask about", () => {
    expect(firstPrice(flour([sold(11), sack]), " ₱50 ")).toEqual({ sold: sold(11), price: 50 });
    expect(firstPrice(flour([sold(11), sack]), "abc")).toBeNull();
    expect(firstPrice(flour([sold(11, { price: 50 })]), "60")).toBeNull();
    expect(firstPrice(flour([sold(11), sold(13, { variantId: 9 })]), "50")).toBeNull();
  });

  it("is added by its name and unit alone, whatever the hidden fields hold", () => {
    const typed = form({ name: "  Flour ", unitId: String(KILO), price: "abc", minOrderQuantity: "-1" });
    expect(readNotForSaleForm(typed, [...units, kilo])).toEqual({ ok: true, input: { name: "Flour", unitId: KILO } });
  });

  it("needs both", () => {
    expect(readNotForSaleForm(form({}), units)).toEqual({ ok: false, errors: { name: NAME_MESSAGE, unit: "Choose a unit" } });
    expect(readNotForSaleForm(form({ name: "Flour", unitId: "99" }), units)).toEqual({ ok: false, errors: { unit: "Choose a unit" } });
  });

  it("cannot be added to an API release before it, which knows no such path", () => {
    const missing = { form: "Products that are not for sale are not available yet." };
    expect(addNotForSaleFailure(new ApiError({ status: 404 }))).toEqual(missing);
    expect(addNotForSaleFailure(new ApiError({ status: 405 }))).toEqual(missing);
    expect(addNotForSaleFailure(new ApiError({ status: 409 }))).toEqual(addProductFailure(new ApiError({ status: 409 })));
    expect(addNotForSaleFailure(new ApiError({ status: 500 }))).toEqual({ form: "Could not save, try again" });
  });
});
