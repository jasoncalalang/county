import type { ProductView, StockMovementView, StockRowView } from "../api-types";

// What the Stock screens and the Products screen say of stock on hand (plan PI11). The forms
// that change it are in stock-forms.ts.

export type StockAction = "adjust" | "count" | "reorder";

/** One line of a variant's history. */
export interface HistoryLine {
  what: string;
  /** "+10", "-27" or "0". */
  change: string;
  who: string;
}

const unwritten = (): never => {
  throw new Error("Not written yet");
};

export const stockName: (row: Pick<StockRowView, "productName" | "variantLabel">) => string = unwritten;
export const stockFigures: (row: Pick<StockRowView, "onHand" | "committed" | "available">) => string = unwritten;
export const lowMark: (row: Pick<StockRowView, "low" | "reorderPoint">) => string | null = unwritten;
export const stockActions: (owner: boolean) => { action: StockAction; label: string }[] = unwritten;
export const trackingControl: (product: Pick<ProductView, "stockTracked">, owner: boolean) => string | null = unwritten;
export const newVariantNote: (product: Pick<ProductView, "stockTracked">) => string | null = unwritten;
export const beforeStock: (error: unknown) => boolean = unwritten;
export const historyLine: (movement: Pick<StockMovementView, "reason" | "change" | "actorName" | "actorRole">) => HistoryLine = unwritten;
export const stockPath: (row: Pick<StockRowView, "id" | "productId">) => string = unwritten;
export const idIn: (text: string | null | undefined) => number | null = unwritten;
