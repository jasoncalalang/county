// What an order's page knows of paying it online (plan PI17), read for it from the API.
import type { LinkOrderView, OnlineOfferView } from "../api-types";
import type { resellerApi, Result } from "./api";

/** How long the page waits for what PayMongo says of a payment, in milliseconds (ADR 0027, 8). */
const CHECK_LIMIT = 2000;

/** What was answered, or null for a refusal, for no answer and for one without what it always holds: it was cut off. */
async function answered<T>(asked: Promise<Result<T>>, held: keyof T): Promise<T | null> {
  const result = await asked.catch(() => null);
  return result?.ok && result.body[held] !== undefined ? result.body : null;
}

/** An order, and what can be paid online of it: null when that is not known. */
export interface Payable {
  order: LinkOrderView;
  offer: OnlineOfferView | null;
}

/**
 * While a payment is not confirmed yet, each look at its order has PayMongo asked for it. What is late or fails leaves
 * the page as it was. Once nothing is awaited any more, the order is read again: the check may have recorded the payment.
 */
export async function payable(api: ReturnType<typeof resellerApi>, token: string, order: LinkOrderView, limit = CHECK_LIMIT): Promise<Payable> {
  const offer = await answered(api.offer(token, order.id), "waiting");
  if (!offer?.waiting) return { order, offer };
  const checked = await answered(api.checkPayment(token, order.id, AbortSignal.timeout(limit)), "waiting");
  if (!checked || checked.waiting) return { order, offer: checked ?? offer };
  return { order: (await answered(api.order(token, order.id), "id")) ?? order, offer: checked };
}
