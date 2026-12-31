import type {
  AdjustmentReason,
  BranchView,
  ProductStockView,
  ReorderPointInput,
  StockAdjustmentInput,
  StockChangeView,
  StockCountInput,
  StockRowView,
  StockStartInput,
} from "../api-types";
import type { Verbs } from "./api";
import { atBranchText } from "./branches";
import { sendSave, type Conflict } from "./conflicts";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";
import { listPath } from "./paging";
import { stockName, stockRowKey } from "./stock";

// The forms that change stock on hand (plan PI11): what each reads and sends, the key a save keeps
// until it is settled, and what a refusal does to the dialog.

/** Messages by the field they are under, and `form` for the rest. */
export type StockErrors = Partial<Record<string, string>>;
export type Read<T> = { ok: true; input: T } | { ok: false; errors: StockErrors };

/** What a dialog does after a save; `S` is what it shows, its product's stock at least. */
export type StockSave<T, S = ProductStockView> =
  | { kind: "saved"; result: T }
  | { kind: "refused"; errors: StockErrors }
  /** A conflict: it shows the figures now and why, a figure that moved or else a rule, and the next save goes by them. */
  | { kind: "changed"; stock: S; message: string }
  /** Tracking was started or stopped meanwhile: there is nothing left to save. */
  | { kind: "over"; message: string };

type Unkeyed<T> = Omit<T, "idempotencyKey">;
type StockApi = Pick<Verbs, "get" | "post" | "put">;

export const REASONS: { label: string; adds: boolean; reasons: { reason: AdjustmentReason; label: string }[] }[] = [
  {
    label: "Adds to stock",
    adds: true,
    reasons: [
      { reason: "received", label: "Received" },
      { reason: "returned", label: "Returned by a reseller" },
    ],
  },
  {
    label: "Takes from stock",
    adds: false,
    reasons: [
      { reason: "damaged", label: "Damaged" },
      { reason: "spoiled", label: "Spoiled" },
      { reason: "lost", label: "Lost" },
      { reason: "own_use", label: "Used by the business" },
    ],
  },
];

/** The reasons a variant's stock may be adjusted for: with lots on, goods in name a lot in a form of their own. */
export function adjustReasons({ lotsTracked }: Pick<ProductStockView, "lotsTracked">): typeof REASONS {
  return lotsTracked ? REASONS.filter(({ adds }) => !adds) : REASONS;
}

export const MAX_NOTE = 200;
export const NOTE_MESSAGE = `Use ${MAX_NOTE} characters or fewer.`;

/** A quantity in the base unit up to 9999999.999, else null. */
export function readAmount(text: string, fractional: boolean): number | null {
  return (fractional ? /^\d{1,7}(\.\d{1,3})?$/ : /^\d{1,7}$/).test(text) ? Number(text) : null;
}

export const amountMessage = (fractional: boolean, least: "0" | "1" | "0.001") =>
  fractional ? `Enter a number from ${least} to 9999999.999, with up to 3 decimals.` : `Enter a whole number from ${least} to 9999999.`;

export const field = (data: FormData, name: string) => String(data.get(name) ?? "").trim();

export function readNote(data: FormData): { note?: string; error?: string } {
  const note = field(data, "note");
  if (note.length > MAX_NOTE) return { error: NOTE_MESSAGE };
  return note ? { note } : {};
}

export function readAdjustForm(data: FormData, stock: Pick<ProductStockView, "fractional" | "lotsTracked">): Read<Unkeyed<StockAdjustmentInput>> {
  const { fractional } = stock;
  const reason = adjustReasons(stock).flatMap(({ reasons }) => reasons).find((each) => each.reason === field(data, "reason"))?.reason;
  const quantity = readAmount(field(data, "quantity"), fractional);
  const { note, error } = readNote(data);
  if (reason && quantity && !error) return { ok: true, input: { reason, quantity, note } };
  const errors: StockErrors = {};
  if (!reason) errors.reason = "Choose a reason.";
  if (!quantity) errors.quantity = amountMessage(fractional, fractional ? "0.001" : "1");
  if (error) errors.note = error;
  return { ok: false, errors };
}

/**
 * The row a dialog was opened on, as the stock it goes by has it now: a variant has one at each
 * branch. An API release before branches names none and has one of a variant.
 */
export const rowIn = ({ variants }: ProductStockView, row: StockRowView): StockRowView =>
  variants.find(({ id, branchId }) => id === row.id && (branchId === row.branchId || branchId === undefined || row.branchId === undefined)) ?? row;

/** The branch of the row a dialog shows, which its save names: none from an API release before branches. */
export const atBranch = (stock: ProductStockView, row: StockRowView): Pick<StockRowView, "branchId"> => ({ branchId: rowIn(stock, row).branchId });

/** A count goes with the figure the dialog shows as on hand. */
export function readCountForm(data: FormData, stock: ProductStockView, row: StockRowView): Read<Unkeyed<StockCountInput>> {
  return readCounted(data, stock.fractional, rowIn(stock, row).onHand);
}

/** A count with the figure that was shown for what is counted. */
export function readCounted(data: FormData, fractional: boolean, expectedOnHand: number): Read<Unkeyed<StockCountInput>> {
  const counted = readAmount(field(data, "counted"), fractional);
  const { note, error } = readNote(data);
  if (counted !== null && !error) return { ok: true, input: { counted, expectedOnHand, note } };
  const errors: StockErrors = {};
  if (counted === null) errors.counted = amountMessage(fractional, "0");
  if (error) errors.note = error;
  return { ok: false, errors };
}

/** What the count of a row is called in the form that starts tracking. */
export const countedField = (row: Pick<StockRowView, "id" | "branchId">): string => `counted-${stockRowKey(row)}`;

/** A count of every row, each with the figure the dialog shows as promised. */
export function readOpeningForm(data: FormData, stock: ProductStockView): Read<StockStartInput> {
  const errors: StockErrors = {};
  const counts = stock.variants.map((variant) => {
    const counted = readAmount(field(data, countedField(variant)), stock.fractional);
    if (counted === null) errors[countedField(variant)] = amountMessage(stock.fractional, "0");
    return { variantId: variant.id, branchId: variant.branchId, counted: counted ?? 0, expectedCommitted: variant.committed };
  });
  return Object.keys(errors).length ? { ok: false, errors } : { ok: true, input: { counts } };
}

/** "20 promised, so 5 available", from what is typed so far. */
export function openingFigures({ committed }: Pick<StockRowView, "committed">, typed: string, fractional: boolean): string {
  const counted = readAmount(typed.trim(), fractional);
  if (counted === null) return `${committed} promised`;
  // Three decimals: 0.3 less 0.1 is not 0.2 in binary.
  const available = Math.round((counted - committed) * 1000) / 1000;
  return `${committed} promised, so ${available < 0 ? `short by ${-available}` : `${available} available`}`;
}

/** Nothing typed clears the point. */
export function readReorderForm(data: FormData, { fractional }: Pick<ProductStockView, "fractional">): Read<ReorderPointInput> {
  const text = field(data, "reorderPoint");
  const reorderPoint = text === "" ? null : readAmount(text, fractional);
  if (reorderPoint === null && text !== "") return { ok: false, errors: { reorderPoint: amountMessage(fractional, "0") } };
  return { ok: true, input: { reorderPoint } };
}

/** The key of a dialog's saves. */
export interface SaveKey {
  current: () => string;
  settled: () => void;
  /** A press under this key had no answer, so it may have been saved. */
  unanswered: () => void;
  mayBeSaved: () => boolean;
}

/**
 * One key for every press until it is known what it saved: by a success that says so, or a 409 once
 * the dialog shows the figures now. Then a new one. No other answer does, a 422 included: the API
 * reads the body before the key, and an earlier press under it may have been saved. The next press
 * sends the same key and is not a second save.
 */
export function saveKey(newKey: () => string): SaveKey {
  let key: string | null = null;
  let maybe = false;
  return {
    current: () => (key ??= newKey()),
    settled: () => {
      key = null;
      maybe = false;
    },
    unanswered: () => {
      maybe = true;
    },
    mayBeSaved: () => maybe,
  };
}

/** The stock of a product at a branch, a closed one too, or at every open one. */
export const stockOf = (api: Pick<Verbs, "get">, productId: number, branchId?: number): Promise<ProductStockView> =>
  api.get<ProductStockView>(listPath(`/products/${productId}/stock`, { branchId }));

export function saveAdjustment(api: StockApi, key: SaveKey, stock: ProductStockView, row: StockRowView, input: Unkeyed<StockAdjustmentInput>) {
  return saveMovement<StockChangeView, ProductStockView>(api, key, stock, `/stock/${row.id}/adjustments`, { ...input, ...atBranch(stock, row) }, ofVariant(api, stock, row));
}

export function saveCount(api: StockApi, key: SaveKey, stock: ProductStockView, row: StockRowView, input: Unkeyed<StockCountInput>) {
  return saveMovement<StockChangeView, ProductStockView>(api, key, stock, `/stock/${row.id}/counts`, { ...input, ...atBranch(stock, row) }, ofVariant(api, stock, row));
}

/** Sends a movement under the dialog's key, which ends once it is known what it saved. */
export async function saveMovement<T extends { level: StockRowView }, S extends ProductStockView>(
  api: StockApi,
  key: SaveKey,
  shown: S,
  path: string,
  input: object,
  conflict: Conflict<S>,
): Promise<StockSave<T, S>> {
  const send = async () => {
    const change = await api.post<T>(path, { ...input, idempotencyKey: key.current() });
    // A body that was cut off is read as {}. The next press gets the whole answer, under the same key.
    if (!change.level) throw new Error("The answer does not hold the level");
    return change;
  };
  const outcome = await save(shown, send, conflict);
  if (outcome.kind !== "refused") key.settled();
  return outcome;
}

export function saveReorderPoint(api: StockApi, stock: ProductStockView, row: StockRowView, input: ReorderPointInput): Promise<StockSave<StockRowView>> {
  return save(stock, () => api.put<StockRowView>(`/stock/${row.id}/reorder-point`, { ...input, ...atBranch(stock, row) }), ofVariant(api, stock, row));
}

export function startTracking(api: StockApi, stock: ProductStockView, input: StockStartInput, branches: BranchView[] = []): Promise<StockSave<ProductStockView>> {
  const rows = ({ variants }: ProductStockView) => variants.map(stockRowKey).join();
  const promised = (now: ProductStockView) => now.variants.map((variant) => `${atBranchText(stockName(variant), branches, variant)} ${variant.committed}`).join(", ");
  return save(stock, () => api.post<ProductStockView>(`/products/${stock.productId}/stock-tracking/start`, input), {
    again: () => stockOf(api, stock.productId),
    over: (now) => (now.tracked ? `${now.productName} is already tracked.` : null),
    // With other rows to count than before, the refusal's own sentence says what changed.
    moved: (now) => (rows(now) !== rows(stock) || promised(now) === promised(stock) ? null : `Orders changed while you were counting. Promised now: ${promised(now)}. Check before saving again.`),
  });
}

export function stopTracking(api: StockApi, stock: ProductStockView): Promise<StockSave<ProductStockView>> {
  return save(stock, () => api.post<ProductStockView>(`/products/${stock.productId}/stock-tracking/stop`), {
    again: () => stockOf(api, stock.productId),
    over: notTracked,
    moved: () => null,
  });
}

export const notTracked = ({ tracked, productName }: ProductStockView): string | null => (tracked ? null : `${productName} is no longer tracked.`);

/** A dialog on one variant goes by what is on hand of it. */
const ofVariant = (api: StockApi, shown: ProductStockView, row: StockRowView): Conflict<ProductStockView> => ({
  again: () => stockOf(api, shown.productId),
  over: notTracked,
  moved: (now) => onHandNow(shown, now, row),
});

/** What a variant has on hand now, when that is not what the dialog showed. */
export function onHandNow(shown: ProductStockView, now: ProductStockView, row: StockRowView): string | null {
  const onHand = rowIn(now, row).onHand;
  if (onHand === rowIn(shown, row).onHand) return null;
  return overtaken(`On hand is now ${onHand}`);
}

/** A figure that moved, and why a save may have been overtaken by it. */
export const overtaken = (figure: string): string => `${figure}. It changed since you opened this, or an earlier save went through: check before saving again.`;

/** Sends a save of a dialog on stock. */
export async function save<T, S extends ProductStockView>(shown: S, send: () => Promise<T>, conflict: Conflict<S>): Promise<StockSave<T, S>> {
  const outcome = await sendSave(send, conflict);
  switch (outcome.kind) {
    case "failed":
      return { kind: "refused", errors: refusal(outcome.error, shown) };
    case "changed":
      return { kind: "changed", stock: outcome.now, message: outcome.message };
    case "over":
      return { kind: "over", message: outcome.message };
    case "saved":
      return outcome;
  }
}

const UNDER_THEIR_FIELD = ["reason", "quantity", "counted", "code", "expiresOn", "note", "reorderPoint"];

/** What a refusal shows: nothing for a 401, already on its way to sign-in. */
function refusal(error: unknown, { variants }: ProductStockView): StockErrors {
  if (hasStatus(error, 404)) return { form: "This product or variant no longer exists." };
  const fields = fieldErrors(error);
  if (!fields) {
    const form = unexpectedFailure(error);
    return form ? { form } : {};
  }
  const errors: StockErrors = {};
  for (const [name, message] of Object.entries(fields)) {
    const counted = variants[Number(/^counts\[(\d+)\]\.counted$/.exec(name)?.[1])];
    if (counted) errors[countedField(counted)] = message;
    else if (UNDER_THEIR_FIELD.includes(name)) errors[name] = message;
    else if (name === "counts") errors.form = `${message}. Its variants changed: close this and start again.`;
    else errors.form ??= message;
  }
  return errors;
}
