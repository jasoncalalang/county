import type { OpenReceivableView, OrderSummaryView, PaymentInput, PaymentLineInput, PaymentMethod, PaymentView, ReceivableView } from "../api-types";
import { manilaDate } from "../format";
import type { Verbs } from "./api";
import { sendSave } from "./conflicts";
import { fieldErrors, hasStatus, isUnanswered, unexpectedFailure } from "./errors";
import { NOT_THERE, readReceivable } from "./payments";
import { day } from "./reports";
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

type PayableOrder = Pick<OrderSummaryView, "id" | "number" | "resellerId" | "deliveryDate" | "status" | "total" | "amountPaid" | "amountDue">;

/** The bounds of the API, with its messages. */
const MAX_AMOUNT = 9_999_999_999.99;
const MAX_ORDERS = 50;
const MAX_REFERENCE = 60;
const MAX_NOTE = 200;
const BACK_DAYS = 365;
const MAY_BE_SAVED = "An earlier save may have gone through: close this and check the payments before saving again.";

const centavos = (pesos: number): number => Math.round(pesos * 100);

/** An optional leading ₱, then digits with commas only as thousands separators, then decimals. */
const AMOUNT = /^(?:₱\s*)?(-?(?:\d{1,3}(?:,\d{3})+|\d+))(?:\.(\d+))?$/;

/** An amount of pesos as typed, or what is wrong with it. */
function readAmount(text: string): { amount: number; problem?: undefined } | { amount: null; problem: string } {
  const [, whole, decimals = ""] = AMOUNT.exec(text.trim()) ?? [];
  if (whole === undefined) return { amount: null, problem: "Enter an amount" };
  const amount = Number(`${whole.replace(/,/g, "")}.${decimals}`);
  if (amount <= 0) return { amount: null, problem: "Use an amount above 0" };
  if (amount > MAX_AMOUNT) return { amount: null, problem: `Use at most ${MAX_AMOUNT}` };
  if (decimals.replace(/0+$/, "").length > 2) return { amount: null, problem: "Use up to 2 decimal places" };
  return { amount };
}

/** What is typed so far, and 0 for what is no amount. */
const soFar = (text: string): number => readAmount(text).amount ?? 0;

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
  return { resellerId, orders, starts: null, propose: (amount) => proposeSplit(amount, orders), again: forReseller };
}

/** Money for one order, delivered or not. An API of before payments does not say what is left of it. */
export function forOrder({ id, number, resellerId, deliveryDate, status, total, amountPaid = 0, amountDue = total }: PayableOrder): PaymentTarget {
  const order = { id, number, deliveryDate, status: status as OpenReceivableView["status"], total, amountPaid, amountDue };
  const target: PaymentTarget = {
    resellerId,
    orders: [order],
    starts: amountDue,
    propose: (amount) => share(amount, [order]),
    again: ({ orders, moreOrders }) => {
      const now = orders.find((each) => each.id === id);
      if (now) return forOrder({ ...now, resellerId });
      // The answer names 200 orders: it can owe and not be among them.
      return moreOrders ? target : null;
    },
  };
  return target;
}

const typed = (pesos: number): string => pesos.toFixed(2);

export function newPayment(target: PaymentTarget, now: Date): PaymentForm {
  const form: PaymentForm = { target, amount: "", method: "", reference: "", note: "", paidOn: manilaDate(now), split: {}, byHand: false };
  return target.starts === null ? form : withAmount(form, typed(target.starts));
}

/** The form with another amount, shared again unless a person changed how. */
export function withAmount(form: PaymentForm, amount: string): PaymentForm {
  if (form.byHand) return { ...form, amount };
  const lines = form.target.propose(soFar(amount));
  return { ...form, amount, split: Object.fromEntries(lines.map((line) => [line.orderId, typed(line.amount)])) };
}

/** The form over what is owed now, its amount shared again unless a person changed how. */
export function withTarget(form: PaymentForm, target: PaymentTarget): PaymentForm {
  return withAmount({ ...form, target }, form.amount);
}

export function withLine(form: PaymentForm, orderId: number, amount: string): PaymentForm {
  return { ...form, split: { ...form.split, [orderId]: amount }, byHand: true };
}

/** The most characters, as the API says it, or nothing wrong. */
const tooLong = (text: string, most: number): string | undefined => (text.length > most ? `Use at most ${most} characters` : undefined);

function dayProblem(paidOn: string, now: Date): string | undefined {
  const [paid, today] = [day(paidOn), day(manilaDate(now))!];
  if (paid === null) return "Enter a day";
  if (paid > today) return "Use today or an earlier day";
  return paid < today - BACK_DAYS ? `Use a day of the last ${BACK_DAYS}` : undefined;
}

/** What is wrong with what an order is given. */
function lineProblem({ number, amountDue }: OpenReceivableView, text: string): string | undefined {
  const { amount, problem } = readAmount(text);
  if (amount === null) return problem;
  return amount > amountDue ? `Order ${number} has ${typed(amountDue)} left to pay` : undefined;
}

/** The lines that have an amount, and what is wrong with each. */
function readSplit({ target, split }: PaymentForm): { allocations: PaymentLineInput[]; lines: Record<number, string> } {
  const allocations: PaymentLineInput[] = [];
  const lines: Record<number, string> = {};
  for (const order of target.orders) {
    const text = split[order.id] ?? "";
    if (!text.trim()) continue;
    const problem = lineProblem(order, text);
    if (problem) lines[order.id] = problem;
    allocations.push({ orderId: order.id, amount: soFar(text) });
  }
  return { allocations, lines };
}

/** What of the money is for no order, by what is typed so far: the amount less the lines that would be sent. */
export function leftAsCredit(form: PaymentForm): number {
  return Math.max(0, readSplit(form).allocations.reduce((left, line) => left - centavos(line.amount), centavos(soFar(form.amount)))) / 100;
}

/** What is wrong with the lines together. */
function splitProblem(amount: number, allocations: PaymentLineInput[]): string | undefined {
  if (allocations.length > MAX_ORDERS) return `Use at most ${MAX_ORDERS} orders`;
  const sum = allocations.reduce((all, line) => all + centavos(line.amount), 0);
  return sum > centavos(amount) ? "The lines come to more than the payment" : undefined;
}

/** The request of the form as typed, or what is wrong with it. */
export function validate(form: PaymentForm, now: Date): { ok: true; input: Unkeyed } | { ok: false; errors: PaymentErrors } {
  const { method, paidOn } = form;
  const [reference, note] = [form.reference.trim(), form.note.trim()];
  const { amount, problem } = readAmount(form.amount);
  const { allocations, lines } = readSplit(form);
  const errors: PaymentErrors = Object.fromEntries(
    Object.entries({
      amount: problem,
      method: method ? undefined : "Choose how it was paid",
      reference: tooLong(reference, MAX_REFERENCE),
      note: tooLong(note, MAX_NOTE),
      paidOn: dayProblem(paidOn, now),
      allocations: amount === null ? undefined : splitProblem(amount, allocations),
      lines: Object.keys(lines).length ? lines : undefined,
    }).filter(([, message]) => message !== undefined),
  );
  if (amount === null || !method || Object.keys(errors).length) return { ok: false, errors };
  return { ok: true, input: { amount, method, reference, note, paidOn, allocations } };
}

/** Records it under the form's one key, which only a success ends: no press of one form records it twice. */
export async function recordPayment(api: Pick<Verbs, "get" | "post">, key: SaveKey, target: PaymentTarget, input: Unkeyed): Promise<PaymentSave> {
  const send = async () => {
    try {
      const payment = await api.post<PaymentView>(`/resellers/${target.resellerId}/payments`, { ...input, idempotencyKey: key.current() });
      // A body that was cut off is read as {}. The next press gets the whole answer, under the same key.
      if (!payment.id) throw new Error("The answer does not hold the payment");
      return payment;
    } catch (error) {
      if (isUnanswered(error)) key.unanswered();
      throw error;
    }
  };
  const outcome = await sendSave(send, {
    again: () => readReceivable(api.get, target.resellerId),
    over: () => null,
    moved: () => null,
    rule: (sentence) => (key.mayBeSaved() ? `${sentence}. ${MAY_BE_SAVED}` : sentence),
  });
  switch (outcome.kind) {
    case "saved":
      key.settled();
      return { kind: "saved", payment: outcome.result };
    case "failed":
      return { kind: "refused", errors: paymentFailure(outcome.error, input) };
    default: {
      const now = target.again(outcome.now);
      return now ? { kind: "changed", target: now, message: outcome.message } : { kind: "over", message: outcome.message };
    }
  }
}

const FORM_FIELDS = ["amount", "method", "reference", "note", "paidOn", "allocations"] as const;

/** What a refused save shows; nothing for a 401, already on its way to sign-in. */
function paymentFailure(error: unknown, { allocations }: Unkeyed): PaymentErrors {
  if (hasStatus(error, 404)) return { form: NOT_THERE };
  const fields = fieldErrors(error);
  if (!fields) {
    const form = unexpectedFailure(error);
    return form ? { form } : {};
  }
  const errors: PaymentErrors = {};
  for (const [name, message] of Object.entries(fields)) {
    const line = allocations[Number(/^allocations\[(\d+)\]\.\w+$/.exec(name)?.[1])];
    const field = FORM_FIELDS.find((each) => each === name);
    if (line) errors.lines = { ...errors.lines, [line.orderId]: message };
    else if (field) errors[field] = message;
    else errors.form ??= message;
  }
  return errors;
}
