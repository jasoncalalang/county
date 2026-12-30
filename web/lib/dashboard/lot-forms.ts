import type {
  AdjustmentReason,
  LotChangeView,
  LotCountInput,
  LotReceiptInput,
  LotView,
  ProductStockView,
  StockAdjustmentInput,
} from "../api-types";
import type { Verbs } from "./api";
import type { Read, SaveKey, StockSave } from "./stock-forms";

// The forms that change the lots of a variant (plan PI12): what each reads and sends, and what a
// conflict does to its dialog.

type Unkeyed<T> = Omit<T, "idempotencyKey">;
type StockApi = Pick<Verbs, "get" | "post" | "put">;

/** What a dialog on one lot shows: its product's stock and the lot. */
export type LotStock = ProductStockView & { lot: LotView };

const unwritten = (): never => {
  throw new Error("Not written yet");
};

export const RECEIVE_REASONS: { reason: AdjustmentReason; label: string }[] = [];
export const readReceiveForm: (data: FormData, stock: ProductStockView, now: Date, unfinishedDate?: boolean) => Read<Unkeyed<LotReceiptInput>> = unwritten;
export const expiryHint: (typed: string, now: Date) => string | null = unwritten;
export const readRemovalForm: (data: FormData, shown: LotStock) => Read<Unkeyed<StockAdjustmentInput>> = unwritten;
export const readLotCountForm: (data: FormData, shown: LotStock) => Read<Unkeyed<LotCountInput>> = unwritten;
export const saveReceipt: (
  api: StockApi,
  key: SaveKey,
  stock: ProductStockView,
  variantId: number,
  input: Unkeyed<LotReceiptInput>,
) => Promise<StockSave<LotChangeView>> = unwritten;
export const saveRemoval: (api: StockApi, key: SaveKey, shown: LotStock, input: Unkeyed<StockAdjustmentInput>) => Promise<StockSave<LotChangeView, LotStock>> = unwritten;
export const saveLotCount: (api: StockApi, key: SaveKey, shown: LotStock, input: Unkeyed<LotCountInput>) => Promise<StockSave<LotChangeView, LotStock>> = unwritten;
export const startLots: (api: StockApi, stock: ProductStockView) => Promise<StockSave<ProductStockView>> = unwritten;
export const stopLots: (api: StockApi, stock: ProductStockView) => Promise<StockSave<ProductStockView>> = unwritten;
