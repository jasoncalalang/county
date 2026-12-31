import type { BranchView, PurchaseOrderLineView, PurchaseOrderRowView, PurchaseOrderStatus, PurchaseOrderView } from "../api-types";
import { manilaDate } from "../format";
import { atBranchText } from "./branches";
import { hasStatus } from "./errors";

// What the Purchase orders screens say of one (plan PI14): its figures, its status and what the
// owner may do with it. The form of a draft is in purchase-form.ts.

/** What a line comes to, half up to centavos, as the API rounds it: from integers, so that no float drifts. */
export function lineTotal(cost: number, quantity: number): number {
  const thousandths = BigInt(Math.round(cost * 100)) * BigInt(Math.round(quantity * 1000));
  return Number((thousandths + BigInt(500)) / BigInt(1000)) / 100;
}

/** What the lines come to together. */
export function orderTotal(totals: number[]): number {
  return totals.reduce((centavos, total) => centavos + Math.round(total * 100), 0) / 100;
}

/** "10 Sack of 25 kg = 250 kg", or "10 kg" of what is bought in the product's own unit. */
export function amountText({ quantity, unitName, contains, baseUnitName }: Pick<PurchaseOrderLineView, "quantity" | "unitName" | "contains" | "baseUnitName">): string {
  if (contains === 1 && unitName === baseUnitName) return `${quantity} ${unitName}`;
  // Three decimals: 1.1 times 3 is not 3.3 in binary.
  const holds = (Math.round(quantity * 1000) * contains) / 1000;
  return `${quantity} ${unitName} of ${contains} ${baseUnitName} = ${holds} ${baseUnitName}`;
}

export const PURCHASE_STATUS_LABEL: Record<PurchaseOrderStatus, string> = {
  draft: "Draft",
  ordered: "Ordered",
  closed: "Closed",
  cancelled: "Cancelled",
};

export const PURCHASE_FILTERS: (PurchaseOrderStatus | "all")[] = ["all", "draft", "ordered", "closed", "cancelled"];

/** The status the address asks for; anything the page does not list is "all". */
export function purchaseFilter(wanted: string | null): PurchaseOrderStatus | "all" {
  return PURCHASE_FILTERS.find((filter) => filter === wanted) ?? "all";
}

/** "Purchase order 12", as it is titled, printed and toasted. */
export const purchaseTitle = (number: number): string => `Purchase order ${number}`;

/** "Purchase order 12 at Cebu": the branch the goods go to, once there is more than one. */
export const purchaseAt = (order: Pick<PurchaseOrderRowView, "number" | "branchId">, branches: BranchView[]): string => atBranchText(purchaseTitle(order.number), branches, order);

/** The day a purchase order is dated: when it was ordered, or a draft was written, in Manila. */
export const purchaseDay = ({ orderedAt, createdAt }: Pick<PurchaseOrderView, "orderedAt" | "createdAt">): string => manilaDate(new Date(orderedAt ?? createdAt));

export type PurchaseAction = "save" | "order" | "close" | "cancel" | "print" | "copy";

const ACTIONS: Record<PurchaseOrderStatus, PurchaseAction[]> = {
  draft: ["save", "order", "cancel"],
  ordered: ["close", "cancel", "print", "copy"],
  closed: ["print", "copy"],
  cancelled: [],
};

/** What the owner may do with a purchase order, by its status. */
export const purchaseActions = (status: PurchaseOrderStatus): PurchaseAction[] => ACTIONS[status];

const HEADINGS: Partial<Record<PurchaseOrderStatus, string>> = { draft: "DRAFT, not ordered", cancelled: "CANCELLED" };

/** What stands above a paper that is no order, however it came to be printed; null for one that is. */
export const paperHeading = (status: PurchaseOrderStatus): string | null => HEADINGS[status] ?? null;

/** Whether the server is of a release before purchase orders, which has no list of them. */
export const beforePurchasing = (error: unknown): boolean => hasStatus(error, 404);
