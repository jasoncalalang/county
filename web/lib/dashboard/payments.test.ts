import { describe, expect, it } from "vitest";
import type { PaymentView } from "../api-types";
import { ApiError, type Verbs } from "./api";
import type { Get } from "./paging";
import { applyCredit, balanceOf, canVoid, methodLabel, METHODS, offersCredit, paymentSaid, paymentsFailure, paymentState, readReceivable, voidNote, voidPayment, voidReason } from "./payments";
import { saveKey } from "./stock-forms";

// Plan PI16, B-W1, B-W5, C-W1 and C-W2: how an order and a reseller stand, how a payment reads, its void, and the use of credit.

const refused = (status: number, more: { detail?: string; errors?: Record<string, string> } = {}) => new ApiError({ status, ...more });
const NOT_THERE = "Payments are not available yet, or this record no longer exists. Reload and try again.";

/** An API that gives each answer in turn, a thrown one as a failure, and keeps what it was asked. */
function api(...answers: unknown[]) {
  const asked: unknown[][] = [];
  const answer = async (...request: unknown[]) => {
    asked.push(request);
    const next = answers.shift();
    if (next instanceof Error) throw next;
    return next;
  };
  return { asked, get: answer as Get, post: answer as Verbs["post"] };
}

describe("how an order stands", () => {
  it("is what the API says of its payments", () => {
    expect(paymentState({ paid: false, paymentStatus: "unpaid" })).toBe("unpaid");
    expect(paymentState({ paid: false, paymentStatus: "part_paid" })).toBe("part_paid");
    expect(paymentState({ paid: true, paymentStatus: "paid" })).toBe("paid");
  });

  it("is the mark alone from an API of before payments", () => {
    expect(paymentState({ paid: true })).toBe("paid");
    expect(paymentState({ paid: false })).toBe("unpaid");
  });
});

describe("a reseller's balance", () => {
  it("is what they owe less their credit", () => {
    expect(balanceOf(1500, 0)).toEqual({ label: "Owes", amount: 1500 });
    expect(balanceOf(1500, 200.5)).toEqual({ label: "Owes", amount: 1299.5 });
    expect(balanceOf(0, 200)).toEqual({ label: "In credit", amount: 200 });
    expect(balanceOf(100, 350)).toEqual({ label: "In credit", amount: 250 });
    expect(balanceOf(0, 0)).toEqual({ label: "Settled", amount: 0 });
    expect(balanceOf(500, 500)).toEqual({ label: "Settled", amount: 0 });
  });

  it("is a number of centavos: 0.3 less 0.1 is not 0.2 in binary", () => {
    expect(balanceOf(0.3, 0.1)).toEqual({ label: "Owes", amount: 0.2 });
  });

  it("is not known when the API sent no figures", () => {
    expect(balanceOf(undefined, undefined)).toBeNull();
    expect(balanceOf(null, null)).toBeNull();
  });
});

describe("how money came", () => {
  it("has a name for each of the six", () => {
    expect(METHODS.map(({ method, label }) => [method, label])).toEqual([
      ["cash", "Cash"],
      ["gcash", "GCash"],
      ["maya", "Maya"],
      ["bank_transfer", "Bank transfer"],
      ["cheque", "Cheque"],
      ["other", "Other"],
    ]);
    expect(methodLabel("bank_transfer")).toBe("Bank transfer");
    expect(methodLabel("gcash")).toBe("GCash");
  });
});

describe("the reason of a void", () => {
  it("is trimmed, and is asked for", () => {
    expect(voidReason("  Typed twice ")).toEqual({ ok: true, input: "Typed twice" });
    for (const blank of ["", "   "]) expect(voidReason(blank)).toEqual({ ok: false, errors: { reason: "Enter a reason" } });
  });

  it("holds 200 characters", () => {
    expect(voidReason("x".repeat(200))).toEqual({ ok: true, input: "x".repeat(200) });
    expect(voidReason("x".repeat(201))).toEqual({ ok: false, errors: { reason: "Use at most 200 characters" } });
  });
});

describe("reading what a reseller owes", () => {
  const receivable = { resellerId: 7, owed: 500, credit: 0, orders: [], moreOrders: false };

  it("asks for it by their id", async () => {
    const { get, asked } = api(receivable);
    expect(await readReceivable(get, 7)).toEqual(receivable);
    expect(asked).toEqual([["/resellers/7/receivable"]]);
  });

  it("keeps an id from the address inside its place in the path", async () => {
    const { get, asked } = api(receivable);
    await readReceivable(get, "7/../8");
    expect(asked).toEqual([["/resellers/7%2F..%2F8/receivable"]]);
  });

  it("fails on an answer that was cut off, which is read as {}", async () => {
    await expect(readReceivable(api({}).get, 7)).rejects.toThrow("The answer does not hold what is owed");
  });

  it("says Reload on a 404, which an API of before payments answers", async () => {
    const failure = await readReceivable(api(refused(404, { detail: "Not found" })).get, 7).catch(paymentsFailure);
    expect(failure).toBe(NOT_THERE);
  });

  it("says to try again otherwise, and nothing on the way to sign-in", () => {
    expect(paymentsFailure(refused(502))).toBe("Could not load payments, try again");
    expect(paymentsFailure(new TypeError("Failed to fetch"))).toBe("Could not load payments, try again");
    expect(paymentsFailure(refused(401))).toBeNull();
  });
});

describe("voiding a payment", () => {
  const voided = { id: 31, voided: { reason: "Typed twice", at: "2026-12-31T02:00:00Z", byName: "Nena Santos" } };

  it("sends the reason, and gives the payment as it is now", async () => {
    const { post, asked } = api(voided);
    expect(await voidPayment({ post }, { id: 31 }, "Typed twice")).toEqual({ kind: "saved", payment: voided });
    expect(asked).toEqual([["/payments/31/void", { reason: "Typed twice" }]]);
  });

  it("says Reload on a 404, which an API of before payments answers", async () => {
    expect(await voidPayment(api(refused(404)), { id: 31 }, "x")).toEqual({ kind: "refused", errors: { form: NOT_THERE } });
  });

  it("says what is wrong under the reason, that only the owner may, or to try again", async () => {
    const of = (answer: unknown) => voidPayment(api(answer), { id: 31 }, "x");
    expect(await of(refused(422, { errors: { reason: "Enter a reason" } }))).toEqual({ kind: "refused", errors: { reason: "Enter a reason" } });
    expect(await of(refused(403))).toEqual({ kind: "refused", errors: { form: "Only the owner can do this" } });
    expect(await of(refused(502))).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    expect(await of(refused(401))).toEqual({ kind: "refused", errors: {} });
  });

  it("does not take an answer that was cut off, which is read as {}, for a void", async () => {
    expect(await voidPayment(api({}), { id: 31 }, "x")).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
  });
});

describe("using credit", () => {
  const order = { id: 104, number: 4 };
  /** The keys of a page, k1 first. */
  const keys = () => {
    let last = 0;
    return saveKey(() => `k${++last}`);
  };

  it("is offered beside an order that owes, while the reseller has some", () => {
    expect(offersCredit({ credit: 200 }, { amountDue: 350 })).toBe(true);
    expect(offersCredit({ credit: 0.01 }, { amountDue: 0.01 })).toBe(true);
    expect(offersCredit({ credit: 0 }, { amountDue: 350 })).toBe(false);
    expect(offersCredit({ credit: 200 }, { amountDue: 0 })).toBe(false);
  });

  it("asks for it on the order, with a key and no amount: the API says how much", async () => {
    const { post, asked } = api({ id: 104, amountDue: 150 });
    expect(await applyCredit({ post }, keys(), order)).toEqual({ kind: "used", message: "Credit used on order #4" });
    expect(asked).toEqual([["/orders/104/credit", { idempotencyKey: "k1" }]]);
  });

  it("keeps its key until it is known that it was used, so no press uses it twice", async () => {
    const key = keys();
    // No answer, a failed server, one cut off, which is read as {}, and one refused before the key was read.
    const { post, asked } = api(new TypeError("Failed to fetch"), refused(502), {}, refused(422), { id: 104 }, { id: 104 });
    for (let press = 1; press <= 4; press++) expect(await applyCredit({ post }, key, order)).toEqual({ kind: "refused", message: "Could not save, try again" });
    for (let press = 5; press <= 6; press++) expect(await applyCredit({ post }, key, order)).toMatchObject({ kind: "used" });
    expect(asked.map(([, body]) => (body as { idempotencyKey: string }).idempotencyKey)).toEqual(["k1", "k1", "k1", "k1", "k1", "k2"]);
  });

  it("says in the API's words why an order takes none", async () => {
    const of = (answer: unknown) => applyCredit(api(answer), keys(), order);
    expect(await of(refused(409, { detail: "This reseller has no credit" }))).toEqual({ kind: "refused", message: "This reseller has no credit" });
    expect(await of(refused(409))).toEqual({ kind: "refused", message: "Could not save, try again" });
  });

  it("says Reload on a 404, which the API of before it answers, and nothing on the way to sign-in", async () => {
    expect(await applyCredit(api(refused(404)), keys(), order)).toEqual({ kind: "refused", message: NOT_THERE });
    expect(await applyCredit(api(refused(401)), keys(), order)).toEqual({ kind: "refused", message: null });
  });
});

describe("a payment in a list", () => {
  const payment = (more: Partial<PaymentView> = {}): PaymentView => ({
    id: 31,
    resellerId: 7,
    amount: 1500,
    method: "gcash",
    reference: "GC-1",
    note: "",
    paidOn: "2026-12-30",
    recordedAt: "2026-12-31T02:00:00Z",
    recordedByName: "Ramon Cruz",
    recordedByRole: "staff",
    unapplied: 200,
    allocations: [
      { orderId: 103, orderNumber: 3, amount: 1000, counted: true, at: "2026-12-31T02:00:00Z" },
      { orderId: 104, orderNumber: 4, amount: 300, counted: true, at: "2026-12-31T02:00:00Z" },
    ],
    voided: null,
    ...more,
  });

  it("says how much came, how, on which day, for what, and who recorded it when", () => {
    expect(paymentSaid(payment())).toEqual({
      amount: "₱1,500.00",
      method: "GCash",
      day: "Wed, 30 Dec 2026",
      split: ["₱1,000.00 for order #3", "₱300.00 for order #4", "₱200.00 is credit"],
      who: "Recorded Thu, 31 Dec 2026, 10:00 by Ramon Cruz (staff)",
      voided: null,
    });
  });

  it("names no credit when all of it is for an order, and one that is for none is credit whole", () => {
    expect(paymentSaid(payment({ unapplied: 0 })).split).toEqual(["₱1,000.00 for order #3", "₱300.00 for order #4"]);
    expect(paymentSaid(payment({ unapplied: 1500, allocations: [] })).split).toEqual(["₱1,500.00 is credit"]);
  });

  it("says of an order that was cancelled that its money is credit now", () => {
    const [line] = payment().allocations;
    expect(paymentSaid(payment({ amount: 1000, unapplied: 1000, allocations: [{ ...line, counted: false }] })).split).toEqual(["₱1,000.00 for order #3, cancelled", "₱1,000.00 is credit"]);
  });

  // C-W2, T23
  it("says who used credit and when, who need not be who recorded the payment", () => {
    const line = { orderId: 107, orderNumber: 7, amount: 500, counted: true, at: "2027-01-05T06:10:00Z", byName: "Ana", byRole: "staff" } as const;
    const said = (...allocations: PaymentView["allocations"]) => paymentSaid(payment({ recordedByName: "Nena Santos", recordedByRole: "owner", unapplied: 0, allocations }));
    expect(said({ ...line, orderNumber: 4, at: "2026-12-31T02:00:00Z", counted: false, byName: null, byRole: null }, line)).toMatchObject({
      split: ["₱500.00 for order #4, cancelled", "₱500.00 for order #7, credit used Tue, 5 Jan 2027, 14:10 by Ana (staff)"],
      who: "Recorded Thu, 31 Dec 2026, 10:00 by Nena Santos (owner)",
    });
    expect(said({ ...line, counted: false }).split).toEqual(["₱500.00 for order #7, cancelled, credit used Tue, 5 Jan 2027, 14:10 by Ana (staff)"]);
    expect(said({ ...line, byName: null }, { ...line, byName: null, byRole: "owner" }).split).toEqual([
      "₱500.00 for order #7, credit used Tue, 5 Jan 2027, 14:10 by Staff",
      "₱500.00 for order #7, credit used Tue, 5 Jan 2027, 14:10 by Owner",
    ]);
  });

  it("says who voided it and when, and calls none of its orders cancelled", () => {
    const voided = { reason: "Typed twice", at: "2026-12-31T03:00:00Z", byName: "Nena Santos" };
    const allocations = payment().allocations.map((line) => ({ ...line, counted: false }));
    expect(paymentSaid(payment({ unapplied: 0, allocations, voided }))).toMatchObject({
      split: ["₱1,000.00 for order #3", "₱300.00 for order #4"],
      voided: "Voided Thu, 31 Dec 2026, 11:00 by Nena Santos (owner)",
    });
    expect(paymentSaid(payment({ voided: { ...voided, byName: null } })).voided).toBe("Voided Thu, 31 Dec 2026, 11:00 by Owner");
  });

  // Plan PI17, C-W3, T26: PayMongo wrote it, in the owner's name.
  it("came online when the API says so, as PayMongo names it, and was then recorded by nobody", () => {
    const online = (onlineChannel: string | null) => paymentSaid(payment({ method: "other", recordedByName: "Nena Santos", recordedByRole: "owner", online: true, onlineChannel }));
    expect(online("qrph")).toMatchObject({ method: "Paid online (QR Ph)", who: "Recorded Thu, 31 Dec 2026, 10:00" });
    expect(online(null)).toMatchObject({ method: "Paid online", who: "Recorded Thu, 31 Dec 2026, 10:00" });
    expect(online("<b>x</b>").method).toBe("Paid online (<b>x</b>)");
    expect(online("constructor").method).toBe("Paid online (constructor)");
  });

  it("names its recorder when it did not, also as an older API sends it", () => {
    const who = "Recorded Thu, 31 Dec 2026, 10:00 by Ramon Cruz (staff)";
    expect(paymentSaid(payment({ method: "other", online: false, onlineChannel: null }))).toMatchObject({ method: "Other", who });
    expect(paymentSaid(payment({ method: "other" }))).toMatchObject({ method: "Other", who });
  });

  it("is not refunded by its void when it came online", () => {
    expect(voidNote(payment({ online: true }))).toBe("This does not refund the money at PayMongo.");
    expect(voidNote(payment({ online: false }))).toBeNull();
    expect(voidNote(payment())).toBeNull();
  });

  it("can be voided by the owner, once", () => {
    expect(canVoid("owner", payment())).toBe(true);
    expect(canVoid("staff", payment())).toBe(false);
    expect(canVoid(null, payment())).toBe(false);
    expect(canVoid("owner", payment({ voided: { reason: "x", at: "2026-12-31T03:00:00Z", byName: null } }))).toBe(false);
  });
});
