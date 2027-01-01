import type { OpenReceivableView, OrderSummaryView, OrderView, PaymentAllocationView, PaymentMethod, PaymentStatus, PaymentView, ReceivableView } from "../api-types";
import { formatLongDate, formatLongDateTime, formatMoney } from "../format";
import type { Verbs } from "./api";
import { auditActor } from "./audit";
import { fieldErrors, hasStatus, TRY_AGAIN, unexpectedFailure } from "./errors";
import type { Get } from "./paging";
import { isOwner, type Role } from "./roles";
import type { Read, SaveKey } from "./stock-forms";

// What resellers paid and owe, as the dashboard says it (plan PI16).

/** What an API of before payments answers, as does any API for what is not there. */
export const NOT_THERE = "Payments are not available yet, or this record no longer exists. Reload and try again.";

export const METHODS: { method: PaymentMethod; label: string }[] = [
  { method: "cash", label: "Cash" },
  { method: "gcash", label: "GCash" },
  { method: "maya", label: "Maya" },
  { method: "bank_transfer", label: "Bank transfer" },
  { method: "cheque", label: "Cheque" },
  { method: "other", label: "Other" },
];

export const methodLabel = (method: PaymentMethod): string => METHODS.find((each) => each.method === method)?.label ?? method;

/** How an order stands. An API of before payments knows only the mark. */
export function paymentState({ paid, paymentStatus }: Pick<OrderSummaryView, "paid" | "paymentStatus">): PaymentStatus {
  return paymentStatus ?? (paid ? "paid" : "unpaid");
}

/** What a reseller owes less their credit, and what to call it. */
export interface Balance {
  label: "Owes" | "In credit" | "Settled";
  amount: number;
}

/** Null when the API sent no figures: it is of before payments, or its answer is no list. */
export function balanceOf(owed: number | null | undefined, credit: number | null | undefined): Balance | null {
  if (typeof owed !== "number" || typeof credit !== "number") return null;
  // In centavos: 0.3 less 0.1 is not 0.2 in binary.
  const owes = (Math.round(owed * 100) - Math.round(credit * 100)) / 100;
  if (owes === 0) return { label: "Settled", amount: 0 };
  return owes > 0 ? { label: "Owes", amount: owes } : { label: "In credit", amount: -owes };
}

const REASON_MAX = 200;

/** Why a payment is voided, as the API keeps it. */
export function voidReason(typed: string): Read<string> {
  const reason = typed.trim();
  if (!reason) return { ok: false, errors: { reason: "Enter a reason" } };
  if (reason.length > REASON_MAX) return { ok: false, errors: { reason: `Use at most ${REASON_MAX} characters` } };
  return { ok: true, input: reason };
}

/** What a reseller owes and has left over. The id can be what the address says. */
export async function readReceivable(get: Get, resellerId: number | string): Promise<ReceivableView> {
  const receivable = await get<ReceivableView>(`/resellers/${encodeURIComponent(resellerId)}/receivable`);
  // A body that was cut off is read as {}.
  if (!receivable.orders) throw new Error("The answer does not hold what is owed");
  return receivable;
}

/** What to say when payments do not load, or null when the screen is on its way to sign-in. */
export function paymentsFailure(error: unknown): string | null {
  if (hasStatus(error, 404)) return NOT_THERE;
  if (hasStatus(error, 401)) return null;
  return "Could not load payments, try again";
}

export type VoidSave = { kind: "saved"; payment: PaymentView } | { kind: "refused"; errors: { reason?: string; form?: string } };

/** Voids a payment. Sent again it answers the same, so it has no key. */
export async function voidPayment(api: Pick<Verbs, "post">, { id }: Pick<PaymentView, "id">, reason: string): Promise<VoidSave> {
  try {
    const payment = await api.post<PaymentView>(`/payments/${id}/void`, { reason });
    if (!payment.voided) throw new Error("The answer does not hold the void");
    return { kind: "saved", payment };
  } catch (error) {
    if (hasStatus(error, 404)) return { kind: "refused", errors: { form: NOT_THERE } };
    const under = fieldErrors(error)?.reason;
    if (under) return { kind: "refused", errors: { reason: under } };
    const form = unexpectedFailure(error);
    return { kind: "refused", errors: form ? { form } : {} };
  }
}

/** What a press of "Use credit" came to, and what to say of it: null on the way to sign-in. Either way the figures are read again. */
export type CreditUse = { kind: "used"; message: string } | { kind: "refused"; message: string | null };

/** Whether credit is offered beside an order: it owes, and its reseller has some. */
export const offersCredit = ({ credit }: Pick<ReceivableView, "credit">, { amountDue }: Pick<OpenReceivableView, "amountDue">): boolean => credit > 0 && amountDue > 0;

/** Puts the credit of its reseller on an order. The API says how much, by what is owed and left when it comes. */
export async function applyCredit(api: Pick<Verbs, "post">, key: SaveKey, { id, number }: Pick<OpenReceivableView, "id" | "number">): Promise<CreditUse> {
  try {
    const order = await api.post<OrderView>(`/orders/${id}/credit`, { idempotencyKey: key.current() });
    // A body that was cut off is read as {}. The next press gets the whole answer, under the same key.
    if (!order.id) throw new Error("The answer does not hold the order");
    key.settled();
    return { kind: "used", message: `Credit used on order #${number}` };
  } catch (error) {
    if (hasStatus(error, 404)) return { kind: "refused", message: NOT_THERE };
    if (hasStatus(error, 409)) return { kind: "refused", message: error.problem.detail ?? TRY_AGAIN };
    return { kind: "refused", message: unexpectedFailure(error) };
  }
}

/** A payment as a screen lists it. Its reference, its note and the reason of its void are the text a person typed. */
export interface PaymentSaid {
  amount: string;
  method: string;
  day: string;
  /** What of it is for which order, and what of it is credit. */
  split: string[];
  who: string;
  /** When and by whom it was voided, or null. */
  voided: string | null;
}

/**
 * "₱300.00 for order #4, cancelled": the money of an order that was cancelled is credit. A use of credit says whose it
 * was and when, because the line stands under a payment that somebody else may have recorded.
 */
function lineSaid({ orderNumber, amount, counted, at, byName = null, byRole }: PaymentAllocationView, voided: boolean): string {
  const cancelled = counted || voided ? "" : ", cancelled";
  const used = byRole ? `, credit used ${formatLongDateTime(at)} by ${auditActor({ actorName: byName, actorRole: byRole })}` : "";
  return `${formatMoney(amount)} for order #${orderNumber}${cancelled}${used}`;
}

/** How PayMongo names what county offers, as a screen does. Another name is shown as it came. */
const channelLabel = (channel: string): string => (channel === "qrph" ? "QR Ph" : channel);

/** How it came. Of one that came online the method says nothing: the release before reads it as "other". */
function cameBy({ online, onlineChannel, method }: PaymentView): string {
  if (!online) return methodLabel(method);
  return onlineChannel ? `Paid online (${channelLabel(onlineChannel)})` : "Paid online";
}

/** Who recorded it: nobody, when it came online. The ledger then names the owner, on whose account it came (ADR 0027, 10). */
const recorder = ({ online, recordedByName, recordedByRole }: PaymentView): string =>
  online ? "" : ` by ${auditActor({ actorName: recordedByName, actorRole: recordedByRole })}`;

export function paymentSaid(payment: PaymentView): PaymentSaid {
  const { amount, paidOn, allocations, unapplied, recordedAt, voided } = payment;
  return {
    amount: formatMoney(amount),
    method: cameBy(payment),
    day: formatLongDate(paidOn),
    split: [...allocations.map((line) => lineSaid(line, voided !== null)), ...(unapplied > 0 ? [`${formatMoney(unapplied)} is credit`] : [])],
    who: `Recorded ${formatLongDateTime(recordedAt)}${recorder(payment)}`,
    // Only the owner voids.
    voided: voided && `Voided ${formatLongDateTime(voided.at)} by ${auditActor({ actorName: voided.byName, actorRole: "owner" })}`,
  };
}

/** What a void does not do of a payment that came online, or null. */
export const voidNote = ({ online }: Pick<PaymentView, "online">): string | null => (online ? "This does not refund the money at PayMongo." : null);

/** Whether this caller is offered to void it: the owner, once. */
export const canVoid = (role: Role | null, { voided }: Pick<PaymentView, "voided">): boolean => isOwner(role) && voided === null;
