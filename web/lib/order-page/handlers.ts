// Request handling for the reseller routes under app/order. Kept apart from the route files so
// the tests can pass a fake fetch.
import type { CatalogView, LineItem, Problem } from "../api-types";
import { findItem, itemKey, lineItem, sellingUnitsOf, type SoldAs } from "../items";
import { parseQuantity } from "../quantity";
import { resellerApi, type Fetch } from "./api";
import { payable } from "./offer";
import { paymentSection } from "./pay-render";
import { base, htmlResponse, inactive, orderId, PRICE_LIST_CACHE, redirect } from "./response";
import {
  confirmCancelPage,
  confirmDeclinePage,
  confirmationPage,
  orderingClosed,
  priceListPage,
  quotePage,
  unavailablePage,
  type FormState,
} from "./render";

const CLOSED_MESSAGE = "Ordering is closed. Your order was not placed.";

/** Messages that depend on the fresh price list, which the page reads anyway. */
type LateErrors = (catalog: CatalogView) => FormState["errors"];

const itemsOf = (catalog: CatalogView) => catalog.products.flatMap(sellingUnitsOf);

/** What was refused, on the rows of the price list as it is now: only a row still on it can carry a link. */
function onRows(state: FormState, catalog: CatalogView): FormState {
  const items = itemsOf(catalog);
  const errors = state.errors.map(({ message, key }) => ({ message, key: key && findItem(items, key)?.key }));
  return { ...state, errors };
}

/** What is wrong with a typed quantity, naming the unit it is of while that is on the price list. */
const quantityMessage = (error: string, item?: SoldAs) => (item ? `${item.name}: ${error}.` : `${error}.`);

export async function showPriceList(token: string, fetchImpl?: Fetch, state?: FormState, late?: LateErrors): Promise<Response> {
  const api = resellerApi(fetchImpl);
  const [catalog, quotes] = await Promise.all([api.catalog(token), api.quotes(token)]);
  if (!catalog.ok) return catalog.status === 404 ? inactive() : htmlResponse(unavailablePage(token), 503);
  // The price list still works when the quotes cannot be read; they are left out.
  const offers = quotes.ok ? quotes.body : [];
  if (state && late) state = { ...state, errors: [...state.errors, ...late(catalog.body)] };
  if (state) state = onRows(state, catalog.body);
  const page = priceListPage(token, catalog.body, crypto.randomUUID(), state, offers);
  return state?.errors.length ? htmlResponse(page, 422) : htmlResponse(page, 200, PRICE_LIST_CACHE);
}

/** The line a refusal's field error is about, by its place among those sent or quoted. */
const lineOf = (path: string) => {
  const line = /^lines\[(\d+)\]/.exec(path);
  return line ? Number(line[1]) : undefined;
};

/** The field errors of a refusal as sentences, by line; one that names no line comes first. */
function fieldErrors(problem: Problem): { line?: number; message: string }[] {
  return Object.entries(problem.errors ?? {})
    .map(([path, message]) => ({ line: lineOf(path), message: message.endsWith(".") ? message : `${message}.` }))
    .sort((a, b) => (a.line ?? -1) - (b.line ?? -1));
}

export async function placeOrder(token: string, form: FormData, fetchImpl?: Fetch): Promise<Response> {
  const api = resellerApi(fetchImpl);
  // The units say which rows take decimals; the API applies the same rule again.
  const catalog = await api.catalog(token);
  if (!catalog.ok) return catalog.status === 404 ? inactive() : htmlResponse(unavailablePage(token), 503);
  const items = itemsOf(catalog.body);
  const note = String(form.get("note") ?? "").slice(0, 500);
  const idempotencyKey = String(form.get("idempotencyKey") ?? "");
  const quantities: Record<string, string> = {};
  const errors: FormState["errors"] = [];
  const lines: (LineItem & { quantity: number })[] = [];
  for (const [name, value] of form.entries()) {
    // `qs7` is selling unit 7. Nothing else is a quantity: `q3` was product 3 on pages from before
    // selling units, and is not selling unit 3.
    const key = /^q(s\d+)$/.exec(name)?.[1];
    if (!key) continue;
    const typed = String(value).trim();
    quantities[key] = typed;
    const item = findItem(items, key);
    const parsed = parseQuantity(typed, item?.fractional);
    if ("error" in parsed) errors.push({ key, message: quantityMessage(parsed.error, item) });
    else if (parsed.quantity !== null) lines.push({ ...lineItem(key), quantity: parsed.quantity });
  }
  const again = (more: FormState["errors"], late?: LateErrors) =>
    showPriceList(token, fetchImpl, { quantities, note, errors: [...errors, ...more] }, late);

  if (errors.length) return again([]);
  if (lines.length === 0) return again([{ message: "Add at least one product." }]);
  if (!/^[0-9a-f-]{36}$/i.test(idempotencyKey)) return again([{ message: "Please place your order again." }]);

  const placed = await api.place(token, { lines, note: note || undefined, idempotencyKey });
  if (placed.ok) return redirect(`${base(token)}/orders/${placed.body.id}`);
  if (placed.status === 404) {
    // A selling unit that is not in this business is also a 404; tell the two apart by the token.
    const catalog = await api.catalog(token);
    if (!catalog.ok) return inactive();
    return again([{ message: "Some products are no longer available." }]);
  }
  if (placed.status === 422) {
    // Field errors are keyed by JSON path into what was sent, e.g. `lines[1].sellingUnitId`:
    // "Tocino is no longer available". A deactivated product is gone from the fresh price
    // list, so its message stands in the error block with a link only when the row remains.
    const fields = fieldErrors(placed.problem);
    if (!fields.length)
      // No field to blame: say it is closed when the fresh price list, read for the page, is.
      return again([], (fresh) => [{ message: orderingClosed(fresh) ? CLOSED_MESSAGE : "Please check your order and place it again." }]);
    return again(
      fields.map(({ line, message }) => {
        const sent = line === undefined ? undefined : lines[line];
        return { message, key: sent && itemKey(sent) };
      }),
    );
  }
  if (placed.status === 409) return again([{ message: "Please check your order and place it again." }]);
  return htmlResponse(unavailablePage(token), 503);
}

interface ShowOrder {
  /** Why what was asked of the order was refused, and the status of that. */
  notice?: string;
  status?: number;
  /** How long the page waits for what PayMongo says of a payment, in milliseconds. */
  checkLimit?: number;
}

export async function showOrder(token: string, rawId: string, fetchImpl?: Fetch, { notice, status, checkLimit }: ShowOrder = {}): Promise<Response> {
  const id = orderId(rawId);
  if (id === null) return inactive();
  const api = resellerApi(fetchImpl);
  const read = await api.order(token, id);
  if (!read.ok) return read.status === 404 ? inactive() : htmlResponse(unavailablePage(token), 503);
  const { order, offer } = await payable(api, token, read.body, checkLimit);
  const payment = paymentSection(token, order, offer);
  if (order.status !== "delivered") return htmlResponse(confirmationPage(token, order, { notice, payment }), status);
  const report = await api.report(token, id);
  // No report is a 404; any other failure leaves the report out rather than the order.
  const known = report.ok ? report.body : report.status === 404 ? null : undefined;
  return htmlResponse(confirmationPage(token, order, { notice, payment, report: known }), status);
}

export async function cancelOrder(token: string, rawId: string, form: FormData, fetchImpl?: Fetch): Promise<Response> {
  const id = orderId(rawId);
  if (id === null) return inactive();
  const api = resellerApi(fetchImpl);
  const back = form.get("back") === "list" ? "list" : "order";
  const target = back === "list" ? base(token) : `${base(token)}/orders/${id}`;

  const current = await api.order(token, id);
  if (!current.ok) return current.status === 404 ? inactive() : htmlResponse(unavailablePage(token), 503);
  if (form.get("confirmed") !== "yes") return htmlResponse(confirmCancelPage(token, current.body, back));

  const cancelled = await api.cancel(token, id);
  if (cancelled.ok) return redirect(target);
  if (cancelled.status === 409) {
    const now = await api.order(token, id);
    if (now.ok && now.body.status === "cancelled") return redirect(target);
    if (now.ok)
      return htmlResponse(
        confirmationPage(
          token,
          now.body,
          { notice: `Order #${now.body.number} is ${now.body.status}. Contact your supplier to change it.` },
        ),
        409,
      );
  }
  if (cancelled.status === 404) return inactive();
  return htmlResponse(unavailablePage(token), 503);
}

const quoteBase = (token: string, id: number) => `${base(token)}/quotes/${id}`;

/** The quote page with a fresh key, or the page a failed read calls for. */
async function renderQuote(token: string, id: number, fetchImpl?: Fetch, notices: string[] = [], status = 200): Promise<Response> {
  const api = resellerApi(fetchImpl);
  const [catalog, quote] = await Promise.all([api.catalog(token), api.quote(token, id)]);
  if (!catalog.ok) return catalog.status === 404 ? inactive() : htmlResponse(unavailablePage(token), 503);
  if (!quote.ok) return quote.status === 404 ? inactive() : htmlResponse(unavailablePage(token), 503);
  const page = quotePage(token, catalog.body, quote.body, crypto.randomUUID(), notices);
  // Like the price list, an untouched quote page may come back from the back/forward cache, so
  // that Back and accept again reuses its key and returns the same order.
  return htmlResponse(page, status, notices.length ? "no-store" : PRICE_LIST_CACHE);
}

export async function showQuote(token: string, rawId: string, fetchImpl?: Fetch): Promise<Response> {
  const id = orderId(rawId);
  if (id === null) return inactive();
  return renderQuote(token, id, fetchImpl);
}

export async function acceptQuote(token: string, rawId: string, form: FormData, fetchImpl?: Fetch): Promise<Response> {
  const id = orderId(rawId);
  if (id === null) return inactive();
  const key = String(form.get("idempotencyKey") ?? "");
  if (!/^[0-9a-f-]{36}$/i.test(key)) return renderQuote(token, id, fetchImpl, ["Please accept the quote again."], 422);

  const accepted = await resellerApi(fetchImpl).accept(token, id, key);
  if (accepted.ok) return redirect(`${base(token)}/orders/${accepted.body.id}`);
  if (accepted.status === 404) return inactive();
  if (accepted.status === 409 || accepted.status === 422) {
    // More than is available of some of its lines: it stays open, to accept once there is enough.
    const short = new Set(fieldErrors(accepted.problem).flatMap(({ line, message }) => (line === undefined ? [] : [message])));
    if (short.size) return renderQuote(token, id, fetchImpl, ["Your order was not placed.", ...short], 422);
    // Expired, declined or withdrawn since the page was shown, or a spent key: show it as it is now.
    return renderQuote(token, id, fetchImpl, ["This quote can no longer be accepted."], 409);
  }
  return htmlResponse(unavailablePage(token), 503);
}

export async function declineQuote(token: string, rawId: string, form: FormData, fetchImpl?: Fetch): Promise<Response> {
  const id = orderId(rawId);
  if (id === null) return inactive();
  const api = resellerApi(fetchImpl);
  const current = await api.quote(token, id);
  if (!current.ok) return current.status === 404 ? inactive() : htmlResponse(unavailablePage(token), 503);
  if (form.get("confirmed") !== "yes") return htmlResponse(confirmDeclinePage(token, current.body));

  const declined = await api.decline(token, id);
  if (declined.ok) return redirect(quoteBase(token, id));
  if (declined.status === 404) return inactive();
  if (declined.status === 409) {
    const now = await api.quote(token, id);
    if (now.ok && now.body.status === "declined") return redirect(quoteBase(token, id));
    return renderQuote(token, id, fetchImpl, ["This quote can no longer be declined."], 409);
  }
  return htmlResponse(unavailablePage(token), 503);
}
