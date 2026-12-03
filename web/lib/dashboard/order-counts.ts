// The order screens' numbers, read from GET /orders/counts instead of counted from a list of
// every order: the status chips, the summary line, the Production run footer and the date
// Orders opens on. Without counts (an older API) there are no numbers, never zeros.
import type { OrderCountsView } from "../api-types";
import { formatMoney, manilaDate, type Status } from "../format";
import { ORDER_FILTERS, stepDeliveryDay } from "./orders";

const ORDER_STATUSES: Status[] = ["placed", "confirmed", "delivered", "cancelled"];

/** One status chip: the number is null when the API gave no counts. */
export interface OrderChip {
  filter: Status | "all";
  count: number | null;
}

export function orderChips(counts: OrderCountsView | null): OrderChip[] {
  return ORDER_FILTERS.map((filter) => ({
    filter,
    count: !counts ? null : filter === "all" ? ORDER_STATUSES.reduce((sum, s) => sum + counts[s].count, 0) : counts[filter].count,
  }));
}

/** "3 orders · ₱5,280.00" and, apart, "1 needs confirmation". The total leaves out cancelled. */
export function summarize(counts: OrderCountsView | null): { main: string; warning: string | null } | null {
  if (!counts) return null;
  const orders = ORDER_STATUSES.reduce((sum, s) => sum + counts[s].count, 0);
  const total = ORDER_STATUSES.filter((s) => s !== "cancelled").reduce((sum, s) => sum + Math.round(counts[s].total * 100), 0);
  const placed = counts.placed.count;
  return {
    main: `${orders} ${orders === 1 ? "order" : "orders"} · ${formatMoney(total / 100)}`,
    warning: placed ? `${placed} ${placed === 1 ? "needs" : "need"} confirmation` : null,
  };
}

/** "2 confirmed orders · ₱3,080.00" under the Production run; null without counts. */
export function confirmedFooter(counts: OrderCountsView | null): string | null {
  if (!counts) return null;
  const { count, total } = counts.confirmed;
  return `${count} confirmed ${count === 1 ? "order" : "orders"} · ${formatMoney(total)}`;
}

/**
 * The date the Orders and Production run pages open on: the earliest delivery date with an
 * order not yet delivered or cancelled, else the next delivery date, which the API's settings
 * preview gives. `next` is only absent when that call failed; then the next configured
 * delivery day after today stands in.
 */
export function defaultDeliveryDate(
  earliest: string | null,
  deliveryDays: number[],
  next?: string,
  now: Date = new Date(),
): string {
  return earliest ?? next ?? stepDeliveryDay(manilaDate(now), deliveryDays, 1);
}
