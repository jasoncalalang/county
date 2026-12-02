import type { BusinessView, OrderWindowInput } from "../api-types";
import { formatClock } from "../format";
import { WEEKDAYS } from "./business-form";

export type OrderWindowErrors = Partial<Record<"start" | "end" | "restrictedDays", string>>;

const TIME = /^([01]\d|2[0-3]):[0-5]\d(:[0-5]\d)?$/;
const TIME_MESSAGE = "Enter a time such as 08:00";
const PAIR_MESSAGE = "Enter both a start and an end time, or neither";
const ORDER_MESSAGE = "Use an end time after the start time";
const OPEN_DAY_MESSAGE = "Leave at least one day open";

/** Reads the ordering-hours form into a request, or the API's messages for the fields that do not check. */
export function readOrderWindowForm(data: FormData): { input: OrderWindowInput; errors: OrderWindowErrors } {
  const start = String(data.get("start") ?? "");
  const end = String(data.get("end") ?? "");
  const days = new Set(data.getAll("restrictedDays").map(Number).filter((d) => Number.isInteger(d) && d >= 1 && d <= 7));
  const restrictedDays = [...days].sort((a, b) => a - b);
  const errors: OrderWindowErrors = {};
  if (start && !TIME.test(start)) errors.start = TIME_MESSAGE;
  if (end && !TIME.test(end)) errors.end = TIME_MESSAGE;
  if (!errors.start && !errors.end) {
    if (start && !end) errors.end = PAIR_MESSAGE;
    else if (end && !start) errors.start = PAIR_MESSAGE;
    else if (start && end && end.slice(0, 5) <= start.slice(0, 5)) errors.end = ORDER_MESSAGE;
  }
  if (restrictedDays.length === 7) errors.restrictedDays = OPEN_DAY_MESSAGE;
  return {
    input: { start: start ? start.slice(0, 5) : null, end: end ? end.slice(0, 5) : null, restrictedDays },
    errors,
  };
}

/** The weekdays orders are not taken on, none when the API sends no window. */
export function closedDays(business: Pick<BusinessView, "restrictedDays">): number[] {
  return business.restrictedDays ?? [];
}

/** The saved window in one line, for the Settings screen. */
export function orderWindowSummary(
  business: Pick<BusinessView, "orderWindowStart" | "orderWindowEnd" | "restrictedDays">,
): string {
  const { orderWindowStart: start, orderWindowEnd: end } = business;
  const restrictedDays = closedDays(business);
  const hours = start && end ? `Open ${formatClock(start)} to ${formatClock(end)}` : "Open all day";
  const closed = WEEKDAYS.filter(({ day }) => restrictedDays.includes(day)).map(({ label }) => label);
  return `${hours}, ${closed.length ? `closed ${closed.join(", ")}` : "every day"}`;
}
