// A reseller's statement of account (plan PI8): delivered orders of a period and their totals, a
// page the owner prints. Not a BIR sales document (ADR 0019, ADR 0021 PD2): no number, and the line below.
import type { StatementView } from "../api-types";
import { formatLongDate, formatMoney } from "../format";
import { hasStatus, unexpectedFailure } from "./errors";
import type { MoneyFact } from "./orders";
import { methodLabel } from "./payments";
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

/** A payment of the period. Its reference is the text a person typed. */
export interface StatementPaymentRow {
  day: string;
  method: string;
  reference: string;
  amount: string;
}

/** An API of before payments knows only the mark: all of an order is paid, or nothing. */
export function statementRows({ orders }: Pick<StatementView, "orders">): StatementRow[] {
  return orders.map(({ id, number, deliveryDate, total, paid, amountPaid = paid ? total : 0, amountDue = paid ? 0 : total }) => ({
    id,
    number,
    deliveryDate: formatLongDate(deliveryDate),
    total: formatMoney(total),
    paid: formatMoney(amountPaid),
    left: formatMoney(amountDue),
  }));
}

/** The payments of the period, or null when the API does not know of any. */
export function statementPayments({ payments }: Pick<StatementView, "payments">): StatementPaymentRow[] | null {
  if (!payments) return null;
  return payments.map(({ paidOn, method, reference, amount }) => ({ day: formatLongDate(paidOn), method: methodLabel(method), reference, amount: formatMoney(amount) }));
}

/** What stands when the statement is made, whatever its period. */
export function statementNow({ owed, credit }: Pick<StatementView, "owed" | "credit">): MoneyFact[] {
  if (owed === undefined || credit === undefined) return [];
  return [
    { term: "Owed now, for all deliveries", text: formatMoney(owed) },
    { term: "Credit now", text: formatMoney(credit) },
  ];
}
