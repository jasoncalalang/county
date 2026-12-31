import type { BranchView, ProductStockView, ProductView, StockMovementView, StockRowView } from "../api-types";
import { lineName } from "../items";
import { auditActor, DIRECTION_CONTROLS } from "./audit";
import { atBranchText, branchLabel, OTHER_BRANCH, showBranches } from "./branches";
import { hasStatus } from "./errors";
import { listPath } from "./paging";

// What the Stock screens and the Products screen say of stock on hand (plan PI11). The forms
// that change it are in stock-forms.ts.

/** A screen of Stock, and whether the page shown is of it. */
export interface StockTab {
  href: string;
  label: string;
  current: boolean;
}

const TABS: { href: string; label: string; ownerOnly?: boolean; betweenBranches?: boolean; under: RegExp }[] = [
  { href: "/stock", label: "On hand", under: /^\/stock$/ },
  { href: "/stock/expiring", label: "Expiring", under: /^\/stock\/expiring(\/|$)/ },
  { href: "/stock/receiving", label: "Receiving", under: /^\/stock\/receiving$/ },
  { href: "/stock/transfers", label: "Transfers", betweenBranches: true, under: /^\/stock\/transfers$/ },
  { href: "/stock/purchase-orders", label: "Purchase orders", ownerOnly: true, under: /^\/stock\/(purchase-orders|suppliers)(\/|$)/ },
];

/** The screens a member has, and which of them the page at this address is under: none of transfers while there is one branch. */
export function stockTabs(owner: boolean, pathname: string, branches: BranchView[] = []): StockTab[] {
  const shown = TABS.filter(({ ownerOnly, betweenBranches }) => (owner || !ownerOnly) && (showBranches(branches) || !betweenBranches));
  return shown.map(({ href, label, under }) => ({ href, label, current: under.test(pathname) }));
}

export const stockName = ({ productName, variantLabel }: Pick<StockRowView, "productName" | "variantLabel">): string => lineName(productName, variantLabel);

/** "12 on hand, 5 promised, 7 available", or how much short of what is promised; with what is expired and what is on order, if any is. */
export function stockFigures({ onHand, expired, committed, available, onOrder }: Pick<StockRowView, "onHand" | "expired" | "committed" | "available" | "onOrder">): string {
  const left = available < 0 ? `short by ${-available}` : `${available} available`;
  return `${onHand} on hand, ${expired ? `${expired} expired, ` : ""}${committed} promised, ${left}${onOrder ? `, ${onOrder} on order` : ""}`;
}

/** The mark of a variant to order again, or null. */
export function lowMark({ low, reorderPoint }: Pick<StockRowView, "low" | "reorderPoint">): string | null {
  return low ? `Low: order again at ${reorderPoint}` : null;
}

export type StockAction = "adjust" | "count" | "reorder";

/** What a member may do to a variant's stock; the reorder point is the owner's. */
export function stockActions(owner: boolean): { action: StockAction; label: string }[] {
  return [
    { action: "adjust", label: "Received or removed" },
    { action: "count", label: "Count" },
    ...(owner ? [{ action: "reorder" as const, label: "Reorder point" }] : []),
  ];
}

/**
 * What the owner does with a product's tracking; nothing for staff and for an API release before
 * stock on hand. Its lots are stopped first: their control, in lots.ts, stands in its place.
 */
export function trackingControl({ stockTracked, lotsTracked }: Pick<ProductView, "stockTracked" | "lotsTracked">, owner: boolean): string | null {
  if (!owner || stockTracked === undefined) return null;
  if (!stockTracked) return "Track stock";
  return lotsTracked ? null : "Stop tracking";
}

/** What the dialog that starts to track a product says before its counts. */
export function openingNote({ unitName }: Pick<ProductStockView, "unitName">): string {
  return `Count what you have, in ${unitName}. Count what open orders hold too, but nothing that has left. From then on, orders above what is available are refused.`;
}

/** What adding a variant to a tracked product leaves to do. */
export function newVariantNote({ stockTracked, lotsTracked }: Pick<ProductView, "stockTracked" | "lotsTracked">): string | null {
  if (!stockTracked) return null;
  return lotsTracked
    ? "This product is tracked by lot: receive the new variant into a lot on Stock before resellers can order it."
    : "This product is tracked: count the new variant on Stock before resellers can order it.";
}

/** What tells two rows of stock apart: a variant has one at each branch. */
export const stockRowKey = ({ id, branchId }: Pick<StockRowView, "id" | "branchId">): string => (branchId === undefined ? String(id) : `${id}-${branchId}`);

/** Whether the server is of a release before stock on hand, which has no list of it. */
export const beforeStock = (error: unknown): boolean => hasStatus(error, 404);

const MOVED: Record<string, string> = {
  opening: "First count",
  count: "Counted",
  received: "Received",
  returned: "Returned",
  damaged: "Damaged",
  spoiled: "Spoiled",
  lost: "Lost",
  own_use: "Used by the business",
  delivered: "Delivered",
  produced: "Made",
  used: "Used to make",
};

/** Which way a transfer went, before the name of the other branch. */
const WAYS: Record<string, string> = { transfer_out: "Moved to", transfer_in: "Moved from" };

/**
 * What moved the stock. Goods between a lot and none are two movements: the one that names the lot
 * says which way they went, and the other is the same goods from the other side.
 */
function moved({ reason, change, lotId, supplierName, purchaseOrderNumber, otherBranchId }: Pick<StockMovementView, "reason" | "change" | "lotId" | "supplierName" | "purchaseOrderNumber" | "otherBranchId">, branches: BranchView[]): string {
  if (Object.hasOwn(WAYS, reason)) return `${WAYS[reason]} ${branchLabel(branches, { branchId: otherBranchId }) ?? OTHER_BRANCH}`;
  if (supplierName && purchaseOrderNumber) return `Received from ${supplierName.replace(DIRECTION_CONTROLS, "")}, purchase order ${purchaseOrderNumber}`;
  if (reason === "lotted") {
    if (!lotId) return "Moved between lots and no lot";
    return change < 0 ? "Taken out of the lot" : "Sorted into a lot";
  }
  return Object.hasOwn(MOVED, reason) ? MOVED[reason] : "Changed";
}

/** What was made at one time, with what went in. */
export const runPath = (id: number): string => `/production-run?made=${id}`;

/** One line of a variant's history. */
export interface HistoryLine {
  what: string;
  /** "to Rosa", of a delivery, or null. */
  to: string | null;
  /** "+10", "-27" or "0". */
  change: string;
  who: string;
  /** The page of the run that made it or used it, or null. */
  run: string | null;
}

/** Who made it is the audit log's rule: the role always, and no name that can pass for the other. */
export function historyLine(movement: Pick<StockMovementView, "reason" | "change" | "lotId" | "resellerName" | "productionRunId" | "purchaseOrderNumber" | "supplierName" | "actorName" | "actorRole" | "otherBranchId">, branches: BranchView[] = []): HistoryLine {
  const { change, resellerName, productionRunId } = movement;
  return {
    what: moved(movement, branches),
    to: resellerName ? `to ${resellerName}` : null,
    change: change > 0 ? `+${change}` : String(change),
    who: auditActor(movement),
    run: productionRunId ? runPath(productionRunId) : null,
  };
}

/** The history of a variant. The product is in the address because only its stock has the variant's figures. */
export function stockPath({ id, productId, branchId }: Pick<StockRowView, "id" | "productId" | "branchId">, branches: BranchView[] = []): string {
  return listPath(`/stock/${id}`, { product: productId, branch: branchLabel(branches, { branchId }) && branchId });
}

/** "Tocino · 250 g at Cebu", or the name alone while there is one branch. */
export const stockTitle = (of: Pick<StockRowView, "productName" | "variantLabel" | "branchId">, branches: BranchView[]): string => atBranchText(stockName(of), branches, of);

/** The row of a variant at the branch its page is of; the only one it has while there is one branch. */
export function variantRow({ variants }: Pick<ProductStockView, "variants">, variantId: number, at: BranchView | null): StockRowView | undefined {
  return variants.find(({ id, branchId }) => id === variantId && (at === null || branchId === at.id));
}

/** An id from the address, or null for anything else there. */
export const idIn = (text: string | null | undefined): number | null => (/^[1-9]\d{0,14}$/.test(text ?? "") ? Number(text) : null);
