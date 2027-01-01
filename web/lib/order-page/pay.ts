// Paying an order online from its reseller's link (plan PI17). Kept apart from handlers.ts.
import { resellerApi, type Fetch } from "./api";
import { showOrder } from "./handlers";
import { paymentReturnPage } from "./pay-render";
import { htmlResponse, inactive, orderId, redirect } from "./response";

const NOT_NOW = "Online payment is not available right now";

/** Sends the payer to where the order is paid, or shows the order with why it cannot be paid. */
export async function payOnline(token: string, rawId: string, fetchImpl?: Fetch): Promise<Response> {
  const id = orderId(rawId);
  if (id === null) return inactive();
  const started = await resellerApi(fetchImpl).pay(token, id).catch(() => null);
  if (started?.ok && started.body.checkoutUrl) return redirect(started.body.checkoutUrl);
  if (started?.status === 404) return inactive();
  const refused = started && !started.ok && (started.status === 409 || started.status === 503) ? started : null;
  return showOrder(token, rawId, fetchImpl, { notice: refused?.problem.detail ?? NOT_NOW, status: refused?.status ?? 503 });
}

export const paymentReturn = (): Response => htmlResponse(paymentReturnPage());
