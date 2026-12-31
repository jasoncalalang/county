// The owner's Reports (plan PI8): the four files of a period of delivery dates. The rules and
// messages are the API's, so the owner hears them before anything is asked.
import type { BranchView } from "../api-types";
import { manilaDate } from "../format";
import { hasStatus, unexpectedFailure } from "./errors";
import { listPath } from "./paging";

export type ReportName = "orders" | "sales-by-reseller" | "sales-by-product" | "sales-by-date";

export interface ReportFile {
  name: ReportName;
  label: string;
}

export const REPORT_FILES: ReportFile[] = [
  { name: "orders", label: "Orders" },
  { name: "sales-by-reseller", label: "Sales by reseller" },
  { name: "sales-by-product", label: "Sales by product" },
  { name: "sales-by-date", label: "Sales by delivery date" },
];

/** A period of delivery dates, both ends included, as `YYYY-MM-DD`. */
export interface Period {
  from: string;
  to: string;
}

export type PeriodErrors = Partial<Record<keyof Period, string>>;

/** The longest period, counting both ends. */
export const MAX_DAYS = 366;

const ENTER = "Enter a date such as 2026-11-05";
const DAY = 24 * 60 * 60 * 1000;

/** Days since 1970 of an exact `YYYY-MM-DD` that is a real date, else null. */
export function day(text: string): number | null {
  if (!/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(text)) return null;
  const at = Date.parse(`${text}T00:00:00Z`);
  if (Number.isNaN(at) || new Date(at).toISOString().slice(0, 10) !== text) return null;
  return at / DAY;
}

export function readPeriod(from: string, to: string): { period: Period; errors: PeriodErrors } {
  const period = { from, to };
  const start = day(from);
  const end = day(to);
  const errors: PeriodErrors = {};
  if (start === null) errors.from = ENTER;
  if (end === null) errors.to = ENTER;
  if (start !== null && end !== null) {
    if (end < start) errors.to = "Use a date on or after the start date";
    else if (end - start + 1 > MAX_DAYS) errors.to = `Use a period of at most ${MAX_DAYS} days`;
  }
  return { period, errors };
}

/** The first of the month in Manila to today in Manila. */
export function defaultPeriod(now: Date): Period {
  const today = manilaDate(now);
  return { from: `${today.slice(0, 8)}01`, to: today };
}

/** The file's address: its name, the two dates and the branch when it is of one, nothing else. */
export function exportPath(name: ReportName, period: Period, chosen: BranchView | null = null): string {
  return listPath(`/exports/${name}`, { from: period.from, to: period.to, branchId: chosen?.id });
}

/** The name the API gives the file, for the saved copy. */
export function exportFilename(name: ReportName, period: Period): string {
  return `county-${name}-${period.from}-to-${period.to}.csv`;
}

/** What to say when a download fails, or null when the screen is already on its way to sign-in. */
export function downloadFailure(error: unknown): string | null {
  if (hasStatus(error, 422)) {
    const message = Object.values(error.fields)[0];
    if (message) return message;
  }
  if (hasStatus(error, 401, 403)) return unexpectedFailure(error);
  return "Could not download, try again";
}
