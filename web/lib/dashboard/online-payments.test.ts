import { describe, expect, it } from "vitest";
import type { OnlinePaymentsView, OrderOnlinePaymentView, OrderView } from "../api-types";
import { ApiError, type Verbs } from "./api";
import { checkNow, connect, connectionFailure, connectionNotes, connectionText, disconnect, keyProblem, readConnection, sessionText } from "./online-payments";
import type { Get } from "./paging";

// Plan PI17: the business's PayMongo account on Settings (C-W1), and an online payment on its order's page (C-W3).

// Made here, so that no file holds what looks like a key.
const testKey = `sk_${"test"}_${"a".repeat(24)}`;
const liveKey = `sk_${"live"}_${"b".repeat(24)}`;

const refused = (status: number, more: { detail?: string; errors?: Record<string, string> } = {}) => new ApiError({ status, ...more });
const RELOAD = "Online payments are not available yet. Reload and try again.";

/** An API that gives one answer, a thrown one as a failure, and keeps what it was asked. */
function api(answer: unknown) {
  const asked: unknown[][] = [];
  const answers = async (...request: unknown[]) => {
    asked.push(request);
    if (answer instanceof Error) throw answer;
    return answer;
  };
  return { asked, get: answers as Get, put: answers as Verbs["put"], post: answers as Verbs["post"], delete: answers as Verbs["delete"] };
}

const connection = (more: Partial<OnlinePaymentsView> = {}): OnlinePaymentsView => ({ available: true, state: "test", connectedAt: "2027-01-01T02:00:00Z", ...more });

describe("what is wrong with a typed key", () => {
  it("is nothing for a test key and for a live one", () => {
    for (const key of [testKey, liveKey, `sk_${"test"}_${"a".repeat(8)}`, `sk_${"test"}_${"a".repeat(192)}`]) expect(keyProblem(key)).toBeNull();
  });

  it("is that the public key is the other one", () => {
    expect(keyProblem(`pk_${"test"}_${"a".repeat(24)}`)).toBe("This is the public key. Enter the secret key, which starts with sk_");
  });

  it.each([
    ["nothing", ""],
    ["blanks", "   "],
    ["201 characters", `sk_${"test"}_${"a".repeat(193)}`],
    ["a public key of 201 characters", `pk_${"test"}_${"a".repeat(193)}`],
    ["another prefix", `sk_other_${"a".repeat(24)}`],
    ["a space inside", `sk_${"test"}_${"a".repeat(8)} ${"a".repeat(8)}`],
    ["a space after it", `${testKey} `],
    ["7 characters after the prefix", `sk_${"test"}_${"a".repeat(7)}`],
  ])("is its form for %s, and the message does not repeat it", (_what, typed) => {
    expect(keyProblem(typed)).toBe("Enter the secret key as PayMongo shows it, starting with sk_test_ or sk_live_");
  });
});

describe("how the account stands", () => {
  it("says the mode and the day it was connected, in Manila", () => {
    expect(connectionText(connection())).toBe("Connected in test mode since Fri, 1 Jan 2027");
    expect(connectionText(connection({ state: "live", connectedAt: "2027-01-01T16:30:00Z" }))).toBe("Connected in live mode since Sat, 2 Jan 2027");
  });

  it("says that there is none, and that a lost key is connected again", () => {
    expect(connectionText(connection({ state: "none", connectedAt: null }))).toBe("No PayMongo account is connected, so resellers cannot pay online.");
    expect(connectionText(connection({ state: "unreadable" }))).toBe(
      "The stored key can no longer be read, so resellers cannot pay online. Connect again, with the same key or another, then press “Check now” on the orders whose online payment is not confirmed.",
    );
  });

  it("says that the server cannot keep a key, whatever is stored", () => {
    for (const state of ["none", "unreadable"] as const) expect(connectionText(connection({ available: false, state }))).toBe("Online payments are not set up on this server, so no account can be connected.");
  });

  // T23
  it("tells how to mend it only of an account that is connected", () => {
    for (const state of ["test", "live"] as const) expect(connectionNotes({ state }).join("\n")).toMatch(/switch the webhook on again in PayMongo[^]+“Check now”[^]+can be deleted there[^]+another PayMongo account/);
    for (const state of ["none", "unreadable"] as const) expect(connectionNotes({ state })).toEqual([]);
  });
});

describe("reading the account", () => {
  it("asks for it, and takes no answer that was cut off, which is read as {}", async () => {
    const { get, asked } = api(connection());
    expect(await readConnection(get)).toEqual(connection());
    expect(asked).toEqual([["/settings/online-payments"]]);
    await expect(readConnection(api({}).get)).rejects.toThrow("The answer does not hold the account");
  });

  it("says Reload on the 404 of an older API, nothing on the way to sign-in, else to try again", () => {
    expect(connectionFailure(refused(404, { detail: "Not Found" }))).toBe(RELOAD);
    expect(connectionFailure(refused(401))).toBeNull();
    expect(connectionFailure(refused(502))).toBe("Could not load online payments, try again");
    expect(connectionFailure(new TypeError("Failed to fetch"))).toBe("Could not load online payments, try again");
  });
});

describe("connecting an account", () => {
  const of = (answer: unknown) => connect(api(answer), testKey);

  it("sends the key, and gives the account as it is now", async () => {
    const { put, asked } = api(connection());
    expect(await connect({ put }, testKey)).toEqual({ kind: "saved", connection: connection() });
    expect(asked).toEqual([["/settings/online-payments", { secretKey: testKey }]]);
  });

  it("says under the field, in the API's words, why a key is not accepted", async () => {
    expect(await of(refused(422, { errors: { secretKey: "PayMongo did not accept this key" } }))).toEqual({ kind: "refused", errors: { secretKey: "PayMongo did not accept this key" } });
  });

  it("says to try again when PayMongo does not answer, and what the API says of itself", async () => {
    const detail = "PayMongo could not confirm this key. Nothing was changed. Try again.";
    expect(await of(refused(503, { detail }))).toEqual({ kind: "refused", errors: { form: detail } });
    expect(await of(refused(503))).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    expect(await of(refused(502, { detail: "Bad gateway" }))).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    expect(await of({})).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
  });

  it("says Reload on the 404 of an older API, that only the owner may, and nothing on the way to sign-in", async () => {
    expect(await of(refused(404))).toEqual({ kind: "refused", errors: { form: RELOAD } });
    expect(await of(refused(403))).toEqual({ kind: "refused", errors: { form: "Only the owner can do this" } });
    expect(await of(refused(401))).toEqual({ kind: "refused", errors: {} });
  });

  it("repeats the key in no message", async () => {
    for (const status of [401, 403, 404, 422, 500, 502, 503]) expect(JSON.stringify(await of(refused(status)))).not.toContain(testKey);
  });
});

describe("disconnecting it", () => {
  const none = connection({ state: "none", connectedAt: null });

  it("sends nothing but the request, and gives the account as it is now", async () => {
    const asked: unknown[][] = [];
    const remove = (async (...request: unknown[]) => (asked.push(request), none)) as Verbs["delete"];
    expect(await disconnect({ delete: remove })).toEqual({ kind: "saved", connection: none });
    expect(asked).toEqual([["/settings/online-payments"]]);
  });

  it("says Reload on the 404 of an older API, and to try again on a failure", async () => {
    expect(await disconnect(api(refused(404)))).toEqual({ kind: "refused", errors: { form: RELOAD } });
    expect(await disconnect(api(refused(503)))).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    expect(await disconnect(api({}))).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
  });
});

// C-W3
describe("a payment that a reseller started", () => {
  const started = (state: OrderOnlinePaymentView["state"]) => ({ onlinePayment: { state, amount: 1250, startedAt: "2027-01-01T02:00:00Z" } });

  it("is said with its amount and when it was started, until it is confirmed", () => {
    expect(sessionText(started("open"))).toBe("Online payment of ₱1,250.00 started Fri, 1 Jan 2027, 10:00, not confirmed");
  });

  it("is said to have recorded nothing when it was a test", () => {
    expect(sessionText(started("test_paid"))).toBe("Test payment of ₱1,250.00 came, started Fri, 1 Jan 2027, 10:00. No money moved and nothing was recorded.");
  });

  it("is nothing for an order without one, and for one of an older API", () => {
    expect(sessionText({ onlinePayment: null })).toBeNull();
    expect(sessionText({})).toBeNull();
  });
});

// C-W3
describe("Check now", () => {
  const order = (onlinePayment: OrderOnlinePaymentView | null) => ({ id: 41, number: 12, onlinePayment }) as OrderView;
  const open = order({ state: "open", amount: 1250, startedAt: "2027-01-01T02:00:00Z" });
  const of = (answer: unknown) => checkNow(api(answer), { id: 41 });

  it("has PayMongo asked, and says when it is not paid yet", async () => {
    const { post, asked } = api(open);
    expect(await checkNow({ post }, { id: 41 })).toEqual({ kind: "asked", order: open, message: "PayMongo was asked just now: not paid yet" });
    expect(asked).toEqual([["/orders/41/online-payment/check"]]);
  });

  it("says that none is awaited any more when it was paid or ended, and leaves a test payment to the order", async () => {
    expect(await of(order(null))).toEqual({ kind: "asked", order: order(null), message: "No online payment is awaited any more" });
    const test = order({ state: "test_paid", amount: 1250, startedAt: "2027-01-01T02:00:00Z" });
    expect(await of(test)).toEqual({ kind: "asked", order: test, message: null });
  });

  it.each([
    [409, "PayMongo was asked less than a minute ago. Try again shortly."],
    [409, "PayMongo does not know this payment under the key now stored."],
    [503, "PayMongo no longer accepts the stored key. The owner replaces it in Settings."],
    [503, "PayMongo's answer was not understood. Nothing was changed."],
  ])("says in the API's words why there is no answer, on a %i: %s", async (status, detail) => {
    expect(await of(refused(status, { detail }))).toEqual({ kind: "refused", message: detail });
  });

  it("says Reload on the 404 of an older API, nothing on the way to sign-in, else to try again", async () => {
    expect(await of(refused(404))).toEqual({ kind: "refused", message: RELOAD });
    expect(await of(refused(401))).toEqual({ kind: "refused", message: null });
    for (const failure of [refused(503), refused(500, { detail: "The request could not be completed" }), new TypeError("Failed to fetch"), {}]) {
      expect(await of(failure)).toEqual({ kind: "refused", message: "Could not check, try again" });
    }
  });
});
