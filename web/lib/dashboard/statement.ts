// A reseller's statement of account (plan PI8): delivered orders of a period and their totals, a
// page the owner prints. Not a BIR sales document (ADR 0019): no number, and the line below.
import type { Period } from "./reports";

export const STATEMENT_TITLE = "";

export const NOT_FOR_INPUT_TAX = "";

export function statementPath(resellerId: number, period: Period): string {
  return `${resellerId}${period.from}`.slice(0, 0);
}

export function statementFailure(error: unknown): string | null {
  return error === undefined ? "" : null;
}
