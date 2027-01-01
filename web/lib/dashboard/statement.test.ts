import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import type { StatementView } from "../api-types";
import { ApiError } from "./api";
import { NOT_FOR_INPUT_TAX, STATEMENT_TITLE, statementFailure, statementNow, statementPath, statementPayments, statementRows } from "./statement";

// Plan PI8, W7: the statement's words, its address and what a failed load says. A statement is a
// money document that must not pass for a BIR invoice or receipt (A15).

const WEB = fileURLToPath(new URL("../..", import.meta.url));

describe("the statement's words", () => {
  it("is titled Statement of account and carries the line on input tax", () => {
    expect(STATEMENT_TITLE).toBe("Statement of account");
    expect(NOT_FOR_INPUT_TAX).toBe("THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX");
  });

  // Plan PI16, B-W6: nor may a payment, which passes for a receipt more easily. Plan PI17, C-W4: nor one that is
  // made online, to whoever pays it or reads of it. The fakes under e2e and e2e-real are not in the list, as no file
  // there is: a field of PayMongo's has the word, and a fake has to write it.
  it("is said nowhere to be an invoice, a receipt or official, in the logic or on the pages of money", () => {
    const sources = [
      ["lib", "dashboard", "statement.ts"],
      ["lib", "dashboard", "reports.ts"],
      ["lib", "dashboard", "payments.ts"],
      ["lib", "dashboard", "payment-form.ts"],
      ["lib", "dashboard", "online-payments.ts"],
      ["lib", "dashboard", "orders.ts"],
      ["lib", "order-page", "offer.ts"],
      ["lib", "order-page", "pay.ts"],
      ["lib", "order-page", "pay-render.ts"],
      ["lib", "order-page", "render.ts"],
      ["app", "order", "payment-return", "route.ts"],
      ["app", "order", "[token]", "orders", "[id]", "pay", "route.ts"],
      ["app", "(dashboard)", "_components", "badges.tsx"],
      ["app", "(dashboard)", "_components", "online-payment.tsx"],
      ["app", "(dashboard)", "_components", "online-payments-section.tsx"],
      ["app", "(dashboard)", "_components", "credit-button.tsx"],
      ["app", "(dashboard)", "_components", "order-actions.tsx"],
      ["app", "(dashboard)", "_components", "payment-dialog.tsx"],
      ["app", "(dashboard)", "_components", "payment-rows.tsx"],
      ["app", "(dashboard)", "_components", "reseller-balance.tsx"],
      ["app", "(dashboard)", "_components", "void-dialog.tsx"],
      ["app", "(dashboard)", "orders", "[id]", "page.tsx"],
      ["app", "(dashboard)", "reports", "page.tsx"],
      ["app", "(dashboard)", "resellers", "[id]", "payments", "page.tsx"],
      ["app", "(dashboard)", "resellers", "[id]", "statement", "page.tsx"],
    ].map((parts) => join(WEB, ...parts));
    for (const source of sources) {
      expect(existsSync(source), `${source} is there`).toBe(true);
      expect(readFileSync(source, "utf8"), source).not.toMatch(/invoice|receipt|official/i);
    }
  });
});

describe("statementPath", () => {
  it("holds the reseller's id and the two dates, nothing else", () => {
    expect(statementPath(7, { from: "2026-12-01", to: "2026-12-31" })).toBe("/resellers/7/statement?from=2026-12-01&to=2026-12-31");
  });
});

describe("statementFailure", () => {
  it("is the field's message on a 422", () => {
    const error = new ApiError({ status: 422, detail: "Check the submitted fields", errors: { to: "Too many orders for one statement: use a shorter period" } });
    expect(statementFailure(error)).toBe("Too many orders for one statement: use a shorter period");
  });

  it("is the owner-only line on a 403, nothing on a 401, else try again", () => {
    expect(statementFailure(new ApiError({ status: 403, detail: "Only the owner can do this" }))).toBe("Only the owner can do this");
    expect(statementFailure(new ApiError({ status: 401, detail: "Please sign in again" }))).toBeNull();
    expect(statementFailure(new ApiError({ status: 404, detail: "Not Found" }))).toBe("Could not load the statement, try again");
    expect(statementFailure(new TypeError("Failed to fetch"))).toBe("Could not load the statement, try again");
  });
});

// Plan PI16, B-W5
describe("what the statement lists", () => {
  const statement: StatementView = {
    resellerId: 7,
    resellerName: "Aling Rosa",
    resellerMobile: "+639171234567",
    from: "2026-12-01",
    to: "2026-12-31",
    generatedAt: "2026-12-31T02:00:00Z",
    orders: [
      { id: 103, number: 3, deliveryDate: "2026-12-28", total: 1000, paid: false, amountPaid: 400, amountDue: 600 },
      { id: 104, number: 4, deliveryDate: "2026-12-29", total: 300, paid: true, amountPaid: 300, amountDue: 0 },
    ],
    delivered: 1300,
    paid: 700,
    unpaid: 600,
    payments: [
      { paidOn: "2026-12-30", method: "bank_transfer", reference: "BT-9", amount: 700 },
      { paidOn: "2026-12-31", method: "cash", reference: "", amount: 50 },
    ],
    owed: 900,
    credit: 50,
  };
  const { payments, owed, credit, ...rest } = statement;
  /** As an API of before payments sends it. */
  const older: StatementView = { ...rest, orders: statement.orders.map(({ id, number, deliveryDate, total, paid }) => ({ id, number, deliveryDate, total, paid })) };

  it("is what is paid and left of each order", () => {
    expect(statementRows(statement)).toEqual([
      { id: 103, number: 3, deliveryDate: "Mon, 28 Dec 2026", total: "₱1,000.00", paid: "₱400.00", left: "₱600.00" },
      { id: 104, number: 4, deliveryDate: "Tue, 29 Dec 2026", total: "₱300.00", paid: "₱300.00", left: "₱0.00" },
    ]);
  });

  it("goes by the mark of an API of before payments: all of an order or nothing", () => {
    expect(statementRows(older).map(({ paid, left }) => [paid, left])).toEqual([
      ["₱0.00", "₱1,000.00"],
      ["₱300.00", "₱0.00"],
    ]);
  });

  it("is the payments of the period, and what is owed and left over now", () => {
    expect(payments).toHaveLength(2);
    expect(statementPayments(statement)).toEqual([
      { day: "Wed, 30 Dec 2026", method: "Bank transfer", reference: "BT-9", amount: "₱700.00" },
      { day: "Thu, 31 Dec 2026", method: "Cash", reference: "", amount: "₱50.00" },
    ]);
    expect([owed, credit]).toEqual([900, 50]);
    expect(statementNow(statement)).toEqual([
      { term: "Owed now, for all deliveries", text: "₱900.00" },
      { term: "Credit now", text: "₱50.00" },
    ]);
  });

  it("says nothing of payments when the API is of before them", () => {
    expect(statementPayments(older)).toBeNull();
    expect(statementNow(older)).toEqual([]);
  });
});
