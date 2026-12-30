import type { LotDetailView, LotView, OrderLotView, ProductView, StockMovementView, StockRowView } from "../api-types";
import { formatDate } from "../format";
import { stockActions, stockPath } from "./stock";

// What the screens say of the lots of a variant (plan PI12). The forms that change them are in
// lot-forms.ts. Whether a lot is expired is the API's word: nothing here reads a clock.

/** "A1, expires 14 Feb 2027": the code off the pack, the last day, or the one it has. */
export function lotName({ code, expiresOn }: Pick<LotView, "code" | "expiresOn">): string {
  if (expiresOn === null) return `${code}, no expiry date`;
  return code ? `${code}, expires ${formatDate(expiresOn)}` : `Expires ${formatDate(expiresOn)}`;
}

/** Whether it is expired or how long it is good, or null for a lot with no date. */
export function lotMark({ expired, daysLeft }: Pick<LotView, "expired" | "daysLeft">): string | null {
  if (expired) return "Expired";
  if (daysLeft === null) return null;
  return daysLeft === 0 ? "Expires today" : `Expires in ${daysLeft} ${daysLeft === 1 ? "day" : "days"}`;
}

/** What of a variant is in no lot, once its product's lots are on. */
export function withoutLot({ lotsTracked, withoutLot: left }: Pick<StockRowView, "lotsTracked" | "withoutLot">): string | null {
  if (!lotsTracked || left === undefined) return null;
  return left < 0 ? `${-left} short without a lot: count each lot, then all of it` : `${left} without a lot`;
}

/** The lot a movement was of, or null for the goods in none. */
export function movedLot({ lotId, lotCode, lotExpiresOn }: Pick<StockMovementView, "lotId" | "lotCode" | "lotExpiresOn">): string | null {
  return lotId ? lotName({ code: lotCode ?? "", expiresOn: lotExpiresOn ?? null }) : null;
}

/** What the owner does with a product's lots; nothing for staff, for an untracked product and for an API release before lots. */
export function lotControl({ stockTracked, lotsTracked }: Pick<ProductView, "stockTracked" | "lotsTracked">, owner: boolean): string | null {
  if (!owner || lotsTracked === undefined) return null;
  if (lotsTracked) return "Stop lot tracking";
  return stockTracked ? "Track lots" : null;
}

/** What a member may do to a variant's stock. With lots on, goods come in into a lot, and only what is in none is adjusted. */
export function rowActions({ lotsTracked }: Pick<StockRowView, "lotsTracked">, owner: boolean): ReturnType<typeof stockActions> {
  const actions = stockActions(owner);
  return lotsTracked ? actions.map((each) => (each.action === "adjust" ? { ...each, label: "Removed without a lot" } : each)) : actions;
}

/** Where a variant tracked by lot receives: on its own page, beside its lots. Null for any other. */
export const receivePath = (row: Pick<StockRowView, "id" | "productId" | "lotsTracked">): string | null => (row.lotsTracked ? stockPath(row) : null);

/** The days ahead that the expiring list may look. */
export const EXPIRING_DAYS = [7, 30, 60, 90];

export function expiringDays(text: string | null): number {
  throw new Error(`Not built: ${text}`);
}

export function expiringPath(days: number): string {
  throw new Error(`Not built: ${days}`);
}

export function expiringGroups(lots: LotDetailView[]): { title: string; lots: LotDetailView[] }[] {
  throw new Error(`Not built: ${lots.length}`);
}

export function shownOf(shown: number, count: number, what: string): string | null {
  throw new Error(`Not built: ${shown} ${count} ${what}`);
}

export function expiringFailure(error: unknown): string | null {
  throw new Error(`Not built: ${error}`);
}

export function beforeExpiry({ expired }: Pick<StockRowView, "expired">): boolean {
  throw new Error(`Not built: ${expired}`);
}

export function maySort({ expired }: Pick<StockRowView, "lotsTracked" | "withoutLot" | "expired">): boolean {
  throw new Error(`Not built: ${expired}`);
}

export function lotPath({ expired }: Pick<StockRowView, "expired">, { id }: Pick<LotView, "id">): string | null {
  throw new Error(`Not built: ${expired} ${id}`);
}

export function orderLots(lots: OrderLotView[]): { name: string; lot: string; lotId: number | null; quantity: string }[] {
  throw new Error(`Not built: ${lots.length}`);
}
