import { describe, expect, it } from "vitest";
import type { TierPricesView } from "../api-types";
import { ApiError } from "./api";
import {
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
      { productId: 1, productName: "Hamonado", unit: "pack", basePrice: 120, tierPrice: 100 },
      { productId: 2, productName: "Tocino", unit: "kg", basePrice: 320, tierPrice: 300 },
      { productId: 3, productName: "Recado", unit: "pack", basePrice: 110, tierPrice: null },
    ],
  };

  it("nulls only that product's tier price and returns a new view", () => {
    const cleared = withoutTierPrice(view, 2);
    expect(cleared).not.toBe(view);
    expect(cleared.products.map((p) => p.tierPrice)).toEqual([100, null, null]);
    expect(cleared.products.map((p) => p.basePrice)).toEqual([120, 320, 110]);
    expect(cleared).toMatchObject({ id: 7, name: "Suki", active: true });
  });

  it("leaves the view it was given as it was", () => {
    withoutTierPrice(view, 2);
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
    expect(prices(withoutTierPrice(view, 1, 12))).toEqual([100, null, null, null]);
    expect(prices(withoutTierPrice(view, 1, 11))).toEqual([null, 2200, null, null]);
    expect(prices(view)).toEqual([100, 2200, null, null]);
  });
});
