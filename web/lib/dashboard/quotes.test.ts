import { describe, expect, test } from "vitest";
import type { ProductView } from "../api-types";
import { apiErrors, defaultExpiry, productFractions, quoteChips, quoteHistory, quoteInput, quoteItems, quoteLink, quoteShareMessage } from "./quotes";

const draft = { resellerId: "7", quantities: { s11: "10", s13: "", s14: "0" }, expiresOn: "2026-12-05", note: "" };

describe("quoteInput", () => {
  test("keeps the products with a quantity", () => {
    expect(quoteInput(draft, "2026-11-28")).toEqual({
      ok: true,
      input: { resellerId: 7, lines: [{ sellingUnitId: 11, quantity: 10 }], expiresOn: "2026-12-05" },
    });
  });

  test("sends a trimmed note only when there is one", () => {
    const checked = quoteInput({ ...draft, note: "  promo price  " }, "2026-11-28");
    expect(checked.ok && checked.input.note).toBe("promo price");
  });

  test("names every field at fault", () => {
    expect(quoteInput({ resellerId: "", quantities: {}, expiresOn: "2026-11-27", note: "" }, "2026-11-28")).toEqual({
      ok: false,
      errors: { resellerId: "Choose a reseller", lines: "Add at least one product", expiresOn: "Choose today or a later day" },
    });
  });

  test("a quantity that is not a whole number is marked on its row", () => {
    const checked = quoteInput({ ...draft, quantities: { s11: "2.5", s13: "4" } }, "2026-11-28");
    expect(checked).toEqual({ ok: false, errors: { quantities: { s11: "Enter a whole number from 0 to 9999" } } });
  });

  test("a product whose unit takes fractions takes a decimal quantity", () => {
    const checked = quoteInput({ ...draft, quantities: { s11: "10", s13: "1.5" } }, "2026-11-28", { s11: false, s13: true });
    expect(checked).toEqual({
      ok: true,
      input: {
        resellerId: 7,
        lines: [
          { sellingUnitId: 11, quantity: 10 },
          { sellingUnitId: 13, quantity: 1.5 },
        ],
        expiresOn: "2026-12-05",
      },
    });
  });

  test("a fraction where the unit takes none, or four decimals where it does, is marked on its row", () => {
    const checked = quoteInput({ ...draft, quantities: { s11: "1.5", s13: "1.2345" } }, "2026-11-28", { s11: false, s13: true });
    expect(checked).toEqual({
      ok: false,
      errors: {
        quantities: {
          s11: "Enter a whole number from 0 to 9999",
          s13: "Enter a number from 0 to 9999, with up to 3 decimals",
        },
      },
    });
  });

  test("today is a valid last day", () => {
    expect(quoteInput({ ...draft, expiresOn: "2026-11-28" }, "2026-11-28").ok).toBe(true);
  });
});

// Plan PI9, W12: a line of a quote names a selling unit.
describe("a quote of a product sold by more than one unit", () => {
  const quantities = { s11: "2", s12: "1" };

  test("sends a line for each unit, by its own id", () => {
    const checked = quoteInput({ ...draft, quantities }, "2026-11-28");
    expect(checked.ok && checked.input.lines).toEqual([
      { sellingUnitId: 11, quantity: 2 },
      { sellingUnitId: 12, quantity: 1 },
    ]);
  });

  test("marks the row of the unit at fault, and no other row of the product", () => {
    expect(quoteInput({ ...draft, quantities: { ...quantities, s12: "1.5" } }, "2026-11-28", { s11: true, s12: false })).toEqual({
      ok: false,
      errors: { quantities: { s12: "Enter a whole number from 0 to 9999" } },
    });
  });

  test("puts the API's message on the unit that was sent", () => {
    const sent = [{ sellingUnitId: 11 }, { sellingUnitId: 12 }];
    expect(apiErrors({ "lines[1].sellingUnitId": "No longer available", "lines[0].quantity": "Too many" }, sent)).toEqual({
      quantities: { s12: "No longer available", s11: "Too many" },
    });
  });
});

test("apiErrors puts a line's message on its product", () => {
  const sent = [{ sellingUnitId: 11 }, { sellingUnitId: 13 }];
  expect(apiErrors({ "lines[1].quantity": "Too many", expiresOn: "Choose today or a later day", x: "?" }, sent)).toEqual({
    quantities: { s13: "Too many" },
    expiresOn: "Choose today or a later day",
    form: "?",
  });
});

test("the quote chips carry each status's count and All is their sum", () => {
  expect(quoteChips({ draft: 1, sent: 2, accepted: 3, declined: 4, expired: 5, cancelled: 6 })).toEqual([
    { filter: "all", count: 21 },
    { filter: "draft", count: 1 },
    { filter: "sent", count: 2 },
    { filter: "accepted", count: 3 },
    { filter: "declined", count: 4 },
    { filter: "expired", count: 5 },
    { filter: "cancelled", count: 6 },
  ]);
});

test("without counts the quote chips show no numbers, never zeros", () => {
  const chips = quoteChips(null);
  expect(chips.map((c) => c.filter)).toEqual(["all", "draft", "sent", "accepted", "declined", "expired", "cancelled"]);
  expect(chips.map((c) => c.count)).toEqual([null, null, null, null, null, null, null]);
});

test("defaultExpiry is seven days from today in Manila", () => {
  // 20:00 UTC on 27 Nov is 04:00 on 28 Nov in Manila.
  expect(defaultExpiry(new Date("2026-11-27T20:00:00Z"))).toBe("2026-12-05");
});

test("the quote link and message point at the reseller's order link", () => {
  const reseller = { name: "Aling Rosa", orderLink: "https://county.example/order/abc" };
  expect(quoteLink(reseller.orderLink, 12)).toBe("https://county.example/order/abc/quotes/12");
  expect(quoteShareMessage(reseller, "Nena's", { id: 12, number: 3 })).toBe(
    "Hi Aling Rosa, here is quote #Q3 from Nena's: https://county.example/order/abc/quotes/12",
  );
});

test("quoteHistory lists what happened, in order", () => {
  expect(
    quoteHistory({ createdAt: "a", sentAt: "b", acceptedAt: null, declinedAt: "c", cancelledAt: null }),
  ).toEqual([
    ["Created", "a"],
    ["Sent", "b"],
    ["Declined", "c"],
  ]);
});

// Plan PI10, W7: the new-quote form asks for each size of a product by its label.
describe("quoteItems", () => {
  const sold = (id: number, variantId: number, variantLabel: string | undefined, unit: string, contains: number, price: number, active = true) => ({
    id,
    variantId,
    variantLabel,
    unitId: 1,
    unit,
    fractional: false,
    contains,
    price,
    active,
  });
  const product = (change: Partial<ProductView>): ProductView => ({
    id: 1,
    name: "Longganisa",
    unit: "pack",
    unitId: 1,
    price: null,
    active: true,
    minOrderQuantity: 0,
    ...change,
  });
  const sizes = product({
    variants: [
      { id: 21, productId: 1, label: "250 g", active: true },
      { id: 22, productId: 1, label: "500 g", active: true },
      { id: 23, productId: 1, label: "1 kg", active: false },
    ],
    sellingUnits: [sold(11, 21, "250 g", "pack", 1, 110), sold(12, 22, "500 g", "pack", 1, 210), sold(13, 22, "500 g", "Case", 24, 4800), sold(14, 23, "1 kg", "pack", 1, 400)],
  });

  test("name the size in the title and in the quantity's label", () => {
    expect(quoteItems([sizes]).map(({ key, title, offer, name }) => [key, title, offer, name])).toEqual([
      ["s11", "Longganisa · 250 g", "pack · ₱110.00", "Longganisa · 250 g, pack"],
      ["s12", "Longganisa · 500 g", "pack · ₱210.00", "Longganisa · 500 g, pack"],
      ["s13", "Longganisa · 500 g", "Case of 24 pack · ₱4,800.00", "Longganisa · 500 g, Case"],
    ]);
  });

  test("leave out a retired size, though its units are still active", () => {
    expect(quoteItems([sizes]).map((item) => item.variantId)).not.toContain(23);
    expect(productFractions([sizes])).toEqual({ s11: false, s12: false, s13: false });
  });

  test("read as they did for a product without a label, and for an API release before variants", () => {
    const plain = [sold(11, 21, "", "pack", 1, 110), sold(12, 21, "", "Case", 24, 2400), sold(13, 21, "", "Box", 6, 650, false)];
    const read = [["Longganisa", "pack · ₱110.00", "Longganisa, pack"], ["Longganisa", "Case of 24 pack · ₱2,400.00", "Longganisa, Case"]];
    const shown = (p: ProductView) => quoteItems([p]).map(({ title, offer, name }) => [title, offer, name]);
    expect(shown(product({ variants: [{ id: 21, productId: 1, label: "", active: true }], sellingUnits: plain }))).toEqual(read);
    expect(shown(product({ sellingUnits: plain.map((s) => ({ ...s, variantId: undefined, variantLabel: undefined })) }))).toEqual(read);
  });
});
