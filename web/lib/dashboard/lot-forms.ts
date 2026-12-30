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
} from "../api-types";
import { manilaDate } from "../format";
import type { Verbs } from "./api";
import { calendarDay, yearsAfter } from "./dates";
import {
  amountMessage,
  field,
  notTracked,
  onHandNow,
  overtaken,
  readAdjustForm,
  readAmount,
  readCounted,
  readNote,
  REASONS,
  save,
  saveMovement,
  stockOf,
  type Conflict,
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

/** A browser reads a date typed in part as no date: `unfinishedDate` says that it is one. */
export function readReceiveForm(data: FormData, { fractional }: ProductStockView, now: Date, unfinishedDate = false): Read<Unkeyed<LotReceiptInput>> {
  const reason = RECEIVE_REASONS.find((each) => each.reason === field(data, "reason"))?.reason;
  const quantity = readAmount(field(data, "quantity"), fractional);
  const code = field(data, "code");
  const expiresOn = field(data, "expiresOn");
  const { note, error } = readNote(data);
  const errors: StockErrors = {};
  if (!reason) errors.reason = "Choose a reason.";
  if (!quantity) errors.quantity = amountMessage(fractional, fractional ? "0.001" : "1");
  if (code.length > MAX_CODE) errors.code = `Use ${MAX_CODE} characters or fewer.`;
  const wrong = dateError(expiresOn, unfinishedDate, now);
  if (wrong) errors.expiresOn = wrong;
  else if (!code && !expiresOn) errors.code = "Give a lot code or an expiry date.";
  if (error) errors.note = error;
  if (!reason || !quantity || Object.keys(errors).length) return { ok: false, errors };
  return { ok: true, input: { reason, quantity, code: code || undefined, expiresOn: expiresOn || undefined, note } };
}

export function readSortForm(data: FormData, { productId }: ProductStockView, now: Date, unfinishedDate = false): Read<Unkeyed<LotSortInput>> {
  throw new Error(`Not built: ${productId} ${now} ${unfinishedDate}`);
}

export function readCorrectForm(data: FormData, now: Date, unfinishedDate = false): Read<LotCorrectionInput> {
  throw new Error(`Not built: ${now} ${unfinishedDate}`);
}

/** What is said under a date as it is typed: goods found expired are recorded, and then written off. */
export function expiryHint(typed: string, now: Date): string | null {
  return calendarDay(typed) && typed < manilaDate(now) ? "This date has passed." : null;
}

export const readRemovalForm = (data: FormData, shown: LotStock): Read<Unkeyed<StockAdjustmentInput>> => readAdjustForm(data, { ...shown, lotsTracked: true });

export const readLotCountForm = (data: FormData, { fractional, lot }: LotStock): Read<Unkeyed<LotCountInput>> => readCounted(data, fractional, lot.onHand);

export const lotsOf = (api: Pick<Verbs, "get">, variantId: number): Promise<LotsView> => api.get<LotsView>(`/stock/${variantId}/lots`);

export function saveReceipt(api: StockApi, key: SaveKey, stock: ProductStockView, variantId: number, input: Unkeyed<LotReceiptInput>): Promise<StockSave<LotChangeView>> {
  return saveMovement(api, key, stock, `/stock/${variantId}/lots`, input, {
    again: () => stockOf(api, stock.productId),
    over: notByLot,
    moved: (now) => onHandNow(stock, now, variantId),
  });
}

export function saveRemoval(api: StockApi, key: SaveKey, shown: LotStock, input: Unkeyed<StockAdjustmentInput>): Promise<StockSave<LotChangeView, LotStock>> {
  return saveMovement(api, key, shown, `/lots/${shown.lot.id}/removals`, input, ofLot(api, shown));
}

export function saveLotCount(api: StockApi, key: SaveKey, shown: LotStock, input: Unkeyed<LotCountInput>): Promise<StockSave<LotChangeView, LotStock>> {
  return saveMovement(api, key, shown, `/lots/${shown.lot.id}/counts`, input, ofLot(api, shown));
}

export function saveSort(api: StockApi, key: SaveKey, stock: ProductStockView, variantId: number, input: Unkeyed<LotSortInput>): Promise<StockSave<LotChangeView>> {
  throw new Error(`Not built: ${variantId} ${input.quantity}`);
}

export function saveCorrection(api: StockApi, shown: LotStock, input: LotCorrectionInput): Promise<StockSave<LotView, LotStock>> {
  throw new Error(`Not built: ${shown.lot.id} ${input.code}`);
}

/** What the dialog that turns lots off says before it does. */
export function stopLotsNotes({ productId }: ProductStockView): string[] {
  throw new Error(`Not built: ${productId}`);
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
    const [stock, { items }] = await Promise.all([stockOf(api, shown.productId), lotsOf(api, shown.lot.variantId)]);
    return { ...stock, lot: items.find(({ id }) => id === shown.lot.id) ?? { ...shown.lot, onHand: 0 } };
  },
  over: notByLot,
  moved: ({ lot }) => (lot.onHand === shown.lot.onHand ? null : overtaken(`This lot now holds ${lot.onHand}`)),
});
