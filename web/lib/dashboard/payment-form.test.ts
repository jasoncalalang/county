import { describe, expect, it } from "vitest";
import type { OpenReceivableView, ReceivableView } from "../api-types";
import { ApiError, type Verbs } from "./api";
import { forOrder, forReseller, leftAsCredit, newPayment, proposeSplit, recordPayment, validate, withAmount, withLine, withTarget, type PaymentForm } from "./payment-form";
import { saveKey } from "./stock-forms";

// Plan PI16: the form that records what a reseller paid.

/** 10:00 on Thursday 31 December 2026 in Manila. */
const NOW = new Date("2026-12-31T02:00:00Z");

const order = (number: number, amountDue: number, deliveryDate: string, more: Partial<OpenReceivableView> = {}): OpenReceivableView => ({
  id: number + 100,
  number,
  deliveryDate,
  status: "delivered",
  total: amountDue,
  amountPaid: 0,
  amountDue,
  ...more,
});
const first = order(3, 1000, "2026-12-28");
const second = order(5, 500, "2026-12-29");
const third = order(4, 300, "2026-12-29");
const notYet = order(6, 700, "2026-12-01", { status: "placed" });
const receivable = (orders: OpenReceivableView[], moreOrders = false): ReceivableView => ({ resellerId: 7, owed: 1800, credit: 0, orders, moreOrders });
const ofReseller = (orders = [first, third, second, notYet]) => newPayment(forReseller(receivable(orders)), NOW);

// B-W3
describe("what the money is proposed for", () => {
  it("is the delivered orders by delivery date then number, until it is used up", () => {
    expect(proposeSplit(1400, [second, notYet, third, first])).toEqual([
      { orderId: 103, amount: 1000 },
      { orderId: 104, amount: 300 },
      { orderId: 105, amount: 100 },
    ]);
    expect(proposeSplit(400, [second, third, first])).toEqual([{ orderId: 103, amount: 400 }]);
  });

  it("is never more than an order owes, and never an order that is not delivered", () => {
    expect(proposeSplit(9000, [first, notYet])).toEqual([{ orderId: 103, amount: 1000 }]);
    expect(proposeSplit(9000, [notYet, order(8, 50, "2026-12-01", { status: "confirmed" })])).toEqual([]);
  });

  it("is a number of centavos: 0.3 less 0.1 is not 0.2 in binary", () => {
    expect(proposeSplit(0.3, [order(1, 0.1, "2026-12-01"), order(2, 5, "2026-12-02")])).toEqual([
      { orderId: 101, amount: 0.1 },
      { orderId: 102, amount: 0.2 },
    ]);
  });

  it("is 50 orders at most, as a payment may cover", () => {
    const many = Array.from({ length: 60 }, (_, i) => order(i + 1, 1, "2026-12-01"));
    expect(proposeSplit(60, many)).toHaveLength(50);
  });
});

describe("the form of a reseller", () => {
  it("starts empty, on today in Manila, with every order that owes", () => {
    const form = ofReseller();
    expect(form).toMatchObject({ amount: "", method: "", reference: "", note: "", paidOn: "2026-12-31", split: {}, byHand: false });
    expect(form.target).toMatchObject({ resellerId: 7, orders: [first, third, second, notYet] });
    // 00:30 on 1 January in Manila is still December in UTC.
    expect(newPayment(forReseller(receivable([])), new Date("2026-12-31T16:30:00Z")).paidOn).toBe("2027-01-01");
  });

  it("shares the amount as it is typed", () => {
    const typed = withAmount(ofReseller(), "1,250.50");
    expect(typed).toMatchObject({ amount: "1,250.50", split: { 103: "1000.00", 104: "250.50" } });
    expect(withAmount(typed, "400").split).toEqual({ 103: "400.00" });
    for (const nothing of ["", "abc", "0", "-5"]) expect(withAmount(typed, nothing).split).toEqual({});
  });

  it("keeps a split that was changed by hand, whatever the amount is then", () => {
    const changed = withLine(withAmount(ofReseller(), "1300"), 104, "150");
    expect(changed).toMatchObject({ split: { 103: "1000.00", 104: "150" }, byHand: true });
    expect(withAmount(changed, "1500")).toMatchObject({ amount: "1500", split: { 103: "1000.00", 104: "150" } });
  });

  describe("over what is owed now", () => {
    const left = order(5, 200, "2026-12-29", { total: 500, amountPaid: 300 });
    const now = forReseller(receivable([left, order(8, 900, "2026-12-30")]));

    it("shares the amount again, as when it is typed", () => {
      const form = withTarget({ ...withAmount(ofReseller(), "1500"), note: "by Ramon" }, now);
      expect(form).toMatchObject({ target: now, amount: "1500", note: "by Ramon", split: { 105: "200.00", 108: "900.00" }, byHand: false });
      expect(form.split).not.toHaveProperty("103");
      expect(leftAsCredit(form)).toBe(400);
    });

    it("keeps a split that was changed by hand", () => {
      const changed = withLine(withAmount(ofReseller(), "1500"), 105, "150");
      expect(withTarget(changed, now)).toEqual({ ...changed, target: now });
    });
  });
});

describe("the form of one order", () => {
  const placed = { id: 106, number: 6, resellerId: 7, deliveryDate: "2027-01-02", status: "placed" as const, total: 700, amountPaid: 200, amountDue: 500 };

  it("starts with what the order owes, for that order alone, delivered or not", () => {
    const form = newPayment(forOrder(placed), NOW);
    expect(form).toMatchObject({ amount: "500.00", split: { 106: "500.00" } });
    expect(form.target.resellerId).toBe(7);
    expect(form.target.orders).toEqual([{ id: 106, number: 6, deliveryDate: "2027-01-02", status: "placed", total: 700, amountPaid: 200, amountDue: 500 }]);
    expect(withAmount(form, "120").split).toEqual({ 106: "120.00" });
    expect(withAmount(form, "900").split).toEqual({ 106: "500.00" });
  });

  it("goes by the total of an order of an API of before payments", () => {
    const { amountPaid, amountDue, ...older } = placed;
    expect([amountPaid, amountDue]).toEqual([200, 500]);
    expect(newPayment(forOrder(older), NOW).amount).toBe("700.00");
  });
});

describe("what is left as credit", () => {
  const typed = (amount: string, split: Record<number, string>): PaymentForm => ({ ...ofReseller(), amount, split });

  it("is the amount less the lines, and never below 0", () => {
    expect(leftAsCredit(typed("1500", { 103: "1000", 104: "300" }))).toBe(200);
    expect(leftAsCredit(typed("0.3", { 103: "0.1" }))).toBe(0.2);
    expect(leftAsCredit(typed("1500", {}))).toBe(1500);
    expect(leftAsCredit(typed("100", { 103: "250" }))).toBe(0);
  });

  it("counts what cannot be read as nothing", () => {
    expect(leftAsCredit(typed("abc", { 103: "100" }))).toBe(0);
    expect(leftAsCredit(typed("100", { 103: "x", 104: "" }))).toBe(100);
  });

  it("is what is for no order that is listed: the line of one that is gone is not sent", () => {
    const form = { ...typed("1300", { 103: "1000", 104: "300" }), target: forReseller(receivable([third])) };
    expect(validate({ ...form, method: "cash" }, NOW)).toMatchObject({ ok: true, input: { amount: 1300, allocations: [{ orderId: 104, amount: 300 }] } });
    expect(leftAsCredit(form)).toBe(1000);
  });
});

// B-W2
describe("what the form reads", () => {
  const form = (more: Partial<PaymentForm> = {}): PaymentForm => ({ ...ofReseller(), amount: "1500", method: "gcash", split: { 103: "1000", 104: "300", 105: "" }, ...more });
  const errorsOf = (more: Partial<PaymentForm>, now = NOW) => {
    const read = validate(form(more), now);
    return read.ok ? null : read.errors;
  };

  it("is the payment and the lines that have an amount", () => {
    expect(validate(form({ amount: "₱1,500.50", reference: " GC-1 ", note: " by Ramon " }), NOW)).toEqual({
      ok: true,
      input: {
        amount: 1500.5,
        method: "gcash",
        reference: "GC-1",
        note: "by Ramon",
        paidOn: "2026-12-31",
        allocations: [
          { orderId: 103, amount: 1000 },
          { orderId: 104, amount: 300 },
        ],
      },
    });
  });

  it("may be for no order: a deposit", () => {
    expect(validate(form({ split: {} }), NOW)).toMatchObject({ ok: true, input: { amount: 1500, allocations: [] } });
  });

  it("asks for an amount within the API's bounds", () => {
    const amount = (text: string) => errorsOf({ amount: text, split: {} })?.amount;
    for (const none of ["", "  ", "abc", "1e400", "1,50", "."]) expect(amount(none), none).toBe("Enter an amount");
    for (const low of ["0", "0.00", "-5"]) expect(amount(low), low).toBe("Use an amount above 0");
    for (const high of ["10000000000", "9,999,999,999.991", "99999999999999999999"]) expect(amount(high), high).toBe("Use at most 9999999999.99");
    for (const fine of ["0.001", "12.345"]) expect(amount(fine), fine).toBe("Use up to 2 decimal places");
    expect(errorsOf({ amount: "0.01", split: {} })).toBeNull();
    expect(errorsOf({ amount: "9999999999.99", split: {} })).toBeNull();
    expect(errorsOf({ amount: "12.500", split: {} })).toBeNull();
  });

  it("asks how the money came", () => {
    expect(errorsOf({ method: "" })).toEqual({ method: "Choose how it was paid" });
  });

  it("holds 60 characters of a reference and 200 of a note", () => {
    expect(errorsOf({ reference: "x".repeat(60), note: "x".repeat(200) })).toBeNull();
    expect(errorsOf({ reference: "x".repeat(61), note: "x".repeat(201) })).toEqual({ reference: "Use at most 60 characters", note: "Use at most 200 characters" });
  });

  it("asks for a day in Manila, today or one of the 365 before", () => {
    // 00:30 on 1 January 2027 in Manila.
    const night = new Date("2026-12-31T16:30:00Z");
    for (const none of ["", "31/12/2026", "2026-02-30"]) expect(errorsOf({ paidOn: none }, night)).toEqual({ paidOn: "Enter a day" });
    expect(errorsOf({ paidOn: "2027-01-01" }, night)).toBeNull();
    expect(errorsOf({ paidOn: "2027-01-02" }, night)).toEqual({ paidOn: "Use today or an earlier day" });
    expect(errorsOf({ paidOn: "2026-01-01" }, night)).toBeNull();
    expect(errorsOf({ paidOn: "2025-12-31" }, night)).toEqual({ paidOn: "Use a day of the last 365" });
  });

  it("says under its order what is wrong with a line", () => {
    expect(errorsOf({ split: { 103: "x", 104: "0", 105: "1.005" } })?.lines).toEqual({ 103: "Enter an amount", 104: "Use an amount above 0", 105: "Use up to 2 decimal places" });
    expect(errorsOf({ split: { 104: "300.01" } })).toEqual({ lines: { 104: "Order 4 has 300.00 left to pay" } });
  });

  it("has lines that come to no more than the amount, over 50 orders at most", () => {
    expect(errorsOf({ amount: "1300", split: { 103: "1000", 104: "300" } })).toBeNull();
    expect(errorsOf({ amount: "1299.99", split: { 103: "1000", 104: "300" } })).toEqual({ allocations: "The lines come to more than the payment" });
    const many = Array.from({ length: 51 }, (_, i) => order(i + 1, 1, "2026-12-01"));
    const split = Object.fromEntries(many.map(({ id }) => [id, "1"]));
    expect(validate({ ...form({ amount: "60", split }), target: forReseller(receivable(many)) }, NOW)).toEqual({ ok: false, errors: { allocations: "Use at most 50 orders" } });
  });

  it("leaves out what was typed for an order that is not listed any more", () => {
    expect(validate(form({ split: { 103: "1000", 999: "x" } }), NOW)).toMatchObject({ ok: true, input: { allocations: [{ orderId: 103, amount: 1000 }] } });
  });
});

describe("recording a payment", () => {
  const refused = (status: number, more: { detail?: string; errors?: Record<string, string> } = {}) => new ApiError({ status, ...more });
  const target = forReseller(receivable([first, third]));
  const input = { amount: 1500, method: "gcash" as const, reference: "", note: "", paidOn: "2026-12-31", allocations: [{ orderId: 103, amount: 1000 }, { orderId: 104, amount: 300 }] };
  const payment = { id: 31, amount: 1500 };
  const NOT_THERE = "Payments are not available yet, or this record no longer exists. Reload and try again.";

  /** An API that gives each answer in turn, a thrown one as a failure, and keeps what it was asked. */
  function api(...answers: unknown[]) {
    const asked: { path: string; body?: { idempotencyKey?: string } }[] = [];
    const answer = async (path: string, body?: { idempotencyKey?: string }) => {
      asked.push(body ? { path, body } : { path });
      const next = answers.shift();
      if (next instanceof Error) throw next;
      return next;
    };
    return { asked, get: answer as Verbs["get"], post: answer as Verbs["post"], keys: () => asked.flatMap(({ body }) => (body ? [body.idempotencyKey] : [])) };
  }
  const keys = () => {
    let next = 0;
    return saveKey(() => `key-${(next += 1)}`);
  };

  it("sends what was read, with the form's key", async () => {
    const calls = api(payment);
    expect(await recordPayment(calls, keys(), target, input)).toEqual({ kind: "saved", payment });
    expect(calls.asked).toEqual([{ path: "/resellers/7/payments", body: { ...input, idempotencyKey: "key-1" } }]);
  });

  it("keeps the key until an answer says what was saved: after a 502, a 422 and an answer cut off", async () => {
    const calls = api(refused(502), refused(422, { errors: { amount: "Enter an amount" } }), {}, payment, payment);
    const key = keys();
    for (let press = 0; press < 5; press += 1) await recordPayment(calls, key, target, input);
    expect(calls.keys()).toEqual(["key-1", "key-1", "key-1", "key-1", "key-2"]);
  });

  it("says to try again when it is not known what it did", async () => {
    for (const unknown of [refused(502), new TypeError("Failed to fetch"), {}]) {
      expect(await recordPayment(api(unknown), keys(), target, input)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    }
    expect(await recordPayment(api(refused(401)), keys(), target, input)).toEqual({ kind: "refused", errors: {} });
  });

  it("puts a refusal under its field, a line's under its order", async () => {
    const errors = {
      amount: "a",
      method: "m",
      reference: "r",
      note: "n",
      paidOn: "p",
      allocations: "l",
      "allocations[1].amount": "of order 4",
      "allocations[0].orderId": "This order is of another reseller",
      idempotencyKey: "k",
    };
    expect(await recordPayment(api(refused(422, { errors })), keys(), target, input)).toEqual({
      kind: "refused",
      errors: { amount: "a", method: "m", reference: "r", note: "n", paidOn: "p", allocations: "l", lines: { 103: "This order is of another reseller", 104: "of order 4" }, form: "k" },
    });
  });

  it("says Reload on a 404, which an API of before payments answers", async () => {
    expect(await recordPayment(api(refused(404)), keys(), target, input)).toEqual({ kind: "refused", errors: { form: NOT_THERE } });
  });

  const lessLeft = refused(409, { detail: "Order 3 has 300.00 left to pay" });

  it("reads again what is owed after a 409, says why, and goes on under the same key", async () => {
    const now = receivable([order(3, 300, "2026-12-28", { total: 1000, amountPaid: 700 })]);
    const calls = api(lessLeft, now, payment);
    const key = keys();
    const save = await recordPayment(calls, key, target, input);
    expect(save).toMatchObject({ kind: "changed", message: "Order 3 has 300.00 left to pay", target: { resellerId: 7, orders: now.orders } });
    expect(calls.asked[1]).toEqual({ path: "/resellers/7/receivable" });
    await recordPayment(calls, key, target, input);
    expect(calls.keys()).toEqual(["key-1", "key-1"]);
  });

  it("warns after a 409 when an earlier press had no answer: it may have been saved", async () => {
    const calls = api(refused(502), refused(409, { detail: "Idempotency key already used" }), receivable([first]));
    const key = keys();
    await recordPayment(calls, key, target, input);
    expect(await recordPayment(calls, key, target, { ...input, amount: 1600 })).toMatchObject({
      kind: "changed",
      message: "Idempotency key already used. An earlier save may have gone through: close this and check the payments before saving again.",
    });
  });

  it("is refused when what is owed cannot be read again", async () => {
    expect(await recordPayment(api(lessLeft, refused(502)), keys(), target, input)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
  });

  describe("of one order", () => {
    const one = forOrder({ id: 103, number: 3, resellerId: 7, deliveryDate: "2026-12-28", status: "delivered", total: 1000, amountPaid: 0, amountDue: 1000 });
    const ofOne = { ...input, allocations: [{ orderId: 103, amount: 1000 }] };

    it("goes by what that order owes now, and by no other", async () => {
      const now = order(3, 300, "2026-12-28", { total: 1000, amountPaid: 700 });
      const save = await recordPayment(api(lessLeft, receivable([now, third])), keys(), one, ofOne);
      expect(save).toMatchObject({ kind: "changed", target: { resellerId: 7, orders: [now] } });
    });

    it("is over when that order owes nothing any more", async () => {
      const cancelled = refused(409, { detail: "Order 3 is cancelled" });
      expect(await recordPayment(api(cancelled, receivable([third])), keys(), one, ofOne)).toEqual({ kind: "over", message: "Order 3 is cancelled" });
    });

    it("stays as it is when more orders owe than the answer names, and that one is not there", async () => {
      expect(await recordPayment(api(lessLeft, receivable([third], true)), keys(), one, ofOne)).toMatchObject({ kind: "changed", target: { orders: one.orders } });
    });
  });
});
