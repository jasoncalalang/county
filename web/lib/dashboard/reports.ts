// The owner's Reports (plan PI8): the four files of a period of delivery dates.

export type ReportName = "orders" | "sales-by-reseller" | "sales-by-product" | "sales-by-date";

export interface ReportFile {
  name: ReportName;
  label: string;
}

export const REPORT_FILES: ReportFile[] = [];

/** A period of delivery dates, both ends included, as `YYYY-MM-DD`. */
export interface Period {
  from: string;
  to: string;
}

export type PeriodErrors = Partial<Record<keyof Period, string>>;

export function readPeriod(from: string, to: string): { period: Period; errors: PeriodErrors } {
  void from;
  void to;
  throw new Error("not implemented");
}

export function defaultPeriod(now: Date): Period {
  void now;
  throw new Error("not implemented");
}

export function exportPath(name: ReportName, period: Period): string {
  void name;
  void period;
  throw new Error("not implemented");
}

export function exportFilename(name: ReportName, period: Period): string {
  void name;
  void period;
  throw new Error("not implemented");
}

export function downloadFailure(error: unknown): string | null {
  void error;
  throw new Error("not implemented");
}
