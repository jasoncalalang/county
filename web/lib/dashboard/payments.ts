import type { OrderSummaryView, PaymentMethod, PaymentStatus, PaymentView, ReceivableView } from "../api-types";
import type { Verbs } from "./api";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";
import type { Get } from "./paging";
import type { Role } from "./roles";
import type { Read } from "./stock-forms";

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

const notBuilt = (): never => {
  throw new Error("Not built");
};

/* eslint-disable @typescript-eslint/no-unused-vars */
export const paymentSaid = (payment: PaymentView): PaymentSaid => notBuilt();
export const canVoid = (role: Role | null, payment: Pick<PaymentView, "voided">): boolean => notBuilt();
/* eslint-enable @typescript-eslint/no-unused-vars */
