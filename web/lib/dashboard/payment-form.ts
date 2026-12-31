import type { OpenReceivableView, OrderSummaryView, PaymentLineInput, PaymentMethod, ReceivableView } from "../api-types";

// The form that records what a reseller paid (plan PI16): what it holds, and how it proposes what the
// money is for.

/** What a payment can be for: the orders the form lists, and how it proposes to share the money among them. */
export interface PaymentTarget {
  resellerId: number;
  orders: OpenReceivableView[];
  /** What the amount starts as. */
  starts: number | null;
  propose: (amount: number) => PaymentLineInput[];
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

type PayableOrder = Pick<OrderSummaryView, "id" | "number" | "resellerId" | "deliveryDate" | "status" | "total" | "amountPaid" | "amountDue">;

const notBuilt = (): never => {
  throw new Error("Not built");
};

/* eslint-disable @typescript-eslint/no-unused-vars */
export const proposeSplit = (amount: number, orders: OpenReceivableView[]): PaymentLineInput[] => notBuilt();
export const forReseller = (receivable: ReceivableView): PaymentTarget => notBuilt();
export const forOrder = (order: PayableOrder): PaymentTarget => notBuilt();
export const newPayment = (target: PaymentTarget, now: Date): PaymentForm => notBuilt();
export const withAmount = (form: PaymentForm, amount: string): PaymentForm => notBuilt();
export const withLine = (form: PaymentForm, orderId: number, amount: string): PaymentForm => notBuilt();
export const leftAsCredit = (form: PaymentForm): number => notBuilt();
/* eslint-enable @typescript-eslint/no-unused-vars */
