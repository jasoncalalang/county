import { describe, expect, test } from "vitest";
import type { CatalogProductView } from "../api-types";
import { productRows } from "./product-rows";

// Plan PI10, W2: what the price list shows of a product and its variants.

const pack = { id: 8, variantId: 1, variantLabel: "", unit: "pack", fractional: false, contains: 1, price: 110 };
const crate = { id: 7, variantId: 1, variantLabel: "", unit: "Case", fractional: false, contains: 24, price: 2400 };
const longganisa: CatalogProductView = { id: 3, name: "Longganisa", unit: "pack", fractional: false, minOrderQuantity: 20, orderedQuantity: 5, sellingUnits: [pack] };

const rows = (product: Partial<CatalogProductView>, state: { quantities?: Record<string, string>; bad?: string[]; closed?: boolean } = {}) =>
  productRows({ ...longganisa, ...product }, { quantities: state.quantities ?? {}, bad: new Set(state.bad), closed: state.closed ?? false }).value;

// Copied from what the page sent before variants, so that a product without them reads as it did.
describe("a product whose one variant has no label", () => {
  test("is one row under its name when it is sold by its base unit only", () => {
    expect(rows({}, { quantities: { s8: "2" } })).toBe(
      '<label class="row" for="qs8"><span><b>Longganisa</b><span class="small num">pack · ₱110.00 · minimum 20 pack per delivery date</span><span class="small num">5 pack already ordered</span></span><input type="number" inputmode="numeric" min="0" max="9999" step="1" id="qs8" name="qs8" value="2" data-price="110" aria-label="Quantity of Longganisa, pack"></label>',
    );
  });

  test("is its name over a row for each unit when it is sold by more", () => {
    expect(rows({ sellingUnits: [pack, crate] }, { bad: ["s7"] })).toBe(
      '<div class="product"><b>Longganisa</b><span class="small num">Minimum 20 pack per delivery date</span><span class="small num">5 pack already ordered</span></div>' +
        '<label class="row" for="qs8"><span><span class="num">pack · ₱110.00</span></span><input type="number" inputmode="numeric" min="0" max="9999" step="1" id="qs8" name="qs8" value="0" data-price="110" aria-label="Quantity of Longganisa, pack"></label>' +
        '<label class="row bad" for="qs7"><span><span class="num">Case of 24 pack · ₱2,400.00</span></span><input type="number" inputmode="numeric" min="0" max="9999" step="1" id="qs7" name="qs7" value="0" data-price="2400" aria-label="Quantity of Longganisa, Case"></label>',
    );
  });

  test("is its name over one row when it is sold by a bigger unit only", () => {
    expect(rows({ minOrderQuantity: 0, orderedQuantity: 0, sellingUnits: [crate] }, { closed: true })).toBe(
      '<div class="product"><b>Longganisa</b></div>' +
        '<label class="row" for="qs7"><span><span class="num">Case of 24 pack · ₱2,400.00</span></span><input type="number" inputmode="numeric" min="0" max="9999" step="1" id="qs7" name="qs7" value="0" data-price="2400" aria-label="Quantity of Longganisa, Case" disabled></label>',
    );
  });
});
