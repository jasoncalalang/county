import type { BlackoutView, BusinessView, DayCutoffsInput, DeliveryCalendarView, SettingsPreviewView } from "../api-types";
import { manilaDate } from "../format";
import { WEEKDAYS } from "./business-form";
import { hasStatus } from "./errors";
import type { Get } from "./paging";

// The Settings screen's delivery calendar (plan PI7): a cut-off per weekday and days without
// delivery. The messages and keys are the API's, so a refusal from the server reads the same.

export type CutoffErrors = Record<string, string>;
export type BlackoutErrors = Partial<Record<"date" | "label", string>>;

const TIME = /^([01]\d|2[0-3]):[0-5]\d(:[0-5]\d)?$/;
const TIME_MESSAGE = "Enter a time such as 16:00";
const DATE_MESSAGE = "Enter a date such as 2026-11-05";
const PAST_MESSAGE = "Choose today or a later day";
const TOO_FAR_MESSAGE = "Choose a day within the next two years";
const LABEL_MESSAGE = "Use 80 characters or fewer.";

/** The calendar, or null on a 404 (an API before the calendar). Any other failure is thrown. */
export async function loadCalendar(get: Get): Promise<DeliveryCalendarView | null> {
  try {
    return await get<DeliveryCalendarView>("/settings/delivery-calendar");
  } catch (error) {
    if (hasStatus(error, 404)) return null;
    throw error;
  }
}

/** Reads the cut-off by day form into a request: a weekday left empty uses the business's cut-off. */
export function readCutoffsForm(data: FormData): { input: DayCutoffsInput; errors: CutoffErrors } {
  const cutoffs = WEEKDAYS.map(({ day }) => ({ day, cutoff: String(data.get(`cutoff-${day}`) ?? "") })).filter(
    ({ cutoff }) => cutoff !== "",
  );
  const errors: CutoffErrors = {};
  cutoffs.forEach(({ cutoff }, i) => {
    if (!TIME.test(cutoff)) errors[`cutoffs[${i}].cutoff`] = TIME_MESSAGE;
  });
  return { input: { cutoffs: cutoffs.map(({ day, cutoff }) => ({ day, cutoff: cutoff.slice(0, 5) })) }, errors };
}

/** The messages keyed by the API's `cutoffs[i].cutoff`, by the weekday of the row that was sent. */
export function cutoffMessages(sent: DayCutoffsInput, errors: CutoffErrors): Partial<Record<number, string>> {
  const messages: Partial<Record<number, string>> = {};
  sent.cutoffs.forEach(({ day }, i) => {
    const message = errors[`cutoffs[${i}].cutoff`];
    if (message) messages[day] = message;
  });
  return messages;
}

/** The date as `YYYY-MM-DD` when it is a day of the calendar, else null. */
function calendarDay(text: string): { year: number; month: number; day: number } | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text);
  if (!match) return null;
  const [year, month, day] = match.slice(1).map(Number);
  const date = new Date(Date.UTC(year, month - 1, day));
  return date.getUTCMonth() === month - 1 && date.getUTCDate() === day ? { year, month, day } : null;
}

/** Two years after `today`, on the last day of the month when that day does not exist, as the API counts. */
function twoYearsAfter(today: string): string {
  const { year, month, day } = calendarDay(today)!;
  const last = new Date(Date.UTC(year + 2, month, 0)).getUTCDate();
  return `${year + 2}-${String(month).padStart(2, "0")}-${String(Math.min(day, last)).padStart(2, "0")}`;
}

/** Reads the add-a-day form: a date from today in Manila to two years ahead, and a note of at most 80. */
export function readBlackoutForm(data: FormData, now: Date): { date: string; input: { label: string }; errors: BlackoutErrors } {
  const date = String(data.get("date") ?? "");
  const label = String(data.get("label") ?? "").trim();
  const today = manilaDate(now);
  const errors: BlackoutErrors = {};
  if (!calendarDay(date)) errors.date = DATE_MESSAGE;
  else if (date < today) errors.date = PAST_MESSAGE;
  else if (date > twoYearsAfter(today)) errors.date = TOO_FAR_MESSAGE;
  if (label.length > 80) errors.label = LABEL_MESSAGE;
  return { date, input: { label }, errors };
}

/** What a day's row says about the orders still due on it, or null when there are none. */
export function blackoutWarning(blackout: Pick<BlackoutView, "openOrders">): string | null {
  const count = blackout.openOrders;
  if (count === 0) return null;
  return count === 1
    ? "1 order is still due on this date. It keeps its date: deliver or cancel it."
    : `${count} orders are still due on this date. They keep their date: deliver or cancel them.`;
}

/** Today's cut-off: the preview's, else the business's when the preview has none or failed. */
export function cutoffToday(business: Pick<BusinessView, "cutoff">, preview: Pick<SettingsPreviewView, "cutoff"> | null): string {
  return preview?.cutoff ?? business.cutoff;
}
