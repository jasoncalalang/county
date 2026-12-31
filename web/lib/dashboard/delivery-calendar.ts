import type { BlackoutView, DayCutoffsInput, DeliveryCalendarView, SettingsPreviewView } from "../api-types";
import { manilaDate } from "../format";
import type { Calendar } from "./branches";
import { WEEKDAYS } from "./business-form";
import { calendarDay, yearsAfter } from "./dates";
import { hasStatus } from "./errors";
import { listPath, type Get } from "./paging";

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

const CALENDAR = "/settings/delivery-calendar";

/** Where the cut-offs by day of a branch are saved; the first branch's with none named, as every address here. */
export const cutoffsPath = (branchId?: number): string => listPath(`${CALENDAR}/cutoffs`, { branchId });

/** Where a day without delivery is added and removed. */
export const blackoutPath = (date: string, branchId?: number): string => listPath(`${CALENDAR}/blackouts/${encodeURIComponent(date)}`, { branchId });

/** The calendar, or null on a 404 (an API before the calendar). Any other failure is thrown. */
export async function loadCalendar(get: Get, branchId?: number): Promise<DeliveryCalendarView | null> {
  try {
    return await get<DeliveryCalendarView>(listPath(CALENDAR, { branchId }));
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

/** Reads the add-a-day form: a date from today in Manila to two years ahead, and a note of at most 80. */
export function readBlackoutForm(data: FormData, now: Date): { date: string; input: { label: string }; errors: BlackoutErrors } {
  const date = String(data.get("date") ?? "");
  const label = String(data.get("label") ?? "").trim();
  const today = manilaDate(now);
  const errors: BlackoutErrors = {};
  if (!calendarDay(date)) errors.date = DATE_MESSAGE;
  else if (date < today) errors.date = PAST_MESSAGE;
  else if (date > yearsAfter(today, 2)) errors.date = TOO_FAR_MESSAGE;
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

/** Today's cut-off: the preview's, else the calendar's when the preview has none or failed; none when that has none. */
export function cutoffToday({ cutoff }: Pick<Calendar, "cutoff">, preview: Pick<SettingsPreviewView, "cutoff"> | null): string | null {
  return cutoff && (preview?.cutoff ?? cutoff);
}
