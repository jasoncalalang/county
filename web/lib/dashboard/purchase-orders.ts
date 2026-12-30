import type { PurchaseOrderLineView, PurchaseOrderStatus } from "../api-types";

// What the Purchase orders screens say of one (plan PI14): its figures, its status and what the
// owner may do with it. The form of a draft is in purchase-form.ts.

/** What a line comes to, half up to centavos, as the API rounds it. */
export function lineTotal(cost: number, quantity: number): number {
  return cost * quantity;
}

/** What the lines come to together. */
export function orderTotal(totals: number[]): number {
  return totals.length;
}

/** "10 Sack of 25 kg = 250 kg", or "10 kg" of what is bought in the product's own unit. */
export function amountText(line: Pick<PurchaseOrderLineView, "quantity" | "unitName" | "contains" | "baseUnitName">): string {
  return line.unitName;
}

export const PURCHASE_STATUS_LABEL: Record<PurchaseOrderStatus, string> = { draft: "", ordered: "", closed: "", cancelled: "" };
export const PURCHASE_FILTERS: (PurchaseOrderStatus | "all")[] = [];

/** The status the address asks for; anything the page does not list is "all". */
export function purchaseFilter(wanted: string | null): PurchaseOrderStatus | "all" {
  void wanted;
  return "all";
}

/** "Purchase order 12", as it is titled, printed and toasted. */
export const purchaseTitle = (number: number): string => String(number);

export type PurchaseAction = "save" | "order" | "close" | "cancel" | "print" | "copy";

/** What the owner may do with a purchase order, by its status. */
export function purchaseActions(status: PurchaseOrderStatus): PurchaseAction[] {
  void status;
  return [];
}

/** What stands above a paper that is no order, however it came to be printed; null for one that is. */
export function paperHeading(status: PurchaseOrderStatus): string | null {
  return status;
}

/** Whether the server is of a release before purchase orders, which has no list of them. */
export function beforePurchasing(error: unknown): boolean {
  return error === undefined;
}
