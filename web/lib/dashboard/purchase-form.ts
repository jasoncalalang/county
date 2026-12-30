import type { ProductView, PurchaseLastLineView, PurchaseOrderInput, PurchaseOrderView, SupplierView, UnitView } from "../api-types";
import type { UnitChoice } from "./units";

// The form of a purchase order that is a draft (plan PI14): what it holds, what it fills in, and
// what it reads into a request.

/** The most lines a purchase order has. */
export const MAX_LINES = 50;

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
  supplierId: string;
  expectedOn: string;
  note: string;
  rows: PurchaseRow[];
}

export type RowErrors = Partial<Record<"goods" | "unit" | "contains" | "quantity" | "cost", string>>;

/** Messages by the field they are under: those of a row by its key, and `form` for the rest. */
export interface PurchaseErrors {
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
  void products;
  return [];
}

/** The form of a purchase order as it is stored, or of a new one with a first line to fill in. */
export function purchaseDraft(stored: PurchaseOrderView | null, goods: Goods[]): PurchaseDraft {
  void [stored, goods];
  return { supplierId: "", expectedOn: "", note: "", rows: [{ key: 0, goods: null, unitId: "", contains: "", quantity: "", cost: "" }] };
}

/** The form with one more line; the same when it has as many as one may. */
export function withLine(draft: PurchaseDraft): PurchaseDraft {
  return draft;
}

export function withoutLine(draft: PurchaseDraft, key: number): PurchaseDraft {
  void key;
  return draft;
}

export function withTyped(draft: PurchaseDraft, key: number, typed: Partial<Pick<PurchaseRow, "contains" | "quantity" | "cost">>): PurchaseDraft {
  void [key, typed];
  return draft;
}

/** Chooses what a line is of, and fills in how it was last bought, else by the product's own unit. */
export function withGoods(draft: PurchaseDraft, key: number, goods: Goods | null, from: PrefillFrom): PurchaseDraft {
  void [key, goods, from];
  return draft;
}

/** Chooses the unit a line is bought in. What it contains follows it; a cost was of the other unit. */
export function withUnit(draft: PurchaseDraft, key: number, unitId: string): PurchaseDraft {
  void [key, unitId];
  return draft;
}

/** What a line offers: what no other line has taken, and its own although that is no longer in use. */
export function goodsFor(draft: PurchaseDraft, key: number, goods: Goods[]): Goods[] {
  void [draft, key];
  return goods;
}

/** The units a line may be bought in: those in use, the product's own although it is retired, and the one it has. */
export function unitsFor(row: PurchaseRow, units: UnitView[]): UnitChoice[] {
  void [row, units];
  return [];
}

/** Whether a line is bought in the product's own unit, which contains one of itself. */
export function byOwnUnit(row: PurchaseRow): boolean {
  void row;
  return false;
}

/** Those a draft may name: in use, and its own although that is retired. */
export function supplierChoices(suppliers: SupplierView[], currentId?: number): { id: number; label: string }[] {
  void [suppliers, currentId];
  return [];
}

/** What a line comes to by what is typed so far, or null while that does not read. */
export function rowFigures(row: PurchaseRow, units: UnitView[]): { amount: string; total: number } | null {
  void [row, units];
  return null;
}

/** What the lines come to together, or null while one does not read. */
export function draftTotal(draft: PurchaseDraft, units: UnitView[]): number | null {
  void [draft, units];
  return null;
}

/**
 * Reads the form into a request, or the messages for the fields that do not check. A browser reads
 * a date typed in part as no date: `unfinishedDate` says that it is one.
 */
export function readPurchase(
  draft: PurchaseDraft,
  units: UnitView[],
  now: Date,
  unfinishedDate = false,
): { ok: true; input: PurchaseOrderInput } | { ok: false; errors: PurchaseErrors } {
  void [draft, units, now, unfinishedDate];
  return { ok: false, errors: {} };
}

/** Whether what was sent is what is stored, whatever way the figures were typed. */
export function sameDraft(sent: PurchaseOrderInput, stored: PurchaseOrderView): boolean {
  void [sent, stored];
  return false;
}

/** Whether the form still says what is stored: only then may that be ordered. */
export function unchanged(draft: PurchaseDraft, stored: PurchaseOrderView): boolean {
  void [draft, stored];
  return false;
}
