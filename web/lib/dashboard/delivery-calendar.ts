import type { BlackoutView, BusinessView, DayCutoffsInput, DeliveryCalendarView, SettingsPreviewView } from "../api-types";
import type { Get } from "./paging";

// The Settings screen's delivery calendar (plan PI7): a cut-off per weekday and days without
// delivery. The messages and keys are the API's, so a refusal from the server reads the same.

export type CutoffErrors = Record<string, string>;
export type BlackoutErrors = Partial<Record<"date" | "label", string>>;

/** The calendar, or null on a 404 (an API before the calendar). Any other failure is thrown. */
export async function loadCalendar(get: Get): Promise<DeliveryCalendarView | null> {
  throw new Error("not implemented");
}

/** Reads the cut-off by day form into a request: a weekday left empty uses the business's cut-off. */
export function readCutoffsForm(data: FormData): { input: DayCutoffsInput; errors: CutoffErrors } {
  throw new Error("not implemented");
}

/** The messages keyed by the API's `cutoffs[i].cutoff`, by the weekday of the row that was sent. */
export function cutoffMessages(sent: DayCutoffsInput, errors: CutoffErrors): Partial<Record<number, string>> {
  throw new Error("not implemented");
}

/** Reads the add-a-day form: a date from today in Manila to two years ahead, and a note of at most 80. */
export function readBlackoutForm(data: FormData, now: Date): { date: string; input: { label: string }; errors: BlackoutErrors } {
  throw new Error("not implemented");
}

/** What a day's row says about the orders still due on it, or null when there are none. */
export function blackoutWarning(blackout: Pick<BlackoutView, "openOrders">): string | null {
  throw new Error("not implemented");
}

/** Today's cut-off: the preview's, else the business's when the preview has none or failed. */
export function cutoffToday(business: Pick<BusinessView, "cutoff">, preview: Pick<SettingsPreviewView, "cutoff"> | null): string {
  throw new Error("not implemented");
}
