import type { BranchView, LotView, ProductView, StockRowView, TransferInput, TransferView } from "../api-types";
import type { Verbs } from "./api";
import { branchChoices, CHOOSE_BRANCH } from "./branches";
import { fieldErrors, hasStatus, isUnanswered, TRY_AGAIN, unexpectedFailure } from "./errors";
import { lotName } from "./lots";
import { loadRows, type Get } from "./paging";
import { quantityMessage, readQuantity } from "./recipes";
import { stockName } from "./stock";
import { MAX_NOTE, NOTE_MESSAGE, type SaveKey } from "./stock-forms";

// The form that moves stock from one branch to another (plan PI15): what it holds, what it reads
// into a request, and what its save does.

/** The most lines a transfer has. */
export const MAX_LINES = 50;
const MAY_BE_MOVED = "An earlier save may have gone through: close this and check the transfers before saving again.";

/** What there is at a branch that can go. */
export interface Movable {
  variantId: number;
  /** "Tocino · 250 g" */
  name: string;
  unitName: string;
  fractional: boolean;
  onHand: number;
  lotsTracked: boolean;
  /** What of it is in no lot. */
  withoutLot: number;
}

/** What a line takes of goods with lots that are in none. */
export const WITHOUT_LOT = "none";

/** One line of the form, as typed; its key stays its own while others come and go. */
export interface TransferRow {
  key: number;
  /** Null until one is chosen. */
  goods: Movable | null;
  /** The id of a lot, `WITHOUT_LOT`, or empty until one is chosen. */
  lot: string;
  quantity: string;
}

export interface TransferDraft {
  from: string;
  to: string;
  note: string;
  rows: TransferRow[];
}

export type TransferRowErrors = Partial<Record<"goods" | "lot" | "quantity", string>>;

/** Messages by the field they are under: those of a row by its key, and `form` for the rest. */
export interface TransferErrors {
  from?: string;
  to?: string;
  note?: string;
  lines?: string;
  rows?: Record<number, TransferRowErrors>;
  form?: string;
}

export type TransferSave = { kind: "saved"; transfer: TransferView } | { kind: "refused"; errors: TransferErrors };

/** Whether there is a branch to move stock from and another to move it to. */
export const canMove = (branches: BranchView[]): boolean => branchChoices(branches).length > 1;

/** A form with a first line to fill in. */
export const newTransfer = (): TransferDraft => withLine({ from: "", to: "", note: "", rows: [] });

/** The form with one more line; the same when it has as many as one may. */
export function withLine(draft: TransferDraft): TransferDraft {
  if (draft.rows.length >= MAX_LINES) return draft;
  const key = Math.max(-1, ...draft.rows.map((row) => row.key)) + 1;
  return { ...draft, rows: [...draft.rows, { key, goods: null, lot: "", quantity: "" }] };
}

export function withoutLine(draft: TransferDraft, key: number): TransferDraft {
  return { ...draft, rows: draft.rows.filter((row) => row.key !== key) };
}

const changed = (draft: TransferDraft, key: number, change: Partial<TransferRow>): TransferDraft => ({
  ...draft,
  rows: draft.rows.map((row) => (row.key === key ? { ...row, ...change } : row)),
});

/** Chooses what a line is of: a lot is of one item, so none is chosen yet. */
export const withGoods = (draft: TransferDraft, key: number, goods: Movable | null): TransferDraft => changed(draft, key, { goods, lot: "" });

export const withTyped = (draft: TransferDraft, key: number, typed: Partial<Pick<TransferRow, "lot" | "quantity">>): TransferDraft => changed(draft, key, typed);

/** Chooses where the goods leave: the lines start again, and they go to the only other branch if there is one. */
export function withFrom(draft: TransferDraft, from: string, branches: BranchView[]): TransferDraft {
  const others = branchChoices(branches).filter(({ id }) => String(id) !== from);
  const kept = draft.to === from ? "" : draft.to;
  const to = others.length === 1 ? String(others[0].id) : kept;
  return { ...newTransfer(), note: draft.note, from, to: from ? to : "" };
}

/** What a branch has that can go: on hand, or in a lot although more went out of none than there was. */
export async function movableAt(get: Get, branchId: number): Promise<Movable[]> {
  const [stock, products] = await Promise.all([loadRows<StockRowView>(get, "/stock", { branchId }, Infinity), loadRows<ProductView>(get, "/products", {}, Infinity)]);
  const fractional = new Set(products.items.filter((product) => product.fractional).map(({ id }) => id));
  return stock.items
    .filter(({ onHand, lotsTracked }) => onHand > 0 || lotsTracked)
    .map((row) => ({
      variantId: row.id,
      name: stockName(row),
      unitName: row.unitName,
      fractional: fractional.has(row.productId),
      onHand: row.onHand,
      lotsTracked: Boolean(row.lotsTracked),
      withoutLot: row.withoutLot ?? row.onHand,
    }));
}

/** What a line of goods with lots is of: "A1, expires 20 Feb 2027 (4 Pack)", or what is in none. */
export function lotChoices({ unitName, withoutLot }: Movable, lots: LotView[]): { value: string; label: string }[] {
  return [
    ...lots.map((lot) => ({ value: String(lot.id), label: `${lotName(lot)} (${lot.onHand} ${unitName}${lot.expired ? ", expired" : ""})` })),
    ...(withoutLot > 0 ? [{ value: WITHOUT_LOT, label: `Without a lot (${withoutLot} ${unitName})` }] : []),
  ];
}

type Unkeyed = Omit<TransferInput, "idempotencyKey">;

const TAKEN = { goods: "This item is already on another line.", lot: "This lot is already on another line." };
const ofLot = ({ goods, lot }: TransferRow): boolean => Boolean(goods?.lotsTracked) && lot !== WITHOUT_LOT;
/** What no other line may be of. */
const takes = (row: TransferRow): string => (ofLot(row) ? `lot ${row.lot}` : `variant ${row.goods?.variantId}`);

function rowErrors(row: TransferRow, before: TransferRow[]): TransferRowErrors {
  const { goods, lot } = row;
  if (!goods) return { goods: "Choose an item." };
  const errors: TransferRowErrors = {};
  if (goods.lotsTracked && !lot) errors.lot = "Choose a lot.";
  else if (before.some((other) => other.goods && takes(other) === takes(row))) {
    const under = goods.lotsTracked ? "lot" : "goods";
    errors[under] = TAKEN[under];
  }
  if (!readQuantity(row.quantity, goods.fractional)) errors.quantity = quantityMessage(goods.fractional);
  return errors;
}

/** What is wrong with where the goods go; a branch that was closed meanwhile is none that can be chosen. */
function wayErrors({ from, to }: TransferDraft, branches: BranchView[]): TransferErrors {
  const open = (text: string) => branchChoices(branches).some(({ id }) => String(id) === text);
  if (from && to === from) return { to: "Choose another branch." };
  return { ...(!open(from) && { from: CHOOSE_BRANCH }), ...(!open(to) && { to: CHOOSE_BRANCH }) };
}

/** The request of the form as typed, or what is wrong with it. */
export function readTransfer(draft: TransferDraft, branches: BranchView[]): { ok: true; input: Unkeyed } | { ok: false; errors: TransferErrors } {
  const note = draft.note.trim();
  const errors = wayErrors(draft, branches);
  if (note.length > MAX_NOTE) errors.note = NOTE_MESSAGE;
  if (draft.rows.length === 0) errors.lines = "Add at least one item.";
  const wrong = draft.rows.map((row, i) => [row.key, rowErrors(row, draft.rows.slice(0, i))] as const).filter(([, each]) => Object.keys(each).length > 0);
  if (wrong.length) errors.rows = Object.fromEntries(wrong);
  if (Object.keys(errors).length) return { ok: false, errors };
  const [lots, loose] = [draft.rows.filter(ofLot), draft.rows.filter((row) => !ofLot(row))];
  return {
    ok: true,
    input: {
      fromBranchId: Number(draft.from),
      toBranchId: Number(draft.to),
      ...(note && { note }),
      lines: loose.map(({ goods, quantity }) => ({ variantId: goods!.variantId, quantity: Number(quantity) })),
      ...(lots.length > 0 && { lotLines: lots.map(({ lot, quantity }) => ({ lotId: Number(lot), quantity: Number(quantity) })) }),
    },
  };
}

/** Moves the goods under the form's one key, which only a success ends: no press of one form moves them twice. */
export async function saveTransfer(api: Pick<Verbs, "post">, key: SaveKey, draft: TransferDraft, input: Unkeyed): Promise<TransferSave> {
  try {
    const transfer = await api.post<TransferView>("/stock/transfers", { ...input, idempotencyKey: key.current() });
    // A body that was cut off is read as {}. The next press gets the whole answer, under the same key.
    if (!transfer.id) throw new Error("The answer does not hold the transfer");
    key.settled();
    return { kind: "saved", transfer };
  } catch (error) {
    if (isUnanswered(error)) key.unanswered();
    return { kind: "refused", errors: transferFailure(error, key, draft) };
  }
}

/** `lotLines[2].quantity`: each list of the request has the rows of its kind, in the order of the form. */
const LINE_FIELD = /^(lines|lotLines)\[(\d+)\]\.(\w+)$/;
const ROW_FIELDS: Record<string, keyof TransferRowErrors> = { variantId: "goods", lotId: "lot", quantity: "quantity" };
const FORM_FIELDS: Record<string, "from" | "to" | "note" | "lines"> = { fromBranchId: "from", toBranchId: "to", note: "note", lines: "lines" };

/** What a refused save shows; nothing for a 401, already on its way to sign-in. */
function transferFailure(error: unknown, key: SaveKey, { rows }: TransferDraft): TransferErrors {
  if (hasStatus(error, 404)) return { form: "A branch, an item or a lot no longer exists. Close this and start again." };
  if (hasStatus(error, 409)) return { form: `${error.problem.detail ?? TRY_AGAIN}${key.mayBeSaved() ? `. ${MAY_BE_MOVED}` : ""}` };
  const fields = fieldErrors(error);
  if (!fields) {
    const form = unexpectedFailure(error);
    return form ? { form } : {};
  }
  const errors: TransferErrors = {};
  for (const [name, message] of Object.entries(fields)) {
    const [, list, index, of] = LINE_FIELD.exec(name) ?? [];
    const row = rows.filter((each) => ofLot(each) === (list === "lotLines"))[Number(index)];
    if (row && Object.hasOwn(ROW_FIELDS, of)) errors.rows = { ...errors.rows, [row.key]: { ...errors.rows?.[row.key], [ROW_FIELDS[of]]: message } };
    else if (Object.hasOwn(FORM_FIELDS, name)) errors[FORM_FIELDS[name]] = message;
    else errors.form ??= message;
  }
  return errors;
}
