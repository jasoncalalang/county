// What the reseller's pages say of paying online (plan PI17).
import type { LinkOrderView, OnlineOfferView } from "../api-types";
import { formatMoney } from "../format";
import { html, type Html } from "./html";
import { orderPath, page } from "./render";

/** The button to pay what an order owes, and that a payment is awaited. Nothing when the offer is not known. */
export function paymentSection(token: string, order: LinkOrderView, offer: OnlineOfferView | null): Html | "" {
  if (!offer) return "";
  // Of an order that was paid otherwise or cancelled, nothing that is paid online would show here.
  const awaited = offer.waiting && !order.paid && order.status !== "cancelled";
  return html`${awaited ? html`<p>If you have paid, it shows here within a few minutes.</p>` : ""}${
    offer.offered && offer.amount !== null
      ? html`<form method="post" action="${orderPath(token, order.id)}/pay"><p><button class="primary" type="submit">Pay ${formatMoney(offer.amount)} online${offer.test ? " (test mode: no money moves)" : ""}</button></p></form>
<p class="small">You pay by QR Ph, from GCash, Maya or your bank's app.</p>`
      : ""
  }`;
}

/** Where the payer comes back to, paid or not. Its address holds no link, so that PayMongo is told none (ADR 0027, 4). */
export function paymentReturnPage(): string {
  return page(
    "Back to your order",
    html`<div class="center"><h1>To see your order, open the link your supplier sent you.</h1><p>If you have paid, it shows there within a few minutes.</p></div>`,
    false,
  );
}
