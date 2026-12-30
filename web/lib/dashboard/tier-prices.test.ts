import { describe, expect, it } from "vitest";
import type { TierPricesView } from "../api-types";
import { ApiError } from "./api";
import {
  tierGroups,
  tierIdFromParam,
  tierLoadFailure,
  tierPriceBody,
  tierPriceFailure,
  tierPricesPath,
  tierRows,
  validateTierPrice,
  withoutTierPrice,
} from "./tier-prices";

// The tier editor: the id in the URL, the paths built from it, the price rule, and what a
// refusal says. The id comes from the address bar, so it is treated as hostile text.

const PRICE_MESSAGE = "Enter a price above ₱0.00, or use Clear.";
const TRY_AGAIN = "Could not save, try again";

const refused = (status: number, errors?: Record<string, string>) => new ApiError({ status, errors });

describe("tierIdFromParam", () => {
  it("accepts positive whole numbers up to fifteen digits", () => {
    expect(tierIdFromParam("7")).toBe(7);
    expect(tierIdFromParam("123456789012345")).toBe(123456789012345);
  });

  it.each(["", "0", "-1", "07", "1.5", "1e3", "abc", "7/../../resellers", "7%2Fprices", " 7", "7 ", "1234567890123456"])(
    "refuses %j",
    (text) => {
      expect(tierIdFromParam(text)).toBeNull();
    },
  );
});

describe("tierPricesPath", () => {
  it("is built from a number", () => {
    expect(tierPricesPath(7)).toBe("/price-tiers/7/prices");
  });

  it.each([0, -1, 1.5, Number.NaN, Number.POSITIVE_INFINITY, 2 ** 53])("throws for %s", (bad) => {
    expect(() => tierPricesPath(bad)).toThrow(RangeError);
  });
});

describe("tierPriceBody", () => {
  it.each([
    ["300", 300],
    ["300.5", 300.5],
    ["₱1,200.50", 1200.5],
    ["9999999999.99", 9999999999.99],
  ])("reads %j", (text, price) => {
    expect(tierPriceBody(text)).toEqual({ price });
  });

  it.each(["", "0", "-1", "0.001", "1e5", "120,5", "abc", "10000000000"])("is null for %j", (text) => {
    expect(tierPriceBody(text)).toBeNull();
  });
});

describe("validateTierPrice", () => {
  it("gives its message exactly when the body is null", () => {
    for (const text of ["", "0", "-1", "0.001", "1e5", "120,5", "abc", "10000000000", "300", "300.5", "₱1,200.50", "9999999999.99"]) {
      expect(validateTierPrice(text), text).toBe(tierPriceBody(text) === null ? PRICE_MESSAGE : null);
    }
  });
});

describe("tierLoadFailure", () => {
  it("is missing for a 404 and retry for anything else", () => {
    expect(tierLoadFailure(refused(404))).toBe("missing");
    expect(tierLoadFailure(refused(500))).toBe("retry");
    expect(tierLoadFailure(new TypeError("fetch failed"))).toBe("retry");
  });
});

describe("tierPriceFailure", () => {
  it("puts the API's price message on the field for a 422", () => {
    expect(tierPriceFailure(refused(422, { price: "must be greater than 0" }))).toEqual({ field: "must be greater than 0" });
  });

  it("toasts that the product or tier is gone for a 404", () => {
    expect(tierPriceFailure(refused(404))).toEqual({ toast: "This product or price tier no longer exists." });
  });

  it("gives nothing for a 401", () => {
    expect(tierPriceFailure(refused(401))).toEqual({});
  });

  it("toasts to try again otherwise, a 422 that names no price included", () => {
    expect(tierPriceFailure(refused(422, { body: "Send a price" }))).toEqual({ toast: TRY_AGAIN });
    expect(tierPriceFailure(refused(500))).toEqual({ toast: TRY_AGAIN });
    expect(tierPriceFailure(new TypeError("fetch failed"))).toEqual({ toast: TRY_AGAIN });
  });
});

describe("withoutTierPrice", () => {
  const view: TierPricesView = {
    id: 7,
    name: "Suki",
    active: true,
    products: [
      { productId: 1, productName: "Hamonado", sellingUnitId: 11, unit: "pack", basePrice: 120, tierPrice: 100 },
      { productId: 2, productName: "Tocino", sellingUnitId: 12, unit: "kg", basePrice: 320, tierPrice: 300 },
      { productId: 3, productName: "Recado", sellingUnitId: 13, unit: "pack", basePrice: 110, tierPrice: null },
    ],
  };

  it("nulls only that selling unit's tier price and returns a new view", () => {
    const cleared = withoutTierPrice(view, 12);
    expect(cleared).not.toBe(view);
    expect(cleared.products.map((p) => p.tierPrice)).toEqual([100, null, null]);
    expect(cleared.products.map((p) => p.basePrice)).toEqual([120, 320, 110]);
    expect(cleared).toMatchObject({ id: 7, name: "Suki", active: true });
  });

  it("leaves the view it was given as it was", () => {
    withoutTierPrice(view, 12);
    expect(view.products[1].tierPrice).toBe(300);
  });
});

// Plan PI9, W13: a product has a price on the tier for each unit it is sold by.
describe("a tier's products sold by more than one unit", () => {
  const view: TierPricesView = {
    id: 7,
    name: "Gold",
    active: true,
    products: [
      {
        productId: 1,
        productName: "Longganisa",
        sellingUnitId: 11,
        unit: "Pack",
        basePrice: 110,
        tierPrice: 100,
        sellingUnits: [
          { sellingUnitId: 12, unit: "Case", contains: 24, basePrice: 2400, tierPrice: 2200 },
          { sellingUnitId: 15, unit: "Box", contains: 6, basePrice: 640, tierPrice: null },
        ],
      },
      { productId: 2, productName: "Tocino", sellingUnitId: 13, unit: "kg", basePrice: 320, tierPrice: null, sellingUnits: [] },
    ],
  };

  it("have a row for each unit, under one product name, with a path of its own", () => {
    expect(tierRows(view)).toEqual([
      { key: "s11", productName: "Longganisa", unit: "Pack", name: "Longganisa, Pack", productId: 1, sellingUnitId: 11, basePrice: 110, tierPrice: 100, path: "/products/1/selling-units/11/tier-prices/7" },
      { key: "s12", productName: "Longganisa", unit: "Case of 24 Pack", name: "Longganisa, Case", productId: 1, sellingUnitId: 12, basePrice: 2400, tierPrice: 2200, path: "/products/1/selling-units/12/tier-prices/7" },
      { key: "s15", productName: "Longganisa", unit: "Box of 6 Pack", name: "Longganisa, Box", productId: 1, sellingUnitId: 15, basePrice: 640, tierPrice: null, path: "/products/1/selling-units/15/tier-prices/7" },
      { key: "s13", productName: "Tocino", unit: "kg", name: "Tocino, kg", productId: 2, sellingUnitId: 13, basePrice: 320, tierPrice: null, path: "/products/2/selling-units/13/tier-prices/7" },
    ]);
  });

  // Plan PI10, T1: a tier price is of a unit a product is sold by, never of the product as a whole.
  it("have no row without the unit whose price it is", () => {
    const old: TierPricesView = { ...view, products: [{ productId: 2, productName: "Tocino", unit: "kg", basePrice: 320, tierPrice: 300 }] };
    expect(tierRows(old)).toEqual([]);
  });

  it.each([0, -1, 1.5, Number.NaN])("have no path from the number %s", (bad) => {
    expect(() => tierRows({ ...view, id: bad })).toThrow(RangeError);
    expect(() => tierRows({ ...view, products: [{ ...view.products[1], productId: bad }] })).toThrow(RangeError);
    expect(() => tierRows({ ...view, products: [{ ...view.products[1], sellingUnitId: bad }] })).toThrow(RangeError);
  });

  it("lose only the price of the unit that was cleared", () => {
    const prices = (cleared: TierPricesView) => tierRows(cleared).map((row) => row.tierPrice);
    expect(prices(withoutTierPrice(view, 12))).toEqual([100, null, null, null]);
    expect(prices(withoutTierPrice(view, 11))).toEqual([null, 2200, null, null]);
    expect(prices(view)).toEqual([100, 2200, null, null]);
  });
});

// Plan PI10, F4: a tier has a row for each variant of a product, so two rows may carry one product id.
describe("a tier's product with two variants", () => {
  const view: TierPricesView = {
    id: 7,
    name: "Gold",
    active: true,
    products: [
      {
        productId: 1,
        productName: "Hamonado",
        sellingUnitId: 11,
        unit: "pack",
        basePrice: 120,
        tierPrice: 100,
        sellingUnits: [{ sellingUnitId: 12, unit: "Case", contains: 24, basePrice: 2700, tierPrice: 2600 }],
      },
      {
        productId: 1,
        productName: "Hamonado",
        sellingUnitId: 13,
        unit: "pack",
        basePrice: 220,
        tierPrice: 200,
        sellingUnits: [{ sellingUnitId: 14, unit: "Case", contains: 12, basePrice: 2500, tierPrice: 2400 }],
      },
    ],
  };

  it("has rows with keys and paths of their own", () => {
    expect(tierRows(view).map(({ key, path }) => [key, path])).toEqual(
      [11, 12, 13, 14].map((id) => [`s${id}`, `/products/1/selling-units/${id}/tier-prices/7`]),
    );
  });

  it.each([
    [11, [null, 2600, 200, 2400]],
    [12, [100, null, 200, 2400]],
    [13, [100, 2600, null, 2400]],
    [14, [100, 2600, 200, null]],
  ])("loses only the price of the unit %d when that is cleared", (id, left) => {
    expect(tierRows(withoutTierPrice(view, id)).map((row) => row.tierPrice)).toEqual(left);
  });
});

// Plan PI10, W6: the variants of a product sit under its name.
describe("a tier's rows by product", () => {
  const tier = (products: TierPricesView["products"]): TierPricesView => ({ id: 7, name: "Gold", active: true, products });
  const row = (productId: number, productName: string, sellingUnitId: number, variantLabel?: string) => ({
    productId,
    productName,
    variantLabel,
    sellingUnitId,
    unit: "pack",
    basePrice: 110,
    tierPrice: null,
  });
  const half = { ...row(1, "Longganisa", 12, "500 g"), sellingUnits: [{ sellingUnitId: 13, unit: "Case", contains: 24, basePrice: 4800, tierPrice: null }] };
  const shown = (view: TierPricesView) => tierGroups(view).map(({ heading, rows }) => [heading, rows.map((r) => [r.title, r.unit])]);

  it("name a product of several variants once, and each row by its label", () => {
    expect(shown(tier([row(1, "Longganisa", 11, "250 g"), half, row(2, "Tocino", 14, "")]))).toEqual([
      ["Longganisa", [["250 g", "pack"], ["500 g", "pack"], ["500 g", "Case of 24 pack"]]],
      [null, [["Tocino", "pack"]]],
    ]);
  });

  it("name the label of a product's one variant too", () => {
    expect(shown(tier([row(1, "Longganisa", 11, "250 g")]))).toEqual([["Longganisa", [["250 g", "pack"]]]]);
  });

  it.each(["", undefined])("read as they did for a product whose one variant has the label %j", (label) => {
    expect(shown(tier([{ ...half, variantLabel: label }]))).toEqual([[null, [["Longganisa", "pack"], ["Longganisa", "Case of 24 pack"]]]]);
  });

  it("call the price of one by the product, the label and the unit", () => {
    expect(tierRows(tier([half])).map((r) => r.name)).toEqual(["Longganisa · 500 g, pack", "Longganisa · 500 g, Case"]);
  });

  it("keep two products of one name apart", () => {
    const groups = tierGroups(tier([row(1, "Longganisa", 11, "250 g"), row(3, "Longganisa", 15, "250 g")]));
    expect(new Set(groups.map((g) => g.key)).size).toBe(2);
    expect(groups.map((g) => g.rows.map((r) => r.sellingUnitId))).toEqual([[11], [15]]);
  });
});

// Plan PI13, A44: a base unit that never had a price takes no tier price, so it has no row to type
// one in, while a bigger unit of it keeps its own.
describe("a tier's product whose base unit has no price", () => {
  const flour = (basePrice: number): TierPricesView => ({
    id: 7,
    name: "Gold",
    active: true,
    products: [
      {
        productId: 1,
        productName: "Flour",
        sellingUnitId: 11,
        unit: "kg",
        basePrice,
        tierPrice: null,
        sellingUnits: [{ sellingUnitId: 12, unit: "Sack", contains: 25, basePrice: 1200, tierPrice: 1100 }],
      },
    ],
  });
  const shown = (view: TierPricesView) => tierRows(view).map(({ unit, tierPrice, path }) => [unit, tierPrice, path]);
  const sack = ["Sack of 25 kg", 1100, "/products/1/selling-units/12/tier-prices/7"];

  it("has the row of its bigger unit alone", () => {
    expect(shown(flour(0))).toEqual([sack]);
  });

  it("has both once the base unit has a price", () => {
    expect(shown(flour(50))).toEqual([["kg", null, "/products/1/selling-units/11/tier-prices/7"], sack]);
  });
});
