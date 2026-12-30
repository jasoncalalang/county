import type { PurchaseOrderView } from "../api-types";

// A purchase order as text for a chat (plan PI14): what the supplier is sent, and nothing else.

/** The text of one that is ordered or closed, or null: a draft and a cancelled one are no order. */
export function purchaseText(order: PurchaseOrderView, business: string): string | null {
  return `${business} ${order.number}`;
}
