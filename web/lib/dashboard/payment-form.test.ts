import { describe, expect, it } from "vitest";
import type { OpenReceivableView, ReceivableView } from "../api-types";
import { forOrder, forReseller, leftAsCredit, newPayment, proposeSplit, withAmount, withLine, type PaymentForm } from "./payment-form";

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
});
