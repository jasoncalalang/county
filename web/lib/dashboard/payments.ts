import type { OrderSummaryView, PaymentMethod, PaymentStatus, PaymentView, ReceivableView } from "../api-types";
import type { Verbs } from "./api";
import type { Get } from "./paging";
import type { Read } from "./stock-forms";

// What resellers paid and owe, as the dashboard says it (plan PI16).

/** What a reseller owes less their credit, and what to call it. */
export interface Balance {
  label: "Owes" | "In credit" | "Settled";
  amount: number;
}

export type VoidSave = { kind: "saved"; payment: PaymentView } | { kind: "refused"; errors: { reason?: string; form?: string } };

const notBuilt = (): never => {
  throw new Error("Not built");
};

/* eslint-disable @typescript-eslint/no-unused-vars */
export const METHODS: { method: PaymentMethod; label: string }[] = [];
export const REASON_MAX = 200;
export const paymentState = (order: Pick<OrderSummaryView, "paid" | "paymentStatus">): PaymentStatus => notBuilt();
export const balanceOf = (owed: number | null | undefined, credit: number | null | undefined): Balance | null => notBuilt();
export const methodLabel = (method: PaymentMethod): string => notBuilt();
export const voidReason = (typed: string): Read<string> => notBuilt();
export const readReceivable = async (get: Get, resellerId: number | string): Promise<ReceivableView> => notBuilt();
export const paymentsFailure = (error: unknown): string | null => notBuilt();
export const voidPayment = async (api: Pick<Verbs, "post">, payment: Pick<PaymentView, "id">, reason: string): Promise<VoidSave> => notBuilt();
/* eslint-enable @typescript-eslint/no-unused-vars */
