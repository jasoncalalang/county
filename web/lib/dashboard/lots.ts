import type { BranchView, LotDetailView, LotView, OrderLotView, ProductView, StockMovementView, StockRowView, TracedLotView } from "../api-types";
import { formatDate } from "../format";
import { branchLabel } from "./branches";
import { hasStatus } from "./errors";
import { stockActions, stockName, stockPath } from "./stock";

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
export const receivePath = (row: Pick<StockRowView, "id" | "productId" | "branchId" | "lotsTracked">, branches: BranchView[] = []): string | null =>
  row.lotsTracked ? stockPath(row, branches) : null;

/** Where else goods of a lot's code and date are or were, each with its page: "Cebu, 4 Pack". */
export function alsoAt(lot: Pick<TracedLotView, "alsoAt" | "unitName">, branches: BranchView[]): { lotId: number; text: string }[] {
  return (lot.alsoAt ?? []).map(({ lotId, branchId, onHand }) => ({
    lotId,
    // OTHER_BRANCH with a capital: the name starts the line here.
    text: `${branchLabel(branches, { branchId }) ?? "Another branch"}, ${onHand > 0 ? `${onHand} ${lot.unitName}` : "none left"}`,
  }));
}

/** The days ahead that the expiring list may look. */
export const EXPIRING_DAYS = [7, 30, 60, 90];
const USUAL_DAYS = 30;

/** The days the address asks for; anything the page does not offer is the usual ones. */
export const expiringDays = (text: string | null): number => EXPIRING_DAYS.find((days) => String(days) === text) ?? USUAL_DAYS;

export const expiringPath = (days: number): string => (days === USUAL_DAYS ? "/stock/expiring" : `/stock/expiring?days=${days}`);

/** What is expired, and then what will be, without a part that has nothing in it. */
export function expiringGroups(lots: LotDetailView[]): { title: string; lots: LotDetailView[] }[] {
  return [
    { title: "Expired", lots: lots.filter(({ expired }) => expired) },
    { title: "Expires soon", lots: lots.filter(({ expired }) => !expired) },
  ].filter((group) => group.lots.length > 0);
}

/** That a list is only the first of all there is, or null. */
export const shownOf = (shown: number, count: number, what: string): string | null => (count > shown ? `The first ${shown} of ${count} ${what}.` : null);

/** What the expiring list says of an API release that has none; any other failure is said elsewhere. */
export const expiringFailure = (error: unknown): string | null => (hasStatus(error, 404) ? "The expiring list is not available yet. Try again in a few minutes." : null);

/** Whether the API is of a release before the expiring list: it has no sort, no page of a lot and no correction either. */
export const beforeExpiry = ({ expired }: Pick<StockRowView, "expired">): boolean => expired === undefined;

/** Whether there is anything to sort into a lot. */
export const maySort = (row: Pick<StockRowView, "lotsTracked" | "withoutLot" | "expired">): boolean =>
  Boolean(row.lotsTracked) && !beforeExpiry(row) && (row.withoutLot ?? 0) > 0;

/** A lot's own page. */
export const lotPage = (id: number): string => `/stock/lots/${id}`;

/** The same from a variant's row, or null when the API has none. */
export const lotPath = (row: Pick<StockRowView, "expired">, { id }: Pick<LotView, "id">): string | null => (beforeExpiry(row) ? null : lotPage(id));

/** What an order was delivered from: "5 Pack" of a variant, from a lot or from the goods in none. Nothing when none of it was of a lot. */
export function orderLots(lots: OrderLotView[]): { name: string; lot: string; lotId: number | null; quantity: string }[] {
  if (lots.every(({ lotId }) => lotId === null)) return [];
  return lots.map((each) => ({
    name: stockName(each),
    lot: movedLot({ lotId: each.lotId, lotCode: each.code, lotExpiresOn: each.expiresOn }) ?? "Without a lot",
    lotId: each.lotId,
    quantity: `${each.quantity} ${each.unitName}`,
  }));
}
