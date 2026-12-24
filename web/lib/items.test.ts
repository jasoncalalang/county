import { describe, expect, it } from "vitest";
import { itemKey, lineItem, sellingUnitsOf } from "./items";

// Plan PI9, W10 and plan PI10, WS1: what a product can be ordered by.

const longganisa = { id: 3, name: "Longganisa", unit: "Pack", fractional: false, price: 110 };
const pack = { id: 8, unit: "Pack", fractional: false, contains: 1, price: 110 };
const crate = { id: 7, unit: "Case", fractional: false, contains: 24, price: 2400 };

describe("sellingUnitsOf", () => {
  it("is the units the product is sold by, in the order given", () => {
    expect(sellingUnitsOf({ ...longganisa, sellingUnits: [pack, crate] })).toEqual([
      { key: "s8", productId: 3, sellingUnitId: 8, name: "Longganisa, Pack", unit: "Pack", fractional: false, contains: 1, price: 110 },
      { key: "s7", productId: 3, sellingUnitId: 7, name: "Longganisa, Case", unit: "Case", fractional: false, contains: 24, price: 2400 },
    ]);
  });

  it("leaves out the retired ones the owner's list carries", () => {
    const sellingUnits = [{ ...pack, active: false }, { ...crate, active: true }];
    expect(sellingUnitsOf({ ...longganisa, sellingUnits }).map((s) => s.unit)).toEqual(["Case"]);
  });

  it("is nothing for a product that comes without them", () => {
    expect(sellingUnitsOf(longganisa)).toEqual([]);
  });
});

describe("lineItem", () => {
  it("names a selling unit, and nothing else", () => {
    expect(lineItem("s7")).toEqual({ sellingUnitId: 7 });
  });

  it("reads back what itemKey wrote", () => {
    expect(lineItem(itemKey({ sellingUnitId: 7 }))).toEqual({ sellingUnitId: 7 });
  });
});
