import { describe, expect, it } from "vitest";
import type { PurchaseOrderLineView, PurchaseOrderView } from "../api-types";
import { purchaseText } from "./purchase-text";

// Plan PI14, W5: what is copied for the supplier.

const flour: PurchaseOrderLineView = {
  id: 9,
  variantId: 10,
  productName: "Flour",
  variantLabel: "",
  unitId: 3,
  unitName: "Sack",
  fractional: false,
  contains: 25,
  baseUnitName: "kg",
  quantity: 10,
  cost: 1250,
  total: 12500,
  baseQuantity: 250,
};
const salt: PurchaseOrderLineView = { ...flour, id: 10, variantId: 11, productName: "Salt", variantLabel: "Iodized", unitId: 1, unitName: "kg", fractional: true, contains: 1, quantity: 2.5, cost: 18.5, total: 46.25, baseQuantity: 2.5 };
const order = (more: Partial<PurchaseOrderView> = {}): PurchaseOrderView => ({
  id: 7,
  number: 12,
  status: "ordered",
  revision: 4,
  supplierId: 3,
  supplierName: "Acme",
  expectedOn: "2026-11-12",
  note: "Before noon",
  total: 12546.25,
  createdAt: "2026-11-03T00:00:00Z",
  // 01:30 on 5 November in Manila.
  orderedAt: "2026-11-04T17:30:00Z",
  closedAt: null,
  lines: [flour, salt],
  ...more,
});

const TEXT = `Purchase order 12
Date: Thu, 5 Nov 2026
From: Nena's Longganisa
To: Acme
Expected: Thu, 12 Nov 2026

1. Flour: 10 Sack of 25 kg = 250 kg, at ₱1,250.00: ₱12,500.00
2. Salt · Iodized: 2.5 kg, at ₱18.50: ₱46.25

Total: ₱12,546.25
Note: Before noon`;

describe("the text of a purchase order", () => {
  it("says what is ordered, of whom, when, and what it comes to", () => {
    expect(purchaseText(order(), "Nena's Longganisa")).toBe(TEXT);
  });

  it("is the same once it is closed", () => {
    expect(purchaseText(order({ status: "closed", closedAt: "2026-11-20T00:00:00Z" }), "Nena's Longganisa")).toBe(TEXT);
  });

  it("leaves out a date and a note there are none of", () => {
    const text = purchaseText(order({ expectedOn: null, note: "" }), "Nena's Longganisa");
    expect(text).not.toContain("Expected");
    expect(text).not.toContain("Note");
    expect(text?.endsWith("Total: ₱12,546.25")).toBe(true);
  });

  it("is of no draft and of nothing cancelled", () => {
    expect(purchaseText(order({ status: "draft", orderedAt: null }), "Nena's")).toBeNull();
    expect(purchaseText(order({ status: "cancelled" }), "Nena's")).toBeNull();
  });

  it("keeps markup as the characters typed", () => {
    const text = purchaseText(order({ supplierName: "<b>Acme</b>", note: "a & b", lines: [{ ...flour, productName: "<img src=x>" }] }), "Nena's");
    expect(text).toContain("To: <b>Acme</b>");
    expect(text).toContain("1. <img src=x>: 10 Sack");
    expect(text).toContain("Note: a & b");
  });

  it("loses the direction controls of every name, unit and note, which could reverse a figure", () => {
    const turn = "\u202E";
    const text = purchaseText(
      order({
        supplierName: `Ac${turn}me`,
        note: `Before${turn} noon`,
        lines: [{ ...flour, productName: `Fl${turn}our`, unitName: `Sa${turn}ck`, baseUnitName: `k${turn}g` }, { ...salt, variantLabel: `Iod${turn}ized` }],
      }),
      `Nena's${turn} Longganisa`,
    );
    expect(text).toBe(TEXT);
  });

  it("has nothing of the business's own in it", () => {
    // What an answer may hold beside what the paper says, from this API or a newer one.
    const inside = { ...order(), onHand: 77, price: 88, contactName: "Ana", mobile: "+639171234567", email: "ana@acme.ph", resellerName: "Aling Rosa" };
    expect(purchaseText(inside, "Nena's Longganisa")).toBe(TEXT);
  });
});
