// A reseller's statement of account (plan PI8): delivered orders of a period and their totals, a
// page the owner prints. Not a BIR sales document (ADR 0019, ADR 0021 PD2): no number, and the line below.
import { hasStatus, unexpectedFailure } from "./errors";
import type { Period } from "./reports";

export const STATEMENT_TITLE = "Statement of account";

/** The line ADR 0021 PD2 asks of every county document that shows money. */
export const NOT_FOR_INPUT_TAX = "THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX";

/** The statement's address: the reseller's id and the two dates, nothing else. */
export function statementPath(resellerId: number | string, period: Period): string {
  return `/resellers/${encodeURIComponent(resellerId)}/statement?from=${period.from}&to=${period.to}`;
}

/** What to say when a statement does not load, or null when the screen is on its way to sign-in. */
export function statementFailure(error: unknown): string | null {
  if (hasStatus(error, 422)) {
    const message = Object.values(error.fields)[0];
    if (message) return message;
  }
  if (hasStatus(error, 401, 403)) return unexpectedFailure(error);
  return "Could not load the statement, try again";
}
