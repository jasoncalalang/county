import type { PurchaseOrderView } from "../api-types";
import { formatLongDate, formatMoney } from "../format";
import { lineName } from "../items";
import { DIRECTION_CONTROLS } from "./audit";
import { amountText, purchaseActions, purchaseDay, purchaseTitle } from "./purchase-orders";

// A purchase order as text for a chat (plan PI14): what the supplier is sent, and nothing else.

/**
 * The text of one that is ordered or closed, or null: a draft and a cancelled one are no order.
 * Markup stays the characters typed. The characters that turn the direction of text are left out,
 * since one in a name could reverse a figure after it.
 */
export function purchaseText(order: PurchaseOrderView, business: string): string | null {
  if (!purchaseActions(order.status).includes("copy")) return null;
  const items = order.lines.map((line, index) => {
    const name = lineName(line.productName, line.variantLabel);
    return `${index + 1}. ${name}: ${amountText(line)}, at ${formatMoney(line.cost)}: ${formatMoney(line.total)}`;
  });
  return [
    purchaseTitle(order.number),
    `Date: ${formatLongDate(purchaseDay(order))}`,
    `From: ${business}`,
    `To: ${order.supplierName}`,
    ...(order.expectedOn ? [`Expected: ${formatLongDate(order.expectedOn)}`] : []),
    "",
    ...items,
    "",
    `Total: ${formatMoney(order.total)}`,
    ...(order.note ? [`Note: ${order.note}`] : []),
  ]
    .join("\n")
    .replace(DIRECTION_CONTROLS, "");
}
