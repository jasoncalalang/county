import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import { ApiError } from "./api";
import { NOT_FOR_INPUT_TAX, STATEMENT_TITLE, statementFailure, statementPath } from "./statement";

// Plan PI8, W7: the statement's words, its address and what a failed load says. A statement is a
// money document that must not pass for a BIR invoice or receipt (A15).

const WEB = fileURLToPath(new URL("../..", import.meta.url));

describe("the statement's words", () => {
  it("is titled Statement of account and carries the line on input tax", () => {
    expect(STATEMENT_TITLE).toBe("Statement of account");
    expect(NOT_FOR_INPUT_TAX).toBe("THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX");
  });

  it("is said nowhere to be an invoice or a receipt, in the logic or on the two pages", () => {
    const sources = [
      ["lib", "dashboard", "statement.ts"],
      ["lib", "dashboard", "reports.ts"],
      ["app", "(dashboard)", "reports", "page.tsx"],
      ["app", "(dashboard)", "resellers", "[id]", "statement", "page.tsx"],
    ].map((parts) => join(WEB, ...parts));
    for (const source of sources) {
      expect(existsSync(source), `${source} is there`).toBe(true);
      expect(readFileSync(source, "utf8"), source).not.toMatch(/invoice|receipt/i);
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
