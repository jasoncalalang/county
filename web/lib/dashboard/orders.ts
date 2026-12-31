// Pure helpers for the dashboard's order screens, kept apart so they can be tested.
import type { BranchView, OrderCountsView, OrderEventView, OrderItemView, OrderSummaryView, OrderView, PaymentStatus, ProductionRunView } from "../api-types";
import { formatClock, formatLongDateTime, formatMoney, manilaDate, type Status } from "../format";
import { lineName } from "../items";
import type { Verbs } from "./api";
import { listPath, type QueryValue } from "./paging";
import { paymentState } from "./payments";

const ORDER_STATUSES: Status[] = ["placed", "confirmed", "delivered", "cancelled"];

export const ORDER_FILTERS: (Status | "all")[] = ["all", ...ORDER_STATUSES];

/** The status chip the address asks for; anything the page does not list is "all". */
export function orderFilter(wanted: string | null): Status | "all" {
  return (ORDER_FILTERS as string[]).includes(wanted ?? "") ? (wanted as Status) : "all";
}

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
 * The React key of a row of the Production run, which is of a variant, or of a product from an API
 * release before variants. Two rows of one can have one unit name, so it has the position.
 */
export function runRowKey(line: Pick<ProductionRunView["lines"][number], "productId" | "variantId" | "unit">, position: number): string {
  return `${line.variantId ?? line.productId} ${line.unit} ${position}`;
}

/** "10 pack Longganisa · 500 g, 5 kg Tocino", one line per row (UI design 6.3). */
export function itemsSummary(items: OrderItemView[] | undefined): string {
  return (items ?? []).map((i) => `${i.quantity} ${i.unit} ${lineName(i.productName, i.variantLabel)}`).join(", ");
}

function addDays(iso: string, days: number): string {
  const d = new Date(`${iso}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

/** ISO weekday, 1 = Monday to 7 = Sunday, as the API stores delivery days. */
function isoWeekday(iso: string): number {
  const day = new Date(`${iso}T00:00:00Z`).getUTCDay();
  return day === 0 ? 7 : day;
}

/** The previous or next configured delivery day from `iso`, for the date picker's arrows. */
export function stepDeliveryDay(iso: string, deliveryDays: number[], direction: 1 | -1): string {
  const days = deliveryDays.length ? deliveryDays : [1, 2, 3, 4, 5, 6, 7];
  let date = iso;
  for (let i = 0; i < 7; i += 1) {
    date = addDays(date, direction);
    if (days.includes(isoWeekday(date))) return date;
  }
  return addDays(iso, direction);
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

/** The orders of a day at the branch that is chosen, or at every one, as the API is asked for them. */
export function ordersQuery(date: string | null, chosen: BranchView | null, filter: Status | "all" = "all"): Record<string, QueryValue> {
  return { date, status: filter === "all" ? null : filter, branchId: chosen?.id };
}

/** The Orders screen of that day and that branch. */
export function ordersPath(date: string, chosen: BranchView | null, status?: Status): string {
  return listPath("/orders", { date, status, branch: chosen?.id });
}

/** What a date with no orders says: until when they are placed, unless each branch has a cut-off of its own, or that a closed one gets none. */
export function emptyDateNote(cutoff: string | null, chosen: BranchView | null = null): string {
  if (chosen && !chosen.active) return `${chosen.name} is closed: it gets no more orders.`;
  return `Orders placed ${cutoff === null ? "" : `before ${formatClock(cutoff)} `}today will show here.`;
}

/** The settings preview's query string: `cutoff=16:00&deliveryDays=1&deliveryDays=4`, and the branch whose calendar it goes by. */
export function previewQuery(cutoff: string, deliveryDays: number[], branchId?: number): string {
  const query = new URLSearchParams({ cutoff: cutoff.slice(0, 5) });
  for (const day of deliveryDays) query.append("deliveryDays", String(day));
  if (branchId !== undefined) query.set("branchId", String(branchId));
  return query.toString();
}

export interface HistoryEntry {
  label: string;
  at: string;
  /** Who did it, when the API says. */
  by: string | null;
}

export type HistorySource = Pick<
  OrderView,
  "placedAt" | "resellerName" | "confirmedAt" | "deliveredAt" | "cancelledAt" | "paidAt" | "events"
>;

function eventLabel(event: OrderEventView): string {
  if (event.toStatus === "cancelled") return "Cancelled";
  if (event.toStatus === "confirmed") return "Confirmed";
  if (event.fromStatus === "delivered") return "Marked paid";
  return event.paid ? "Delivered and paid" : "Delivered";
}

/**
 * The order's history for its detail page, oldest first. The placement comes from `placedAt`,
 * by the reseller, always. The rest comes from the API's events. An order changed before events
 * began has none, so its later entries fall back to its timestamps, which carry no names.
 */
export function orderHistory(order: HistorySource): HistoryEntry[] {
  const placed = { label: "Placed", at: order.placedAt, by: order.resellerName };
  if (order.events.length) {
    return [
      placed,
      ...order.events.map((event) => ({
        label: eventLabel(event),
        at: event.at,
        by: event.actorName ?? (event.actorType === "owner" ? (event.actorRole === "staff" ? "Staff" : "Owner") : null),
      })),
    ];
  }
  const stamped: [string, string | null][] = [
    ["Confirmed", order.confirmedAt],
    ["Delivered", order.deliveredAt],
    ["Paid", order.paidAt],
    ["Cancelled", order.cancelledAt],
  ];
  return [placed, ...stamped.flatMap(([label, at]) => (at ? [{ label, at, by: null }] : []))];
}

/** What a member can do to an order. */
export type OrderAction = "cancel" | "confirm" | "deliver" | "pay";

type Paid = Pick<OrderSummaryView, "status" | "paid" | "paymentStatus">;

const STEPS: Record<Status, OrderAction[]> = { placed: ["cancel", "confirm"], confirmed: ["cancel", "deliver"], delivered: [], cancelled: [] };

const owes = (order: Paid): boolean => order.status !== "cancelled" && paymentState(order) !== "paid";

/** What its row in a list offers, the main action last: money is asked for once it is delivered. */
export function rowActions(order: Paid): OrderAction[] {
  return order.status === "delivered" && owes(order) ? ["pay"] : STEPS[order.status];
}

/** What its own page offers: it can also be paid before it is delivered. */
export function pageActions(order: Paid): OrderAction[] {
  const steps = STEPS[order.status];
  return owes(order) ? [...steps.slice(0, -1), "pay", ...steps.slice(-1)] : steps;
}

/** A delivery says nothing of money: what is paid is recorded as a payment. */
export function deliverOrder(api: Pick<Verbs, "post">, id: number): Promise<OrderView> {
  return api.post<OrderView>(`/orders/${id}/deliver`, { paid: false });
}

export const PAYMENT_STATUS_LABEL: Record<PaymentStatus, string> = { unpaid: "Unpaid", part_paid: "Part paid", paid: "Paid" };

/** The badge of an order's money: always once it is delivered, before that only when some is paid. */
export function paymentBadge(order: Paid): PaymentStatus | null {
  if (order.status === "cancelled") return null;
  const state = paymentState(order);
  return order.status === "delivered" || state !== "unpaid" ? state : null;
}

/** One line of what is said of an order's money. */
export interface MoneyFact {
  term: string;
  text: string;
}

/** What is paid and left of an order that is not cancelled, and when it was marked paid. */
export function orderMoney({ status, amountPaid, amountDue, paidAt }: Pick<OrderView, "status" | "amountPaid" | "amountDue" | "paidAt">): MoneyFact[] {
  if (status === "cancelled") return [];
  const facts: MoneyFact[] = [];
  // An API of before payments sends no figures.
  if (amountPaid !== undefined && amountDue !== undefined) {
    facts.push({ term: "Paid", text: formatMoney(amountPaid) }, { term: "Left to pay", text: formatMoney(amountDue) });
  }
  if (paidAt) facts.push({ term: "Marked paid", text: formatLongDateTime(paidAt) });
  return facts;
}
