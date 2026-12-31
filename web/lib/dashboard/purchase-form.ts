import type { BranchView, ProductView, PurchaseLastLineView, PurchaseOrderInput, PurchaseOrderView, SupplierView, UnitView } from "../api-types";
import { formatMoney, manilaDate } from "../format";
import { lineName } from "../items";
import { CHOOSE_BRANCH, pickBranch, startingBranch } from "./branches";
import { calendarDay, yearsAfter } from "./dates";
import { readPrice } from "./price";
import { amountText, lineTotal, orderTotal } from "./purchase-orders";
import { unitChoices, type UnitChoice } from "./units";

// The form of a purchase order that is a draft (plan PI14): what it holds, what it fills in, and
// what it reads into a request.

/** The most lines a purchase order has. */
export const MAX_LINES = 50;
/** The most a money column of the API holds. */
const MAX_TOTAL = 9_999_999_999.99;
const MAX_NOTE = 200;
const MAX_CONTAINS = 1000;
const MAX_QUANTITY = 9999;
const YEARS_BACK = 1;
const YEARS_AHEAD = 2;

/** What can be bought: a variant of any product, for sale or not. */
export interface Goods {
  variantId: number;
  /** "Flour · Brown" */
  name: string;
  /** The product's own unit. */
  baseUnitId: number;
  baseUnitName: string;
  /** The units the variant is sold by, with what each contains. */
  sold: { unitId: number; contains: number }[];
  /** Whether the variant and its product are in use. */
  active: boolean;
}

/** One line of the form, as typed; its key stays its own while others come and go. */
export interface PurchaseRow {
  key: number;
  /** Null until one is chosen. */
  goods: Goods | null;
  unitId: string;
  contains: string;
  quantity: string;
  cost: string;
}

export interface PurchaseDraft {
  /** Where the goods go, of a new one alone: it never changes. */
  branchId?: string;
  supplierId: string;
  expectedOn: string;
  note: string;
  rows: PurchaseRow[];
}

export type RowErrors = Partial<Record<"goods" | "unit" | "contains" | "quantity" | "cost", string>>;

/** Messages by the field they are under: those of a row by its key, and `form` for the rest. */
export interface PurchaseErrors {
  branchId?: string;
  supplierId?: string;
  expectedOn?: string;
  note?: string;
  lines?: string;
  rows?: Record<number, RowErrors>;
  form?: string;
}

/** What a row is filled in from: what was last bought of the supplier, and the business's units. */
export interface PrefillFrom {
  last: PurchaseLastLineView[];
  units: UnitView[];
}

/** Every variant of the products, with the way it is counted. */
export function goodsOf(products: ProductView[]): Goods[] {
  return products.flatMap((product) =>
    (product.variants ?? []).map(({ id, label, active }) => ({
      variantId: id,
      name: lineName(product.name, label),
      baseUnitId: product.unitId,
      baseUnitName: product.unit,
      sold: (product.sellingUnits ?? []).filter(({ variantId }) => variantId === id).map(({ unitId, contains }) => ({ unitId, contains })),
      active: product.active && active,
    })),
  );
}

/** What a line says before an item is chosen, but for its quantity. */
const NOT_CHOSEN = { goods: null, unitId: "", contains: "", cost: "" };
const money = (value: number) => value.toFixed(2);

/** The form of a purchase order as it is stored, or of a new one with a first line to fill in. */
export function purchaseDraft(stored: PurchaseOrderView | null, goods: Goods[], branches: BranchView[] = []): PurchaseDraft {
  if (!stored) return withLine({ branchId: startingBranch(branches) || undefined, supplierId: "", expectedOn: "", note: "", rows: [] });
  return {
    supplierId: String(stored.supplierId),
    expectedOn: stored.expectedOn ?? "",
    note: stored.note,
    rows: stored.lines.map(({ variantId, unitId, contains, quantity, cost }, key) => ({
      key,
      goods: goods.find((each) => each.variantId === variantId) ?? null,
      unitId: String(unitId),
      contains: String(contains),
      quantity: String(quantity),
      cost: money(cost),
    })),
  };
}

/** The form with one more line; the same when it has as many as one may. */
export function withLine(draft: PurchaseDraft): PurchaseDraft {
  if (draft.rows.length >= MAX_LINES) return draft;
  const key = Math.max(-1, ...draft.rows.map((row) => row.key)) + 1;
  return { ...draft, rows: [...draft.rows, { key, quantity: "", ...NOT_CHOSEN }] };
}

export function withoutLine(draft: PurchaseDraft, key: number): PurchaseDraft {
  return { ...draft, rows: draft.rows.filter((row) => row.key !== key) };
}

const changed = (draft: PurchaseDraft, key: number, change: (row: PurchaseRow) => Partial<PurchaseRow>): PurchaseDraft => ({
  ...draft,
  rows: draft.rows.map((row) => (row.key === key ? { ...row, ...change(row) } : row)),
});

export function withTyped(draft: PurchaseDraft, key: number, typed: Partial<Pick<PurchaseRow, "contains" | "quantity" | "cost">>): PurchaseDraft {
  return changed(draft, key, () => typed);
}

/** Chooses what a line is of, and fills in how it was last bought, else by the product's own unit. */
export function withGoods(draft: PurchaseDraft, key: number, goods: Goods | null, from: PrefillFrom): PurchaseDraft {
  return changed(draft, key, () => (goods ? { goods, ...filledIn(goods, from) } : NOT_CHOSEN));
}

/** A unit retired since it was last bought in is not filled in: the API refuses it, but for the product's own. */
function filledIn(goods: Goods, { last, units }: PrefillFrom): Pick<PurchaseRow, "unitId" | "contains" | "cost"> {
  const bought = last.find(({ variantId }) => variantId === goods.variantId);
  const usable = bought && unitChoices(units, goods.baseUnitId).some(({ id }) => id === bought.unitId);
  if (!usable) return { unitId: String(goods.baseUnitId), contains: "1", cost: "" };
  return { unitId: String(bought.unitId), contains: String(bought.contains), cost: money(bought.cost) };
}

/** Chooses the unit a line is bought in. What it contains follows it; a cost was of the other unit. */
export function withUnit(draft: PurchaseDraft, key: number, unitId: string): PurchaseDraft {
  return changed(draft, key, ({ goods }) => ({ unitId, contains: containsOf(goods, Number(unitId)), cost: "" }));
}

/** What the variant's own units say that one of this unit contains, or nothing. */
function containsOf(goods: Goods | null, unitId: number): string {
  if (goods?.baseUnitId === unitId) return "1";
  const sold = goods?.sold.find((each) => each.unitId === unitId);
  return sold ? String(sold.contains) : "";
}

/** What a line offers: what no other line has taken, and its own although that is no longer in use. */
export function goodsFor(draft: PurchaseDraft, key: number, goods: Goods[]): Goods[] {
  const taken = new Set(draft.rows.filter((row) => row.key !== key).map((row) => row.goods?.variantId));
  const own = draft.rows.find((row) => row.key === key)?.goods?.variantId;
  return goods.filter(({ variantId, active }) => variantId === own || (active && !taken.has(variantId)));
}

/** The units a line may be bought in: those in use, the product's own although it is retired, and the one it has. */
export function unitsFor({ goods, unitId }: PurchaseRow, units: UnitView[]): UnitChoice[] {
  const choices = unitChoices(units, goods?.baseUnitId);
  const has = unitChoices(units, Number(unitId)).filter(({ id }) => !choices.some((choice) => choice.id === id));
  return [...choices, ...has];
}

/** Whether a line is bought in the product's own unit, which contains one of itself. */
export const byOwnUnit = ({ goods, unitId }: PurchaseRow): boolean => goods?.baseUnitId === Number(unitId);

/** Those a draft may name: in use, and its own although that is retired. */
export const supplierChoices = (suppliers: SupplierView[], currentId?: number): UnitChoice[] => unitChoices(suppliers, currentId);

type Line = PurchaseOrderInput["lines"][number];

/** Above 0 and at most 9999, or null. */
function readQuantity(text: string, fractional: boolean): number | null {
  if (!(fractional ? /^\d{1,4}(\.\d{1,3})?$/ : /^\d{1,4}$/).test(text)) return null;
  const quantity = Number(text);
  return quantity > 0 && quantity <= MAX_QUANTITY ? quantity : null;
}
const quantityMessage = (fractional: boolean) =>
  fractional ? `Enter a number from 0.001 to ${MAX_QUANTITY}, with up to 3 decimals.` : `Enter a whole number from 1 to ${MAX_QUANTITY}.`;

/** What one contains, or null. */
function readContains(text: string): number | null {
  const contains = /^\d{1,4}$/.test(text) ? Number(text) : 0;
  return contains >= 1 && contains <= MAX_CONTAINS ? contains : null;
}

/** A cost, 0 for goods given free, or null. */
const readCost = (text: string): number | null => (/^0+(\.0{1,2})?$/.test(text.trim()) ? 0 : readPrice(text));

/** A line of the request, or what does not check of a row. */
function readRow(row: PurchaseRow, units: UnitView[]): { line: Line } | { errors: RowErrors } {
  const { goods } = row;
  // Without its item no figure can be judged.
  if (!goods) return { errors: { goods: "Choose an item." } };
  const unit = units.find(({ id }) => id === Number(row.unitId));
  const fractional = unit?.fractional ?? false;
  const contains = readContains(row.contains.trim());
  const quantity = readQuantity(row.quantity.trim(), fractional);
  const cost = readCost(row.cost);
  if (unit && contains !== null && quantity !== null && cost !== null) return { line: { variantId: goods.variantId, unitId: unit.id, contains, quantity, cost } };
  const errors: RowErrors = {};
  if (!unit) errors.unit = "Choose a unit.";
  if (contains === null) errors.contains = `Use a whole number from 1 to ${MAX_CONTAINS}.`;
  if (quantity === null) errors.quantity = quantityMessage(fractional);
  if (cost === null) errors.cost = "Enter a cost such as 1,250.00, or 0 for goods given free.";
  return { errors };
}

/** What a line comes to by what is typed so far, or null while that does not read. */
export function rowFigures(row: PurchaseRow, units: UnitView[]): { amount: string; total: number } | null {
  const read = readRow(row, units);
  if (!row.goods || "errors" in read) return null;
  const { quantity, contains, cost, unitId } = read.line;
  const unitName = units.find(({ id }) => id === unitId)!.name;
  return { amount: amountText({ quantity, unitName, contains, baseUnitName: row.goods.baseUnitName }), total: lineTotal(cost, quantity) };
}

/** What the lines come to together, or null while one does not read. */
export function draftTotal(draft: PurchaseDraft, units: UnitView[]): number | null {
  const figures = draft.rows.map((row) => rowFigures(row, units));
  return figures.some((each) => each === null) ? null : orderTotal(figures.map((each) => each!.total));
}

/** What is wrong with the day the goods are expected, by the day in Manila. One that has passed is taken. */
function dateError(typed: string, unfinished: boolean, now: Date): string | undefined {
  if (unfinished) return "Enter the whole date, or clear it.";
  if (!typed) return undefined;
  if (!calendarDay(typed)) return "Enter a date such as 2027-02-20.";
  const today = manilaDate(now);
  return typed < yearsAfter(today, -YEARS_BACK) || typed > yearsAfter(today, YEARS_AHEAD) ? "Check the year." : undefined;
}

/**
 * Reads the form into a request, or the messages for the fields that do not check. A browser reads
 * a date typed in part as no date: `unfinishedDate` says that it is one. `branches` are those a new
 * one can be for, and none for a draft that is stored.
 */
export function readPurchase(
  draft: PurchaseDraft,
  units: UnitView[],
  now: Date,
  unfinishedDate = false,
  branches: BranchView[] = [],
): { ok: true; input: PurchaseOrderInput } | { ok: false; errors: PurchaseErrors } {
  const errors: PurchaseErrors = {};
  const at = pickBranch(branches, draft.branchId);
  if (!at) errors.branchId = CHOOSE_BRANCH;
  const supplierId = Number(draft.supplierId);
  if (!supplierId) errors.supplierId = "Choose a supplier.";
  const wrongDate = dateError(draft.expectedOn, unfinishedDate, now);
  if (wrongDate) errors.expectedOn = wrongDate;
  const note = draft.note.trim();
  if (note.length > MAX_NOTE) errors.note = `Use ${MAX_NOTE} characters or fewer.`;
  if (draft.rows.length === 0) errors.lines = "Add at least one item.";
  if ((draftTotal(draft, units) ?? 0) > MAX_TOTAL) errors.lines = `The total is above ${formatMoney(MAX_TOTAL)}.`;
  const lines = draft.rows.flatMap((row) => {
    const read = readRow(row, units);
    if ("line" in read) return [read.line];
    errors.rows = { ...errors.rows, [row.key]: read.errors };
    return [];
  });
  if (Object.keys(errors).length) return { ok: false, errors };
  return { ok: true, input: { ...at, supplierId, ...(draft.expectedOn ? { expectedOn: draft.expectedOn } : {}), ...(note ? { note } : {}), lines } };
}

/** Whether it is stored for another branch than the one it was sent for. */
export const otherBranch = (sent: PurchaseOrderInput, stored: PurchaseOrderView): boolean => sent.branchId !== undefined && sent.branchId !== stored.branchId;

const LINE: (keyof Line)[] = ["variantId", "unitId", "contains", "quantity", "cost"];

/** Whether what was sent is what is stored, whatever way the figures were typed. A save of a stored draft sends no branch. */
export function sameDraft(sent: PurchaseOrderInput, stored: PurchaseOrderView): boolean {
  return (
    !otherBranch(sent, stored) &&
    sent.supplierId === stored.supplierId &&
    (sent.expectedOn ?? null) === stored.expectedOn &&
    (sent.note ?? "") === stored.note &&
    sent.lines.length === stored.lines.length &&
    sent.lines.every((line, index) => LINE.every((name) => line[name] === stored.lines[index][name]))
  );
}

/** Whether the form still says what is stored: only then may that be ordered. A figure that does not read is a change. */
export function unchanged(draft: PurchaseDraft, stored: PurchaseOrderView): boolean {
  const figure = (text: string) => (text.trim() ? Number(text) : NaN);
  const lines = draft.rows.map(({ goods, unitId, contains, quantity, cost }) => ({
    variantId: goods?.variantId ?? NaN,
    unitId: Number(unitId),
    contains: figure(contains),
    quantity: figure(quantity),
    cost: readCost(cost) ?? NaN,
  }));
  return sameDraft({ supplierId: Number(draft.supplierId), expectedOn: draft.expectedOn || undefined, note: draft.note.trim(), lines }, stored);
}
