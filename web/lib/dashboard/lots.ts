import type { LotView, ProductView, StockMovementView, StockRowView } from "../api-types";
import type { StockAction } from "./stock";

// What the screens say of the lots of a variant (plan PI12). The forms that change them are in
// lot-forms.ts.

const unwritten = (): never => {
  throw new Error("Not written yet");
};

export const lotName: (lot: Pick<LotView, "code" | "expiresOn">) => string = unwritten;
export const lotMark: (lot: Pick<LotView, "expired" | "daysLeft">) => string | null = unwritten;
export const withoutLot: (row: Pick<StockRowView, "lotsTracked" | "withoutLot">) => string | null = unwritten;
export const movedLot: (movement: Pick<StockMovementView, "lotId" | "lotCode" | "lotExpiresOn">) => string | null = unwritten;
export const lotControl: (product: Pick<ProductView, "stockTracked" | "lotsTracked">, owner: boolean) => string | null = unwritten;
export const rowActions: (row: Pick<StockRowView, "lotsTracked">, owner: boolean) => { action: StockAction; label: string }[] = unwritten;
export const receivePath: (row: Pick<StockRowView, "id" | "productId" | "lotsTracked">) => string | null = unwritten;
