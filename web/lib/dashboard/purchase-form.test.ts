import { describe, expect, it } from "vitest";
import type { BranchView, ProductView, PurchaseOrderLineView, PurchaseOrderView, SupplierView, UnitView } from "../api-types";
import { CEBU, CLOSED, MAIN } from "./branches.fixtures";
import {
  byOwnUnit,
  draftTotal,
  goodsFor,
  goodsOf,
  MAX_LINES,
  purchaseDraft,
  readPurchase,
  rowFigures,
  sameDraft,
  supplierChoices,
  unchanged,
  unitsFor,
  withGoods,
  withLine,
  withoutLine,
  withTyped,
  withUnit,
  type PurchaseDraft,
} from "./purchase-form";

// Plan PI14, W3: the form of a draft. Today is 5 November 2026 in Manila.
const NOW = new Date("2026-11-05T01:00:00Z");

const unit = (id: number, name: string, fractional: boolean, active = true): UnitView => ({ id, name, fractional, active });
const KG = unit(1, "kg", true);
const PACK = unit(2, "Pack", false);
const SACK = unit(3, "Sack", false);
const OLD_TRAY = unit(4, "Tray", false, false);
const OLD_TIN = unit(5, "Tin", false, false);
const UNITS = [KG, PACK, SACK, OLD_TRAY, OLD_TIN];

const sold = (id: number, variantId: number, of: UnitView, contains: number, price: number) => ({
  id,
  variantId,
  unitId: of.id,
  unit: of.name,
  fractional: of.fractional,
  contains,
  price,
  active: price > 0,
});
const product = (id: number, name: string, of: UnitView, more: Partial<ProductView> = {}): ProductView => ({
  id,
  name,
  unit: of.name,
  unitId: of.id,
  fractional: of.fractional,
  price: null,
  active: true,
  minOrderQuantity: 0,
  variants: [{ id: id * 10, productId: id, label: "", active: true }],
  sellingUnits: [sold(id * 100, id * 10, of, 1, 0)],
  ...more,
});
const FLOUR = product(1, "Flour", KG);
const TOCINO = product(2, "Tocino", PACK, {
  variants: [
    { id: 20, productId: 2, label: "250 g", active: true },
    { id: 21, productId: 2, label: "500 g", active: false },
  ],
  sellingUnits: [sold(200, 20, PACK, 1, 110), sold(201, 20, SACK, 24, 2400), sold(202, 21, PACK, 1, 200)],
});
const EGGS = product(3, "Eggs", OLD_TRAY);
const GONE = product(4, "Vetsin", KG, { active: false });
const GOODS = goodsOf([FLOUR, TOCINO, EGGS, GONE]);
const goods = (variantId: number) => GOODS.find((each) => each.variantId === variantId)!;
const last = [
  { variantId: 10, unitId: 3, unitName: "Sack", contains: 25, cost: 1250 },
  { variantId: 20, unitId: 5, unitName: "Tin", contains: 12, cost: 900 },
];
const from = { last, units: UNITS };
const NOTHING = { last: [], units: UNITS };

/** A form of the supplier 3 with one line of ten Sacks of flour. */
const tenSacks = (): PurchaseDraft => {
  const draft = { ...withGoods(purchaseDraft(null, GOODS), 0, goods(10), from), supplierId: "3" };
  return withTyped(draft, 0, { quantity: "10" });
};
const line: PurchaseOrderLineView = {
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
const stored = (more: Partial<PurchaseOrderView> = {}): PurchaseOrderView => ({
  id: 7,
  number: 12,
  status: "draft",
  revision: 4,
  supplierId: 3,
  supplierName: "Acme",
  expectedOn: null,
  note: "",
  total: 12500,
  createdAt: "2026-11-05T00:00:00Z",
  orderedAt: null,
  closedAt: null,
  lines: [line],
  ...more,
});
const errorsOf = (draft: PurchaseDraft, unfinished = false) => {
  const read = readPurchase(draft, UNITS, NOW, unfinished);
  return read.ok ? null : read.errors;
};

describe("what can be bought", () => {
  it("is every variant, for sale or not, and says what is no longer in use", () => {
    expect(GOODS.map(({ name, active }) => [name, active])).toEqual([
      ["Flour", true],
      ["Tocino · 250 g", true],
      ["Tocino · 500 g", false],
      ["Eggs", true],
      ["Vetsin", false],
    ]);
  });

  it("offers a line what is in use and no other line has, and its own whatever became of it", () => {
    const two = withLine(tenSacks());
    expect(goodsFor(two, 1, GOODS).map(({ variantId }) => variantId)).toEqual([20, 30]);
    expect(goodsFor(two, 0, GOODS).map(({ variantId }) => variantId)).toEqual([10, 20, 30]);
    const old = withGoods(two, 1, goods(40), from);
    expect(goodsFor(old, 1, GOODS).map(({ variantId }) => variantId)).toEqual([20, 30, 40]);
  });

  it("offers the suppliers in use, and a draft's own although it is retired", () => {
    const supplier = (id: number, name: string, active: boolean): SupplierView => ({ id, name, active, contactName: "", mobile: null, email: null, address: "", note: "" });
    const all = [supplier(3, "Acme", true), supplier(4, "Bayan", false), supplier(5, "Cebu", false)];
    expect(supplierChoices(all)).toEqual([{ id: 3, label: "Acme" }]);
    expect(supplierChoices(all, 4)).toEqual([
      { id: 3, label: "Acme" },
      { id: 4, label: "Bayan (retired)" },
    ]);
  });
});

describe("the lines of the form", () => {
  it("starts with one to fill in, takes more up to the most, and keeps their keys", () => {
    const draft = purchaseDraft(null, GOODS);
    expect(draft).toEqual({ supplierId: "", expectedOn: "", note: "", rows: [{ key: 0, goods: null, unitId: "", contains: "", quantity: "", cost: "" }] });
    const three = withLine(withLine(draft));
    expect(withLine(withoutLine(three, 1)).rows.map(({ key }) => key)).toEqual([0, 2, 3]);
    let full = draft;
    for (let i = 1; i < MAX_LINES; i += 1) full = withLine(full);
    expect(full.rows).toHaveLength(MAX_LINES);
    expect(withLine(full)).toBe(full);
  });

  it("changes the line that was typed in and no other", () => {
    const typed = withTyped(withLine(tenSacks()), 1, { quantity: "3" });
    expect(typed.rows.map(({ quantity }) => quantity)).toEqual(["10", "3"]);
  });
});

describe("what a line is filled in with", () => {
  const filled = (variantId: number, source: Parameters<typeof withGoods>[3]) => {
    const { unitId, contains, cost, quantity } = withGoods(purchaseDraft(null, GOODS), 0, goods(variantId), source).rows[0];
    return { unitId, contains, cost, quantity };
  };

  it("is how it was last bought of the supplier", () => {
    expect(filled(10, from)).toEqual({ unitId: "3", contains: "25", cost: "1250.00", quantity: "" });
  });

  it("is the product's own unit when it never was", () => {
    expect(filled(10, NOTHING)).toEqual({ unitId: "1", contains: "1", cost: "", quantity: "" });
    expect(filled(30, NOTHING)).toEqual({ unitId: "4", contains: "1", cost: "", quantity: "" });
  });

  it("is not a unit retired since, but the product's own", () => {
    expect(filled(20, from)).toEqual({ unitId: "2", contains: "1", cost: "", quantity: "" });
  });

  it("is the last cost of a product that stays on a retired unit", () => {
    const eggs = { last: [{ variantId: 30, unitId: 4, unitName: "Tray", contains: 1, cost: 210.5 }], units: UNITS };
    expect(filled(30, eggs)).toEqual({ unitId: "4", contains: "1", cost: "210.50", quantity: "" });
  });

  it("is nothing once no item is chosen, and keeps a quantity that was typed", () => {
    expect(withGoods(tenSacks(), 0, null, from).rows[0]).toEqual({ key: 0, goods: null, unitId: "", contains: "", quantity: "10", cost: "" });
  });

  it("follows the unit: what the variant is sold by, else to be typed; and no cost of another unit", () => {
    const tocino = withTyped(withGoods(purchaseDraft(null, GOODS), 0, goods(20), NOTHING), 0, { cost: "95" });
    expect(withUnit(tocino, 0, "3").rows[0]).toMatchObject({ unitId: "3", contains: "24", cost: "" });
    const flour = withUnit(tenSacks(), 0, "2").rows[0];
    expect(flour).toMatchObject({ unitId: "2", contains: "", quantity: "10", cost: "" });
    expect(byOwnUnit(flour)).toBe(false);
    const own = withUnit(tenSacks(), 0, "1").rows[0];
    expect(own).toMatchObject({ unitId: "1", contains: "1" });
    expect(byOwnUnit(own)).toBe(true);
  });
});

describe("the units a line may be bought in", () => {
  const labels = (variantId: number, unitId?: string) => {
    const draft = withGoods(purchaseDraft(null, GOODS), 0, goods(variantId), NOTHING);
    return unitsFor({ ...draft.rows[0], ...(unitId ? { unitId } : {}) }, UNITS).map(({ label }) => label);
  };

  it("are those in use", () => {
    expect(labels(10)).toEqual(["kg", "Pack", "Sack"]);
  });

  it("have the product's own although it is retired, and no other that is", () => {
    expect(labels(30)).toEqual(["kg", "Pack", "Sack", "Tray (retired)"]);
  });

  it("have the one a stored line has although it was retired since", () => {
    expect(labels(10, "5")).toEqual(["kg", "Pack", "Sack", "Tin (retired)"]);
    expect(labels(30, "5")).toEqual(["kg", "Pack", "Sack", "Tray (retired)", "Tin (retired)"]);
  });
});

describe("what is read of the form", () => {
  it("is the body of the request, without what was left empty", () => {
    const read = readPurchase(tenSacks(), UNITS, NOW);
    expect(read).toEqual({ ok: true, input: { supplierId: 3, lines: [{ variantId: 10, unitId: 3, contains: 25, quantity: 10, cost: 1250 }] } });
    expect(read.ok && Object.keys(read.input).sort()).toEqual(["lines", "supplierId"]);
    expect(readPurchase({ ...tenSacks(), expectedOn: "2026-11-12", note: " Before noon " }, UNITS, NOW)).toMatchObject({
      ok: true,
      input: { expectedOn: "2026-11-12", note: "Before noon" },
    });
  });

  it("needs a supplier, a line and an item on each", () => {
    expect(errorsOf(purchaseDraft(null, GOODS))).toEqual({ supplierId: "Choose a supplier.", rows: { 0: { goods: "Choose an item." } } });
    expect(errorsOf(withoutLine(tenSacks(), 0))).toEqual({ lines: "Add at least one item." });
  });

  it.each([
    ["2025-11-04", "Check the year."],
    ["2025-11-05", null],
    ["2028-11-05", null],
    ["2028-11-06", "Check the year."],
    ["2026-02-30", "Enter a date such as 2027-02-20."],
  ])("takes a date from a year back to two years ahead: %s", (expectedOn, message) => {
    expect(errorsOf({ ...tenSacks(), expectedOn })?.expectedOn ?? null).toBe(message);
  });

  // Plan PI15, B-W3
  it("names the branch the goods go to: the one there is, or the one chosen once there are two", () => {
    const at = (branches: BranchView[], branchId?: string) => {
      const read = readPurchase({ ...tenSacks(), branchId: branchId ?? purchaseDraft(null, GOODS, branches).branchId }, UNITS, NOW, false, branches);
      return read.ok ? read.input.branchId : read.errors;
    };
    expect(at([])).toBeUndefined();
    expect(at([MAIN])).toBe(3);
    expect(at([MAIN, CEBU, CLOSED], "4")).toBe(4);
    for (const none of [undefined, "", "5"]) expect(at([MAIN, CEBU, CLOSED], none)).toEqual({ branchId: "Choose a branch." });
  });

  it("does not take a date typed in part for none", () => {
    expect(errorsOf(tenSacks(), true)).toEqual({ expectedOn: "Enter the whole date, or clear it." });
  });

  it("bounds the note", () => {
    expect(errorsOf({ ...tenSacks(), note: "A".repeat(201) })).toEqual({ note: "Use 200 characters or fewer." });
    expect(errorsOf({ ...tenSacks(), note: "A".repeat(200) })).toBeNull();
  });

  it.each(["", "0", "-1", "1.5", "10000", "ten"])("refuses the quantity %s of a whole unit", (quantity) => {
    expect(errorsOf(withTyped(tenSacks(), 0, { quantity }))).toEqual({ rows: { 0: { quantity: "Enter a whole number from 1 to 9999." } } });
  });

  it("takes up to three decimals of a unit that has fractions", () => {
    const kilos = (quantity: string) => errorsOf(withTyped(withUnit(tenSacks(), 0, "1"), 0, { quantity, cost: "50" }));
    expect(["0.001", "2.5", "9999", " 3 "].map(kilos)).toEqual([null, null, null, null]);
    const message = { rows: { 0: { quantity: "Enter a number from 0.001 to 9999, with up to 3 decimals." } } };
    expect(["0.0001", "9999.001", "0", "1.2345"].map(kilos)).toEqual([message, message, message, message]);
  });

  it.each(["", "0", "1001", "2.5", "-3"])("refuses that a unit contains %s", (contains) => {
    expect(errorsOf(withTyped(tenSacks(), 0, { contains }))).toEqual({ rows: { 0: { contains: "Use a whole number from 1 to 1000." } } });
  });

  it("takes a cost with commas, and 0 for goods given free", () => {
    const cost = (typed: string) => {
      const read = readPurchase(withTyped(tenSacks(), 0, { cost: typed }), UNITS, NOW);
      return read.ok ? read.input.lines[0].cost : read.errors.rows?.[0]?.cost;
    };
    expect(["1,250.50", "₱12", "0", "0.00", "0.01"].map(cost)).toEqual([1250.5, 12, 0, 0, 0.01]);
    const message = "Enter a cost such as 1,250.00, or 0 for goods given free.";
    expect(["", "-1", "1.234", "12345678901", "free"].map(cost)).toEqual([message, message, message, message, message]);
  });

  it("does not take more than the API can hold", () => {
    expect(errorsOf(withTyped(tenSacks(), 0, { cost: "9999999999.99" }))).toEqual({ lines: "The total is above ₱9,999,999,999.99." });
  });

  it("names every field at fault of every line", () => {
    const two = withGoods(withLine(tenSacks()), 1, goods(20), NOTHING);
    expect(errorsOf(withTyped(two, 0, { quantity: "0" }))).toEqual({
      rows: { 0: { quantity: "Enter a whole number from 1 to 9999." }, 1: { quantity: "Enter a whole number from 1 to 9999.", cost: "Enter a cost such as 1,250.00, or 0 for goods given free." } },
    });
  });
});

describe("the figures as they are typed", () => {
  it("say what a line and the lines come to", () => {
    const one = tenSacks();
    expect(rowFigures(one.rows[0], UNITS)).toEqual({ amount: "10 Sack of 25 kg = 250 kg", total: 12500 });
    expect(draftTotal(one, UNITS)).toBe(12500);
  });

  it("say nothing while a figure does not read", () => {
    const two = withLine(tenSacks());
    expect(rowFigures(two.rows[1], UNITS)).toBeNull();
    expect(draftTotal(two, UNITS)).toBeNull();
  });
});

describe("a form and what is stored", () => {
  it("starts as what is stored, and is unchanged", () => {
    const order = stored({ expectedOn: "2026-11-12", note: "Before noon" });
    const draft = purchaseDraft(order, GOODS);
    expect(draft).toEqual({
      supplierId: "3",
      expectedOn: "2026-11-12",
      note: "Before noon",
      rows: [{ key: 0, goods: goods(10), unitId: "3", contains: "25", quantity: "10", cost: "1250.00" }],
    });
    expect(unchanged(draft, order)).toBe(true);
  });

  it("is unchanged however the same figures are typed", () => {
    const draft = withTyped(purchaseDraft(stored(), GOODS), 0, { quantity: "10.0", cost: "1,250" });
    expect(unchanged({ ...draft, note: "  " }, stored())).toBe(true);
  });

  it.each([
    ["a quantity", (d: PurchaseDraft) => withTyped(d, 0, { quantity: "11" })],
    ["a cost", (d: PurchaseDraft) => withTyped(d, 0, { cost: "1250.01" })],
    ["a figure that does not read", (d: PurchaseDraft) => withTyped(d, 0, { cost: "" })],
    ["what a unit contains", (d: PurchaseDraft) => withTyped(d, 0, { contains: "24" })],
    ["a unit", (d: PurchaseDraft) => withUnit(d, 0, "2")],
    ["an item", (d: PurchaseDraft) => withGoods(d, 0, goods(20), from)],
    ["the supplier", (d: PurchaseDraft) => ({ ...d, supplierId: "4" })],
    ["the date", (d: PurchaseDraft) => ({ ...d, expectedOn: "2026-11-12" })],
    ["the note", (d: PurchaseDraft) => ({ ...d, note: "Before noon" })],
    ["one more line", (d: PurchaseDraft) => withLine(d)],
    ["one line less", (d: PurchaseDraft) => withoutLine(d, 0)],
  ])("is changed by %s", (_what, change) => {
    expect(unchanged(change(purchaseDraft(stored(), GOODS)), stored())).toBe(false);
  });

  it("knows what was sent in what came back", () => {
    const sent = { supplierId: 3, lines: [{ variantId: 10, unitId: 3, contains: 25, quantity: 10, cost: 1250 }] };
    expect(sameDraft(sent, stored())).toBe(true);
    expect(sameDraft({ ...sent, note: "Before noon", expectedOn: "2026-11-12" }, stored({ note: "Before noon", expectedOn: "2026-11-12" }))).toBe(true);
    expect(sameDraft({ ...sent, lines: [{ ...sent.lines[0], quantity: 11 }] }, stored())).toBe(false);
    expect(sameDraft(sent, stored({ note: "Before noon" }))).toBe(false);
    expect(sameDraft(sent, stored({ lines: [line, { ...line, variantId: 20 }] }))).toBe(false);
  });

  // Plan PI15, B-W8.
  it("knows the branch that was sent, and asks for none when none was", () => {
    const sent = { supplierId: 3, lines: [{ variantId: 10, unitId: 3, contains: 25, quantity: 10, cost: 1250 }] };
    expect(sameDraft({ ...sent, branchId: 4 }, stored({ branchId: 3 }))).toBe(false);
    expect(sameDraft({ ...sent, branchId: 4 }, stored({ branchId: 4 }))).toBe(true);
    expect(sameDraft(sent, stored({ branchId: 3 }))).toBe(true);
  });
});
