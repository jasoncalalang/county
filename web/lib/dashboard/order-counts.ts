// The order screens' numbers, read from GET /orders/counts instead of counted from a list of
// every order: the status chips, the summary line, the Production run footer and the date
// Orders opens on. Without counts (an older API) there are no numbers, never zeros.
import type { OrderCountsView } from "../api-types";
import type { Status } from "../format";

/** One status chip: the number is null when the API gave no counts. */
export interface OrderChip {
  filter: Status | "all";
  count: number | null;
}

export function orderChips(_counts: OrderCountsView | null): OrderChip[] {
  throw new Error("not implemented");
}

/** "3 orders · ₱5,280.00" and, apart, "1 needs confirmation". The total leaves out cancelled. */
export function summarize(_counts: OrderCountsView | null): { main: string; warning: string | null } | null {
  throw new Error("not implemented");
}

/** "2 confirmed orders · ₱3,080.00" under the Production run; null without counts. */
export function confirmedFooter(_counts: OrderCountsView | null): string | null {
  throw new Error("not implemented");
}

/**
 * The date the Orders and Production run pages open on: the earliest delivery date with an
 * order not yet delivered or cancelled, else the next delivery date, which the API's settings
 * preview gives. `next` is only absent when that call failed; then the next configured
 * delivery day after today stands in.
 */
export function defaultDeliveryDate(
  _earliest: string | null,
  _deliveryDays: number[],
  _next?: string,
  _now: Date = new Date(),
): string {
  throw new Error("not implemented");
}
