import { describe, expect, it } from "vitest";
import type { ProductView } from "../api-types";
import { ApiError } from "./api";
import {
  addProductFailure,
  minimumInitial,
  minimumLabel,
  productBody,
  productChange,
  readProductForm,
  saveProductFailure,
  sortProducts,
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
  unit: "pack",
  price: 120,
  active: true,
  minOrderQuantity: 0,
  ...over,
});

function form(fields: Record<string, string>): FormData {
  const data = new FormData();
  for (const [key, value] of Object.entries(fields)) data.set(key, value);
  return data;
}

describe("sortProducts", () => {
  it("lists active products first and keeps the order within each group", () => {
    const sorted = sortProducts([
      product({ id: 1, active: false }),
      product({ id: 2, active: true }),
      product({ id: 3, active: false }),
      product({ id: 4, active: true }),
    ]);
    expect(sorted.map((p) => p.id)).toEqual([2, 4, 1, 3]);
  });

  it("does not change the list it was given", () => {
    const list = [product({ id: 1, active: false }), product({ id: 2 })];
    sortProducts(list);
    expect(list.map((p) => p.id)).toEqual([1, 2]);
  });
});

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
    for (const unit of ["pack", "kg", "pc"] as const) {
      for (const none of ["", "   ", "0", "0.000"]) expect(validateProductMinimum(none, unit)).toBeNull();
    }
  });

  it("accepts a whole number for every unit and a fraction of a kg", () => {
    expect(validateProductMinimum("5", "pack")).toBeNull();
    expect(validateProductMinimum("9999", "pc")).toBeNull();
    expect(validateProductMinimum("5.0", "kg")).toBeNull();
    expect(validateProductMinimum("2.5", "kg")).toBeNull();
    expect(validateProductMinimum("0.001", "kg")).toBeNull();
    expect(validateProductMinimum("9999", "kg")).toBeNull();
  });

  it("asks for a whole number when a pack or a piece gets a fraction", () => {
    expect(validateProductMinimum("2.5", "pack")).toBe(WHOLE_MESSAGE);
    expect(validateProductMinimum("0.5", "pc")).toBe(WHOLE_MESSAGE);
  });

  it("refuses a negative, one above 9999, a fourth decimal and text", () => {
    for (const bad of ["-1", "10000", "1.2345", "abc", "1e3", "2,5"]) {
      expect(validateProductMinimum(bad, "kg")).toBe(DECIMAL_MESSAGE);
      expect(validateProductMinimum(bad, "pack")).toBe(WHOLE_MESSAGE);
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
      expect(productChange("minimum", minimumInitial({ minOrderQuantity }), { price: 1, unit: "kg", minOrderQuantity: 1 })).toEqual({ minOrderQuantity });
    }
  });
});

describe("readProductForm", () => {
  it("builds an active product from the name, unit and price", () => {
    const read = readProductForm(form({ name: "  Pandesal  ", unit: "kg", price: "₱ 1,200.50" }));
    expect(read).toEqual({ ok: true, input: { name: "Pandesal", unit: "kg", price: 1200.5, active: true, minOrderQuantity: 0 } });
  });

  it("accepts a name of exactly 80 characters", () => {
    const name = "a".repeat(80);
    expect(readProductForm(form({ name, unit: "pc", price: "5" }))).toMatchObject({ ok: true, input: { name } });
  });

  it("names the field when the name is missing, blank or too long", () => {
    for (const name of ["", "   ", "a".repeat(81)]) {
      expect(readProductForm(form({ name, unit: "pack", price: "5" }))).toEqual({ ok: false, errors: { name: NAME_MESSAGE } });
    }
  });

  it("names the field when the price does not read", () => {
    for (const price of ["", "abc", "0", "1e5", "1.234", "10000000000"]) {
      expect(readProductForm(form({ name: "Pandesal", unit: "pack", price }))).toEqual({ ok: false, errors: { price: PRICE_MESSAGE } });
    }
  });

  it("reports the name and the price together", () => {
    expect(readProductForm(form({ name: "", unit: "pack", price: "" }))).toEqual({
      ok: false,
      errors: { name: NAME_MESSAGE, price: PRICE_MESSAGE },
    });
  });

  it("carries the minimum, an empty box being none", () => {
    const read = readProductForm(form({ name: "Tocino", unit: "kg", price: "320", minOrderQuantity: " 2.5 " }));
    expect(read).toEqual({ ok: true, input: { name: "Tocino", unit: "kg", price: 320, active: true, minOrderQuantity: 2.5 } });
    expect(readProductForm(form({ name: "Tocino", unit: "kg", price: "320", minOrderQuantity: "" }))).toMatchObject({
      input: { minOrderQuantity: 0 },
    });
    expect(readProductForm(form({ name: "Tocino", unit: "kg", price: "320" }))).toMatchObject({ input: { minOrderQuantity: 0 } });
  });

  it("names the minimum when it does not read for the unit, with the other fields", () => {
    expect(readProductForm(form({ name: "Pandesal", unit: "pack", price: "5", minOrderQuantity: "2.5" }))).toEqual({
      ok: false,
      errors: { minOrderQuantity: WHOLE_MESSAGE },
    });
    expect(readProductForm(form({ name: "", unit: "kg", price: "", minOrderQuantity: "10000" }))).toEqual({
      ok: false,
      errors: { name: NAME_MESSAGE, price: PRICE_MESSAGE, minOrderQuantity: DECIMAL_MESSAGE },
    });
  });

  it("treats a missing price field like an empty one", () => {
    expect(readProductForm(form({ name: "Pandesal", unit: "pack" }))).toEqual({ ok: false, errors: { price: PRICE_MESSAGE } });
  });

  // Today's behaviour, pinned and reported: the unit is passed on as the form sends it.
  it("passes the unit on without checking it", () => {
    expect(readProductForm(form({ name: "Pandesal", unit: "crate", price: "5" }))).toMatchObject({ input: { unit: "crate" } });
    expect(readProductForm(form({ name: "Pandesal", price: "5" }))).toMatchObject({ input: { unit: "null" } });
  });
});

describe("productChange", () => {
  it("changes the name to the trimmed text", () => {
    expect(productChange("name", "  Pan de coco ", product())).toEqual({ name: "Pan de coco" });
  });

  it("changes the price to what readPrice reads", () => {
    expect(productChange("price", "₱130.50", product())).toEqual({ price: 130.5 });
  });

  it("keeps the product's price when the text does not read", () => {
    expect(productChange("price", "abc", product({ price: 120 }))).toEqual({ price: 120 });
  });

  it("changes the minimum to the number typed, an empty box being none", () => {
    expect(productChange("minimum", "2.5", product({ unit: "kg" }))).toEqual({ minOrderQuantity: 2.5 });
    expect(productChange("minimum", " 12 ", product())).toEqual({ minOrderQuantity: 12 });
    expect(productChange("minimum", "", product({ minOrderQuantity: 5 }))).toEqual({ minOrderQuantity: 0 });
    expect(productChange("minimum", "0", product({ minOrderQuantity: 5 }))).toEqual({ minOrderQuantity: 0 });
  });

  it("keeps the product's minimum when the text does not read for its unit", () => {
    expect(productChange("minimum", "abc", product({ minOrderQuantity: 5 }))).toEqual({ minOrderQuantity: 5 });
    expect(productChange("minimum", "2.5", product({ unit: "pack", minOrderQuantity: 5 }))).toEqual({ minOrderQuantity: 5 });
  });
});

describe("productBody", () => {
  it("sends the whole product, with the change on top", () => {
    const body = productBody(product({ name: "Pandesal", unit: "pack", price: 120, active: true }), { price: 130 });
    expect(body).toEqual({ name: "Pandesal", unit: "pack", price: 130, active: true, minOrderQuantity: 0 });
  });

  it("sends the product's own minimum, so a save of another field keeps it", () => {
    expect(productBody(product({ unit: "kg", minOrderQuantity: 2.5 }), { price: 130 })).toMatchObject({ minOrderQuantity: 2.5 });
    expect(productBody(product({ unit: "kg", minOrderQuantity: 2.5 }), { minOrderQuantity: 0 })).toMatchObject({ minOrderQuantity: 0 });
  });

  it("does not send the product's id, and a change of unit or activity wins", () => {
    const body = productBody(product({ id: 9 }), { unit: "kg", active: false });
    expect(body).toEqual({ name: "Pandesal", unit: "kg", price: 120, active: false, minOrderQuantity: 0 });
    expect(body).not.toHaveProperty("id");
  });
});

describe("addProductFailure", () => {
  it("says the name is taken on a 409", () => {
    expect(addProductFailure(new ApiError({ status: 409 }))).toEqual({ name: "An active product already has this name." });
  });

  it("puts the API's messages under their fields, the unit's under the name, a body message in the form", () => {
    const error = new ApiError({ status: 422, errors: { name: "Too long", price: "Too high", body: "Malformed" } });
    expect(addProductFailure(error)).toEqual({ name: "Too long", price: "Too high", form: "Malformed" });
    expect(addProductFailure(new ApiError({ status: 422, errors: { unit: "Unknown unit" } }))).toEqual({
      name: "Unknown unit",
      price: undefined,
      form: undefined,
    });
  });

  it("shows a refused minimum under its own field", () => {
    const error = new ApiError({ status: 422, errors: { minOrderQuantity: "Use up to 3 decimal places and no more than 9999" } });
    expect(addProductFailure(error)).toEqual({ minOrderQuantity: "Use up to 3 decimal places and no more than 9999" });
  });

  it("prefers the name's message to the unit's when the API sends both", () => {
    const error = new ApiError({ status: 422, errors: { name: "Too long", unit: "Unknown unit" } });
    expect(addProductFailure(error).name).toBe("Too long");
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
    expect(saveProductFailure(new ApiError({ status: 409 }), { unit: "kg" })).toBe("This product is in use; its unit cannot change.");
  });

  it("says the name is taken when any other change meets a 409", () => {
    expect(saveProductFailure(new ApiError({ status: 409 }), { name: "Pandesal" })).toBe("Another active product has that name.");
    expect(saveProductFailure(new ApiError({ status: 409 }), { active: true })).toBe("Another active product has that name.");
  });

  it("reads a 409 before any field messages", () => {
    expect(saveProductFailure(new ApiError({ status: 409, errors: { price: "Too high" } }), { price: 5 })).toBe(
      "Another active product has that name.",
    );
  });

  it("shows the first field message the API gave", () => {
    const error = new ApiError({ status: 422, errors: { price: "Too high", name: "Too long" } });
    expect(saveProductFailure(error, { price: 5 })).toBe("Too high");
  });

  // Passes when written: the first field message is already what is shown.
  it("shows the API's message about a refused minimum", () => {
    const error = new ApiError({ status: 422, errors: { minOrderQuantity: "Use a whole number: this product is sold by the pc" } });
    expect(saveProductFailure(error, { minOrderQuantity: 2.5 })).toBe("Use a whole number: this product is sold by the pc");
  });

  it("says nothing on a 401: the owner is already on the way to sign in", () => {
    expect(saveProductFailure(new ApiError({ status: 401 }), { price: 5 })).toBeNull();
  });

  it("asks to try again for anything else", () => {
    expect(saveProductFailure(new ApiError({ status: 500 }), { price: 5 })).toBe("Could not save, try again");
    expect(saveProductFailure(new ApiError({ status: 422 }), { price: 5 })).toBe("Could not save, try again");
    expect(saveProductFailure(new TypeError("fetch failed"), { price: 5 })).toBe("Could not save, try again");
  });
});
