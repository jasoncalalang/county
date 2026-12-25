import type {
  AdjustmentReason,
  ProductStockView,
  ReorderPointInput,
  StockAdjustmentInput,
  StockChangeView,
  StockCountInput,
  StockRowView,
  StockStartInput,
} from "../api-types";
import type { Verbs } from "./api";

// The forms that change stock on hand (plan PI11): what each reads and sends, the key a save keeps
// until it is answered, and what a refusal does to the dialog.

/** Messages by the field they are under, and `form` for the rest. */
export type StockErrors = Partial<Record<string, string>>;
export type Read<T> = { ok: true; input: T } | { ok: false; errors: StockErrors };

/** What a dialog does after a save. */
export type StockSave<T> =
  | { kind: "saved"; result: T }
  | { kind: "refused"; errors: StockErrors }
  /** The figures it was opened with are not the ones now: it shows these, and the next save goes by them. */
  | { kind: "changed"; stock: ProductStockView; message: string }
  /** Tracking was started or stopped meanwhile: there is nothing left to save. */
  | { kind: "over"; message: string };

type Unkeyed<T> = Omit<T, "idempotencyKey">;
type StockApi = Pick<Verbs, "get" | "post" | "put">;

/** The key of a dialog's saves. */
export interface SaveKey {
  current: () => string;
  answered: () => void;
}

const unwritten = (): never => {
  throw new Error("Not written yet");
};

export const REASONS: { label: string; reasons: { reason: AdjustmentReason; label: string }[] }[] = [];
export const readAdjustForm: (data: FormData, stock: Pick<ProductStockView, "fractional">) => Read<Unkeyed<StockAdjustmentInput>> = unwritten;
export const readCountForm: (data: FormData, stock: ProductStockView, variantId: number) => Read<Unkeyed<StockCountInput>> = unwritten;
export const countedField: (variant: Pick<StockRowView, "id">) => string = unwritten;
export const readOpeningForm: (data: FormData, stock: ProductStockView) => Read<StockStartInput> = unwritten;
export const openingFigures: (variant: Pick<StockRowView, "committed">, typed: string, fractional: boolean) => string = unwritten;
export const readReorderForm: (data: FormData, stock: Pick<ProductStockView, "fractional">) => Read<ReorderPointInput> = unwritten;
export const saveKey: (newKey: () => string) => SaveKey = unwritten;
export const saveAdjustment: (api: StockApi, key: SaveKey, stock: ProductStockView, variantId: number, input: Unkeyed<StockAdjustmentInput>) => Promise<StockSave<StockChangeView>> = unwritten;
export const saveCount: (api: StockApi, key: SaveKey, stock: ProductStockView, variantId: number, input: Unkeyed<StockCountInput>) => Promise<StockSave<StockChangeView>> = unwritten;
export const saveReorderPoint: (api: StockApi, stock: ProductStockView, variantId: number, input: ReorderPointInput) => Promise<StockSave<StockRowView>> = unwritten;
export const startTracking: (api: StockApi, stock: ProductStockView, input: StockStartInput) => Promise<StockSave<ProductStockView>> = unwritten;
export const stopTracking: (api: StockApi, stock: ProductStockView) => Promise<StockSave<ProductStockView>> = unwritten;
