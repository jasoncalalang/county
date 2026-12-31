import type { OpenReceivableView, OrderSummaryView, PaymentInput, PaymentLineInput, PaymentMethod, PaymentView, ReceivableView } from "../api-types";
import { manilaDate } from "../format";
import type { Verbs } from "./api";
import { readPrice } from "./price";
import type { SaveKey } from "./stock-forms";

// The form that records what a reseller paid (plan PI16): what it holds, how it proposes what the
// money is for, what it reads into a request, and what its save does.

/** What a payment can be for: the orders the form lists, and how it proposes to share the money among them. */
export interface PaymentTarget {
  resellerId: number;
  orders: OpenReceivableView[];
  /** What the amount starts as. */
  starts: number | null;
  propose: (amount: number) => PaymentLineInput[];
  /** The same by what is owed now, or null when nothing of it can be paid any more. */
  again: (now: ReceivableView) => PaymentTarget | null;
}

/** The form as typed. */
export interface PaymentForm {
  target: PaymentTarget;
  amount: string;
  /** Empty until one is chosen. */
  method: PaymentMethod | "";
  reference: string;
  note: string;
  paidOn: string;
  /** What is typed for each order, by its id. */
  split: Record<number, string>;
  /** Whether a person changed the split: it no longer follows the amount. */
  byHand: boolean;
}

/** Messages by the field they are under: those of a line by the id of its order, and `form` for the rest. */
export interface PaymentErrors {
  amount?: string;
  method?: string;
  reference?: string;
  note?: string;
  paidOn?: string;
  allocations?: string;
  lines?: Record<number, string>;
  form?: string;
}

type Unkeyed = Omit<PaymentInput, "idempotencyKey">;

export type PaymentSave =
  | { kind: "saved"; payment: PaymentView }
  | { kind: "refused"; errors: PaymentErrors }
  /** An order moved: the form goes by what is owed now, and says why. */
  | { kind: "changed"; target: PaymentTarget; message: string }
  /** The order it was opened from takes no payment any more: there is nothing left to save. */
  | { kind: "over"; message: string };

const notBuilt = (): never => {
  throw new Error("Not built");
};

type PayableOrder = Pick<OrderSummaryView, "id" | "number" | "resellerId" | "deliveryDate" | "status" | "total" | "amountPaid" | "amountDue">;

/** The most orders one payment may cover. */
const MAX_ORDERS = 50;

const centavos = (pesos: number): number => Math.round(pesos * 100);

/** Gives each order what it owes, in turn, until the money is used up. */
function share(amount: number, orders: OpenReceivableView[]): PaymentLineInput[] {
  let left = centavos(amount);
  const lines: PaymentLineInput[] = [];
  for (const { id, amountDue } of orders.slice(0, MAX_ORDERS)) {
    const part = Math.min(left, centavos(amountDue));
    if (part > 0) lines.push({ orderId: id, amount: part / 100 });
    left -= part;
  }
  return lines;
}

/** What was delivered first is paid first; an order that is not delivered is no debt yet. */
export function proposeSplit(amount: number, orders: OpenReceivableView[]): PaymentLineInput[] {
  const delivered = orders.filter(({ status }) => status === "delivered");
  return share(amount, delivered.sort((a, b) => a.deliveryDate.localeCompare(b.deliveryDate) || a.number - b.number));
}

/** Money from a reseller, for any of the orders that owe. */
export function forReseller({ resellerId, orders }: ReceivableView): PaymentTarget {
  return { resellerId, orders, starts: null, propose: (amount) => proposeSplit(amount, orders), again: notBuilt };
}

/** Money for one order, delivered or not. An API of before payments does not say what is left of it. */
export function forOrder({ id, number, resellerId, deliveryDate, status, total, amountPaid = 0, amountDue = total }: PayableOrder): PaymentTarget {
  const order = { id, number, deliveryDate, status: status as OpenReceivableView["status"], total, amountPaid, amountDue };
  return { resellerId, orders: [order], starts: amountDue, propose: (amount) => share(amount, [order]), again: notBuilt };
}

const typed = (pesos: number): string => pesos.toFixed(2);

export function newPayment(target: PaymentTarget, now: Date): PaymentForm {
  const form: PaymentForm = { target, amount: "", method: "", reference: "", note: "", paidOn: manilaDate(now), split: {}, byHand: false };
  return target.starts === null ? form : withAmount(form, typed(target.starts));
}

/** The form with another amount, shared again unless a person changed how. */
export function withAmount(form: PaymentForm, amount: string): PaymentForm {
  if (form.byHand) return { ...form, amount };
  const lines = form.target.propose(readPrice(amount) ?? 0);
  return { ...form, amount, split: Object.fromEntries(lines.map((line) => [line.orderId, typed(line.amount)])) };
}

export function withLine(form: PaymentForm, orderId: number, amount: string): PaymentForm {
  return { ...form, split: { ...form.split, [orderId]: amount }, byHand: true };
}

/** What of the money is for no order, by what is typed so far. */
export function leftAsCredit({ amount, split }: PaymentForm): number {
  const read = (text: string) => centavos(readPrice(text) ?? 0);
  return Math.max(0, Object.values(split).reduce((left, line) => left - read(line), read(amount))) / 100;
}

/* eslint-disable @typescript-eslint/no-unused-vars */
export const validate = (form: PaymentForm, now: Date): { ok: true; input: Unkeyed } | { ok: false; errors: PaymentErrors } => notBuilt();
export const recordPayment = async (api: Pick<Verbs, "get" | "post">, key: SaveKey, target: PaymentTarget, input: Unkeyed): Promise<PaymentSave> => notBuilt();
/* eslint-enable @typescript-eslint/no-unused-vars */
