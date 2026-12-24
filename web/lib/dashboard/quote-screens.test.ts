import { describe, expect, it } from "vitest";
import type { ProductView, ResellerView } from "../api-types";
import { ApiError } from "./api";
import { productFractions, quoteActionMessage, quoteChoices, quoteConflictMessage, quoteSaveFailure } from "./quotes";

// What the quote pages show: the words after a send or cancel, the choices on the new-quote form,
// and what a refused save says.

describe("quoteActionMessage", () => {
  it("says which quote was sent", () => {
    expect(quoteActionMessage("send", 12)).toBe("Quote #Q12 sent");
  });

  it("says which quote was cancelled", () => {
    expect(quoteActionMessage("cancel", 3)).toBe("Quote #Q3 cancelled");
  });
});

describe("quoteConflictMessage", () => {
  it("gives the API's own refusal when the quote is in the status the owner saw", () => {
    expect(quoteConflictMessage("Quote cannot be sent", "draft", "draft")).toBe("Quote cannot be sent");
  });

  it("says what the quote is now when it has moved on", () => {
    expect(quoteConflictMessage("Quote cannot be sent", "draft", "cancelled")).toBe("This quote is now cancelled");
    expect(quoteConflictMessage("Quote cannot be cancelled", "sent", "accepted")).toBe("This quote is now accepted");
  });
});

const reseller = (id: number, status: ResellerView["status"]): ResellerView => ({
  id,
  name: `Reseller ${id}`,
  mobile: "09171234567",
  status,
  token: "fake-token",
  orderLink: `https://orders.example.test/${id}`,
  linkExpiresAt: "2027-06-01T00:00:00Z",
  lastOrderAt: null,
  priceTierId: null,
});

const product = (id: number, active: boolean, unit: ProductView["unit"] = "pack"): ProductView => ({
  id,
  name: `Product ${id}`,
  unit,
  unitId: 1,
  price: 10,
  active,
  minOrderQuantity: 0,
});

describe("quoteChoices", () => {
  it("offers resellers that are invited or active, not blocked", () => {
    const { resellers } = quoteChoices([reseller(1, "invited"), reseller(2, "blocked"), reseller(3, "active")], []);
    expect(resellers.map((r) => r.id)).toEqual([1, 3]);
  });

  it("offers active products, not inactive ones, in the order given", () => {
    const { products } = quoteChoices([], [product(1, true), product(2, false), product(3, true)]);
    expect(products.map((p) => p.id)).toEqual([1, 3]);
  });

  it("offers nothing when nothing qualifies", () => {
    expect(quoteChoices([reseller(1, "blocked")], [product(1, false)])).toEqual({ resellers: [], products: [] });
  });
});

describe("productFractions", () => {
  it("maps each product's id, as text, to whether its unit takes fractions", () => {
    const products = [{ ...product(4, true), fractional: true }, { ...product(12, true), fractional: false }, product(13, true, "kg")];
    expect(productFractions(products)).toEqual({ "4": true, "12": false, "13": true });
  });

  it("maps each unit a product is sold by, under the unit's own key, without the retired ones", () => {
    const sold = (id: number, fractional: boolean, active = true) => ({ id, unitId: id, unit: `Unit ${id}`, fractional, contains: id, price: 1, active });
    expect(productFractions([{ ...product(4, true), sellingUnits: [sold(1, true), sold(2, false), sold(3, true, false)] }])).toEqual({ s1: true, s2: false });
  });

  it("is empty for no products", () => {
    expect(productFractions([])).toEqual({});
  });
});

describe("quoteSaveFailure", () => {
  const sent = [{ productId: 4 }, { productId: 9 }];

  it("puts the API's field messages where quoteInput's go, by the line that was sent", () => {
    const error = new ApiError({ status: 422, errors: { "lines[1].quantity": "Too many", resellerId: "Unknown reseller" } });
    expect(quoteSaveFailure(error, sent)).toEqual({ quantities: { "9": "Too many" }, resellerId: "Unknown reseller" });
  });

  it("reads field messages before a 404", () => {
    expect(quoteSaveFailure(new ApiError({ status: 404, errors: { note: "Too long" } }), sent)).toEqual({ note: "Too long" });
  });

  it("says the reseller or a product is gone on a 404", () => {
    expect(quoteSaveFailure(new ApiError({ status: 404 }), sent)).toEqual({
      form: "That reseller or a product is no longer available. Reload and try again.",
    });
  });

  it("changes nothing on a 401: the owner is already on the way to sign in", () => {
    expect(quoteSaveFailure(new ApiError({ status: 401 }), sent)).toBeNull();
  });

  it("asks to try again for anything else", () => {
    expect(quoteSaveFailure(new ApiError({ status: 500 }), sent)).toEqual({ form: "Could not save, try again" });
    expect(quoteSaveFailure(new TypeError("fetch failed"), sent)).toEqual({ form: "Could not save, try again" });
  });
});
