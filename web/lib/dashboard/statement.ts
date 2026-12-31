// A reseller's statement of account (plan PI8): delivered orders of a period and their totals, a
// page the owner prints. Not a BIR sales document (ADR 0019, ADR 0021 PD2): no number, and the line below.
import type { StatementView } from "../api-types";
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

/** A delivered order on the statement. */
export interface StatementRow {
  id: number;
  number: number;
  deliveryDate: string;
  total: string;
  paid: string;
  left: string;
}

export interface StatementPaymentRow {
  day: string;
  method: string;
  reference: string;
  amount: string;
}

/** One figure of the statement. */
export interface StatementFact {
  term: string;
  text: string;
}

const notBuilt = (): never => {
  throw new Error("Not built");
};

/* eslint-disable @typescript-eslint/no-unused-vars */
export const statementRows = (statement: StatementView): StatementRow[] => notBuilt();
export const statementPayments = (statement: StatementView): StatementPaymentRow[] | null => notBuilt();
export const statementNow = (statement: StatementView): StatementFact[] => notBuilt();
/* eslint-enable @typescript-eslint/no-unused-vars */
