import type {
  LotChangeView,
  LotCorrectionInput,
  LotCountInput,
  LotReceiptInput,
  LotSortInput,
  LotsView,
  LotView,
  ProductStockView,
  StockAdjustmentInput,
  StockRowView,
} from "../api-types";
import { manilaDate } from "../format";
import type { Verbs } from "./api";
import type { Conflict } from "./conflicts";
import { calendarDay, yearsAfter } from "./dates";
import { beforeExpiry } from "./lots";
import { listPath } from "./paging";
import {
  amountMessage,
  atBranch,
  field,
  notTracked,
  onHandNow,
  overtaken,
  readAdjustForm,
  readAmount,
  readCounted,
  readNote,
  REASONS,
  rowIn,
  save,
  saveMovement,
  stockOf,
  type Read,
  type SaveKey,
  type StockErrors,
  type StockSave,
} from "./stock-forms";

// The forms that change the lots of a variant (plan PI12): what each reads and sends, and what a
// conflict does to its dialog.

type Unkeyed<T> = Omit<T, "idempotencyKey">;
type StockApi = Pick<Verbs, "get" | "post" | "put">;

/** What a dialog on one lot shows: its product's stock and the lot. */
export type LotStock = ProductStockView & { lot: LotView };

export const RECEIVE_REASONS = REASONS.filter(({ adds }) => adds).flatMap(({ reasons }) => reasons);

const MAX_CODE = 40;
const EARLIEST = "2000-01-01";
const YEARS_AHEAD = 10;

/** What is wrong with the date off a pack, by the day in Manila. One that has passed is taken. */
function dateError(typed: string, unfinished: boolean, now: Date): string | null {
  if (unfinished) return "Enter the whole date, or clear it.";
  if (!typed) return null;
  if (!calendarDay(typed)) return "Enter a date such as 2027-02-20.";
  return typed < EARLIEST || typed > yearsAfter(manilaDate(now), YEARS_AHEAD) ? "Check the year." : null;
}

/** What a field of a lot is called: with the line it is of, in a form that has several. */
export const lotField = (name: "code" | "expiresOn", line?: number): string => (line === undefined ? name : `${name}-${line}`);

/** What names a lot: a code, a date or both. A browser reads a date typed in part as no date: `unfinishedDate` says that it is one. */
export function readCorrectForm(data: FormData, now: Date, unfinishedDate = false, line?: number): Read<LotCorrectionInput> {
  const code = field(data, lotField("code", line));
  const expiresOn = field(data, lotField("expiresOn", line));
  const errors: StockErrors = {};
  if (code.length > MAX_CODE) errors.code = `Use ${MAX_CODE} characters or fewer.`;
  const wrong = dateError(expiresOn, unfinishedDate, now);
  if (wrong) errors.expiresOn = wrong;
  else if (!code && !expiresOn) errors.code = "Give a lot code or an expiry date.";
  return Object.keys(errors).length ? { ok: false, errors } : { ok: true, input: { code: code || undefined, expiresOn: expiresOn || undefined } };
}

/** How much goes into which lot. */
function readIntoLot(data: FormData, fractional: boolean, now: Date, unfinishedDate: boolean): Read<Unkeyed<LotSortInput>> {
  const quantity = readAmount(field(data, "quantity"), fractional);
  const lot = readCorrectForm(data, now, unfinishedDate);
  const { note, error } = readNote(data);
  if (quantity && lot.ok && !error) return { ok: true, input: { quantity, ...lot.input, note } };
  const errors: StockErrors = lot.ok ? {} : lot.errors;
  if (!quantity) errors.quantity = amountMessage(fractional, fractional ? "0.001" : "1");
  if (error) errors.note = error;
  return { ok: false, errors };
}

export function readReceiveForm(data: FormData, { fractional }: ProductStockView, now: Date, unfinishedDate = false): Read<Unkeyed<LotReceiptInput>> {
  const reason = RECEIVE_REASONS.find((each) => each.reason === field(data, "reason"))?.reason;
  const goods = readIntoLot(data, fractional, now, unfinishedDate);
  if (reason && goods.ok) return { ok: true, input: { reason, ...goods.input } };
  return { ok: false, errors: { ...(!reason && { reason: "Choose a reason." }), ...(!goods.ok && goods.errors) } };
}

export const readSortForm = (data: FormData, { fractional }: ProductStockView, now: Date, unfinishedDate = false): Read<Unkeyed<LotSortInput>> =>
  readIntoLot(data, fractional, now, unfinishedDate);

/** What is said under a date as it is typed: goods found expired are recorded, and then written off. */
export function expiryHint(typed: string, now: Date): string | null {
  return calendarDay(typed) && typed < manilaDate(now) ? "This date has passed." : null;
}

export const readRemovalForm = (data: FormData, shown: LotStock): Read<Unkeyed<StockAdjustmentInput>> => readAdjustForm(data, { ...shown, lotsTracked: true });

export const readLotCountForm = (data: FormData, { fractional, lot }: LotStock): Read<Unkeyed<LotCountInput>> => readCounted(data, fractional, lot.onHand);

export const lotsOf = (api: Pick<Verbs, "get">, variantId: number, branchId?: number): Promise<LotsView> => api.get<LotsView>(listPath(`/stock/${variantId}/lots`, { branchId }));

export function saveReceipt(api: StockApi, key: SaveKey, stock: ProductStockView, row: StockRowView, input: Unkeyed<LotReceiptInput>): Promise<StockSave<LotChangeView>> {
  return saveMovement(api, key, stock, `/stock/${row.id}/lots`, { ...input, ...atBranch(stock, row) }, {
    again: () => stockOf(api, stock.productId),
    over: notByLot,
    moved: (now) => onHandNow(stock, now, row),
  });
}

export function saveRemoval(api: StockApi, key: SaveKey, shown: LotStock, input: Unkeyed<StockAdjustmentInput>): Promise<StockSave<LotChangeView, LotStock>> {
  return saveMovement(api, key, shown, `/lots/${shown.lot.id}/removals`, input, ofLot(api, shown));
}

export function saveLotCount(api: StockApi, key: SaveKey, shown: LotStock, input: Unkeyed<LotCountInput>): Promise<StockSave<LotChangeView, LotStock>> {
  return saveMovement(api, key, shown, `/lots/${shown.lot.id}/counts`, input, ofLot(api, shown));
}

export function saveSort(api: StockApi, key: SaveKey, stock: ProductStockView, row: StockRowView, input: Unkeyed<LotSortInput>): Promise<StockSave<LotChangeView>> {
  const left = (of: ProductStockView) => rowIn(of, row).withoutLot;
  return saveMovement(api, key, stock, `/stock/${row.id}/sorts`, { ...input, ...atBranch(stock, row) }, {
    again: () => stockOf(api, stock.productId),
    over: notByLot,
    moved: (now) => (left(now) === left(stock) ? null : overtaken(`Without a lot is now ${left(now)}`)),
  });
}

/** It may be done whatever is still tracked and moves nothing, so a conflict is always another lot in its way. */
export function saveCorrection(api: StockApi, shown: LotStock, input: LotCorrectionInput): Promise<StockSave<LotView, LotStock>> {
  return save(shown, () => api.put<LotView>(`/lots/${shown.lot.id}`, input), {
    again: async () => shown,
    over: () => null,
    moved: () => null,
  });
}

/** What the dialog that turns lots off says before it does. */
export function stopLotsNotes({ variants, unitName }: ProductStockView): string[] {
  if (variants.some(beforeExpiry)) return ["Its lots have to be empty first. They stay in its history, and goods then come in without a lot."];
  // Three decimals: 0.1 and 0.2 are not 0.3 in binary.
  const expired = Math.round(variants.reduce((sum, variant) => sum + (variant.expired ?? 0), 0) * 1000) / 1000;
  return [
    "What is in its lots is then without a lot, and goods come in without one. The lots stay in its history.",
    ...(expired > 0 ? [`${expired} expired ${unitName} will count as available again. Write them off first if they must not be sold.`] : []),
  ];
}

export function startLots(api: StockApi, stock: ProductStockView): Promise<StockSave<ProductStockView>> {
  return save(stock, () => api.post<ProductStockView>(`/products/${stock.productId}/lot-tracking/start`), {
    again: () => stockOf(api, stock.productId),
    over: (now) => notTracked(now) ?? (now.lotsTracked ? `${now.productName} is already tracked by lot.` : null),
    moved: () => null,
  });
}

/** It may be done while the stock is not tracked, so only the lots end the dialog. */
export function stopLots(api: StockApi, stock: ProductStockView): Promise<StockSave<ProductStockView>> {
  return save(stock, () => api.post<ProductStockView>(`/products/${stock.productId}/lot-tracking/stop`), {
    again: () => stockOf(api, stock.productId),
    over: lotsOff,
    moved: () => null,
  });
}

const lotsOff = ({ lotsTracked, productName }: ProductStockView): string | null => (lotsTracked ? null : `${productName} is no longer tracked by lot.`);

const notByLot = (now: ProductStockView): string | null => notTracked(now) ?? lotsOff(now);

/** A dialog on one lot goes by what the lot holds. The list has only lots with stock: one that left it holds 0. */
const ofLot = (api: StockApi, shown: LotStock): Conflict<LotStock> => ({
  again: async () => {
    const [stock, { items }] = await Promise.all([stockOf(api, shown.productId), lotsOf(api, shown.lot.variantId, shown.lot.branchId)]);
    return { ...stock, lot: items.find(({ id }) => id === shown.lot.id) ?? { ...shown.lot, onHand: 0 } };
  },
  over: notByLot,
  moved: ({ lot }) => (lot.onHand === shown.lot.onHand ? null : overtaken(`This lot now holds ${lot.onHand}`)),
});
