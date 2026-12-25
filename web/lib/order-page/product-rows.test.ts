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

const labels = (markup: string) => [...markup.matchAll(/aria-label="([^"]*)"/g)].map(([, label]) => label);
const small = { ...pack, id: 18, variantId: 2, variantLabel: "500 g", price: 120 };
const smallCrate = { ...crate, id: 17, variantId: 2, variantLabel: "500 g", price: 2700 };
const large = { ...pack, id: 28, variantId: 4, variantLabel: "1 kg", price: 230 };

describe("a labelled variant", () => {
  test("is one row under the product's name and its label when it is all there is to order", () => {
    const markup = rows({ sellingUnits: [small] });

    expect(markup).toContain('<b>Longganisa · 500 g</b><span class="small num">pack · ₱120.00 · minimum 20 pack per delivery date</span>');
    expect(labels(markup)).toEqual(["Quantity of Longganisa · 500 g, pack"]);
    expect(markup).not.toContain("<fieldset");
  });

  test("leads each of its rows with its label when it is sold by more units", () => {
    const markup = rows({ sellingUnits: [small, smallCrate] });

    expect(markup).toContain('<span class="num">500 g · pack · ₱120.00</span>');
    expect(markup).toContain('<span class="num">500 g · Case of 24 pack · ₱2,700.00</span>');
    expect(labels(markup)).toEqual(["Quantity of Longganisa · 500 g, pack", "Quantity of Longganisa · 500 g, Case"]);
  });
});

describe("a product of several variants", () => {
  const several = { sellingUnits: [small, smallCrate, large] };

  test("is one group, with its name, minimum and what is ordered said once in its legend", () => {
    const markup = rows(several);

    expect(markup.match(/<fieldset/g)).toHaveLength(1);
    expect(markup).toContain(
      '<legend class="product"><b>Longganisa</b><span class="small num">Minimum 20 pack per delivery date</span><span class="small num">5 pack already ordered</span></legend>',
    );
    expect(markup.match(/Minimum|already ordered/g)).toHaveLength(2);
    expect(markup.endsWith("</label></fieldset>")).toBe(true);
  });

  test("has a row for each unit of each variant, with its label, unit and price", () => {
    const markup = rows(several, { quantities: { s28: "3" }, bad: ["s17"] });

    expect([...markup.matchAll(/<span class="num">([^<]*)</g)].map(([, text]) => text)).toEqual([
      "500 g · pack · ₱120.00",
      "500 g · Case of 24 pack · ₱2,700.00",
      "1 kg · pack · ₱230.00",
    ]);
    expect(markup).toContain('id="qs28" name="qs28" value="3" data-price="230"');
    expect(markup).toContain('<label class="row bad" for="qs17">');
    expect(markup.match(/row bad/g)).toHaveLength(1);
  });

  test("has no two inputs of one name", () => {
    expect(labels(rows(several))).toEqual([
      "Quantity of Longganisa · 500 g, pack",
      "Quantity of Longganisa · 500 g, Case",
      "Quantity of Longganisa · 1 kg, pack",
    ]);
  });

  test("shows markup in a label as text, in the row and in the input's name", () => {
    const markup = rows({ sellingUnits: [small, { ...large, variantLabel: '"><img src=x onerror=alert(1)>' }] });

    expect(markup).not.toContain("<img");
    expect(markup).toContain('<span class="num">&quot;&gt;&lt;img src=x onerror=alert(1)&gt; · pack');
    expect(markup).toContain('aria-label="Quantity of Longganisa · &quot;&gt;&lt;img src=x onerror=alert(1)&gt;, pack"');
  });

  test("takes no quantity while ordering is closed", () => {
    expect(rows(several, { closed: true }).match(/<input[^>]* disabled>/g)).toHaveLength(3);
  });
});
