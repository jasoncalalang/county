import type { OnlinePaymentsInput, OnlinePaymentsView, OrderView } from "../api-types";
import { formatLongDate, formatLongDateTime, formatMoney, manilaDate } from "../format";
import type { Verbs } from "./api";
import { fieldErrors, hasStatus, TRY_AGAIN, unexpectedFailure } from "./errors";
import type { Get } from "./paging";

// Online payments (plan PI17): the business's PayMongo account on Settings, and what a reseller started to pay on its order.

/** What an API of before online payments answers. */
const NOT_THERE = "Online payments are not available yet. Reload and try again.";

const KEY_MAX = 200;
const SECRET_KEY = /^sk_(test|live)_[A-Za-z0-9]{8,}$/;

/** What is wrong with a typed key by its form, in the API's words, or null. It never repeats what was typed. */
export function keyProblem(typed: string): string | null {
  if (typed.length <= KEY_MAX) {
    if (SECRET_KEY.test(typed)) return null;
    if (typed.startsWith("pk_")) return "This is the public key. Enter the secret key, which starts with sk_";
  }
  return "Enter the secret key as PayMongo shows it, starting with sk_test_ or sk_live_";
}

/** What the owner is told before they give a key. */
export const KEY_NOTES = [
  "The secret key is of your business's own PayMongo account and can act on the whole of it. It is kept sealed and is never shown again.",
  "A PayMongo account of the type Individual has test keys only. Real payments need a registered business.",
  "With a test key resellers see “test mode”, no money moves and nothing is recorded.",
];

const MENDING = [
  "If payments stop showing, switch the webhook on again in PayMongo, then press “Check now” on the order. Connecting the same key again changes nothing, unless this page says that the key can no longer be read.",
  "If you make a new secret key in PayMongo, replace it here.",
  "The webhook in use is the one made the last time that connecting succeeded. An older one with /api/webhooks/paymongo/ in its address that PayMongo reports as failing can be deleted there. But if another key failed to connect since, connect that key first: until then the older webhook may be the one in use.",
  "If the one in use was deleted, disconnect and connect again, then press “Check now” on the orders still not confirmed.",
  "After a change to another PayMongo account, an order whose online payment was already started is paid another way.",
];

const connected = (state: OnlinePaymentsView["state"]): boolean => state === "test" || state === "live";

/** What to do when it goes wrong, of an account that is connected (ADR 0027, 5 and 9). */
export const connectionNotes = ({ state }: Pick<OnlinePaymentsView, "state">): string[] => (connected(state) ? MENDING : []);

/** How the account stands. */
export function connectionText({ available, state, connectedAt }: OnlinePaymentsView): string {
  if (!available) return "Online payments are not set up on this server, so no account can be connected.";
  if (state === "none") return "No PayMongo account is connected, so resellers cannot pay online.";
  if (state === "unreadable") {
    return "The stored key can no longer be read, so resellers cannot pay online. Connect again, with the same key or another, then press “Check now” on the orders whose online payment is not confirmed.";
  }
  return `Connected in ${state} mode${connectedAt ? ` since ${formatLongDate(manilaDate(new Date(connectedAt)))}` : ""}`;
}

const PATH = "/settings/online-payments";

/** A body that was cut off is read as {}. */
function whole(connection: OnlinePaymentsView): OnlinePaymentsView {
  if (!connection.state) throw new Error("The answer does not hold the account");
  return connection;
}

export const readConnection = async (get: Get): Promise<OnlinePaymentsView> => whole(await get<OnlinePaymentsView>(PATH));

/** What to say when the account does not load, or null when the screen is on its way to sign-in. */
export function connectionFailure(error: unknown): string | null {
  if (hasStatus(error, 404)) return NOT_THERE;
  return hasStatus(error, 401) ? null : "Could not load online payments, try again";
}

/** What a press of "Connect", "Replace key" or "Disconnect" came to. */
export type ConnectionSave = { kind: "saved"; connection: OnlinePaymentsView } | { kind: "refused"; errors: { secretKey?: string; form?: string } };

/** What is said of a refusal: nothing, when the screen is on its way to sign-in. */
const said = (form: string | null): ConnectionSave => ({ kind: "refused", errors: form ? { form } : {} });

async function saved(save: () => Promise<OnlinePaymentsView>): Promise<ConnectionSave> {
  try {
    return { kind: "saved", connection: whole(await save()) };
  } catch (error) {
    if (hasStatus(error, 404)) return said(NOT_THERE);
    // PayMongo did not answer, or this server keeps no keys: the API says which.
    if (hasStatus(error, 503)) return said(error.problem.detail ?? TRY_AGAIN);
    const secretKey = fieldErrors(error)?.secretKey;
    return secretKey ? { kind: "refused", errors: { secretKey } } : said(unexpectedFailure(error));
  }
}

/** Connects the account the key is of, in the place of the one before. */
export const connect = (api: Pick<Verbs, "put">, secretKey: string): Promise<ConnectionSave> =>
  saved(() => api.put<OnlinePaymentsView>(PATH, { secretKey } satisfies OnlinePaymentsInput));

export const disconnect = (api: Pick<Verbs, "delete">): Promise<ConnectionSave> => saved(() => api.delete<OnlinePaymentsView>(PATH));

/** What is said of a payment that a reseller started, or null when there is none. */
export function sessionText({ onlinePayment }: Pick<OrderView, "onlinePayment">): string | null {
  if (!onlinePayment) return null;
  const { state, amount, startedAt } = onlinePayment;
  const started = `started ${formatLongDateTime(startedAt)}`;
  return state === "test_paid"
    ? `Test payment of ${formatMoney(amount)} came, ${started}. No money moved and nothing was recorded.`
    : `Online payment of ${formatMoney(amount)} ${started}, not confirmed`;
}

/** Whether its reseller started a payment that is not confirmed yet: PayMongo can be asked for it. */
export const isAwaited = ({ onlinePayment }: Pick<OrderView, "onlinePayment">): boolean => onlinePayment?.state === "open";

/** What a press of "Check now" came to: the order as it then is, and what to say of it. */
export type PaymentCheck = { kind: "asked"; order: OrderView; message: string | null } | { kind: "refused"; message: string | null };

/** What to say of the order once PayMongo was asked. Of a test payment that came, the order itself says it. */
function answered(order: OrderView): string | null {
  if (isAwaited(order)) return "PayMongo was asked just now: not paid yet";
  return order.onlinePayment ? null : "No online payment is awaited any more";
}

/** Has PayMongo asked for it. The message says what came of it, or why it was not asked. */
export async function checkNow(api: Pick<Verbs, "post">, { id }: Pick<OrderView, "id">): Promise<PaymentCheck> {
  try {
    const order = await api.post<OrderView>(`/orders/${id}/online-payment/check`);
    // A body that was cut off is read as {}.
    if (!order.id) throw new Error("The answer does not hold the order");
    return { kind: "asked", order, message: answered(order) };
  } catch (error) {
    if (hasStatus(error, 404)) return { kind: "refused", message: NOT_THERE };
    if (hasStatus(error, 401)) return { kind: "refused", message: null };
    return { kind: "refused", message: (hasStatus(error, 409, 503) && error.problem.detail) || "Could not check, try again" };
  }
}
