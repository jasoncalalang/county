import { describe, expect, it } from "vitest";
import { ApiError } from "./api";
import { CEBU } from "./branches.fixtures";
import { REPORT_FILES, defaultPeriod, downloadFailure, exportFilename, exportPath, readPeriod } from "./reports";

// Plan PI8, W2 to W5: the period the owner types, the files' addresses and names, and what a
// failed download says.

const ENTER = "Enter a date such as 2026-11-05";

describe("REPORT_FILES", () => {
  it("names the four files in the order the screen shows them", () => {
    expect(REPORT_FILES).toEqual([
      { name: "orders", label: "Orders" },
      { name: "sales-by-reseller", label: "Sales by reseller" },
      { name: "sales-by-product", label: "Sales by product" },
      { name: "sales-by-date", label: "Sales by delivery date" },
    ]);
  });
});

describe("readPeriod", () => {
  it("reads two dates, the same day included", () => {
    expect(readPeriod("2026-12-01", "2026-12-31")).toEqual({ period: { from: "2026-12-01", to: "2026-12-31" }, errors: {} });
    expect(readPeriod("2026-12-01", "2026-12-01").errors).toEqual({});
  });

  it("asks for each date that is missing or not exactly a date, with the API's message", () => {
    expect(readPeriod("", "").errors).toEqual({ from: ENTER, to: ENTER });
    for (const bad of ["tomorrow", "2026-13-01", "2026-02-30", "2026-2-1", "+12026-01-01", " 2026-12-01"]) {
      expect(readPeriod(bad, "2026-12-31").errors, bad).toEqual({ from: ENTER });
      expect(readPeriod("2026-12-01", bad).errors, bad).toEqual({ to: ENTER });
    }
  });

  it("refuses an end before the start on to", () => {
    expect(readPeriod("2026-12-02", "2026-12-01").errors).toEqual({ to: "Use a date on or after the start date" });
  });

  it("allows 366 days counting both ends and refuses 367 on to", () => {
    expect(readPeriod("2026-01-01", "2027-01-01").errors).toEqual({});
    expect(readPeriod("2026-01-01", "2027-01-02").errors).toEqual({ to: "Use a period of at most 366 days" });
    expect(readPeriod("2028-01-01", "2028-12-31").errors).toEqual({});
  });
});

describe("defaultPeriod", () => {
  it("is the first of the Manila month to the Manila today", () => {
    expect(defaultPeriod(new Date("2026-12-23T02:00:00Z"))).toEqual({ from: "2026-12-01", to: "2026-12-23" });
  });

  it("is a new month's first day alone just after midnight in Manila", () => {
    expect(defaultPeriod(new Date("2026-12-31T16:30:00Z"))).toEqual({ from: "2027-01-01", to: "2027-01-01" });
  });
});

describe("exportPath and exportFilename", () => {
  const period = { from: "2026-12-01", to: "2026-12-31" };

  it("asks for the file by its name and the two dates, and nothing else", () => {
    expect(exportPath("orders", period)).toBe("/exports/orders?from=2026-12-01&to=2026-12-31");
    expect(exportPath("sales-by-date", period)).toBe("/exports/sales-by-date?from=2026-12-01&to=2026-12-31");
  });

  // Plan PI15, C-W1
  it("asks for the file of the branch that is chosen", () => {
    expect(exportPath("orders", period, CEBU)).toBe("/exports/orders?from=2026-12-01&to=2026-12-31&branchId=4");
    expect(exportPath("sales-by-product", period, null)).toBe("/exports/sales-by-product?from=2026-12-01&to=2026-12-31");
  });

  it("names the file as the API does", () => {
    expect(exportFilename("orders", period)).toBe("county-orders-2026-12-01-to-2026-12-31.csv");
    expect(exportFilename("sales-by-reseller", period)).toBe("county-sales-by-reseller-2026-12-01-to-2026-12-31.csv");
  });
});

describe("downloadFailure", () => {
  it("is the field's message on a 422", () => {
    const error = new ApiError({ status: 422, detail: "Check the submitted fields", errors: { to: "Too many rows for one file: use a shorter period" } });
    expect(downloadFailure(error)).toBe("Too many rows for one file: use a shorter period");
  });

  it("is the owner-only line on a 403, nothing on a 401, else try again", () => {
    expect(downloadFailure(new ApiError({ status: 403, detail: "Only the owner can do this" }))).toBe("Only the owner can do this");
    expect(downloadFailure(new ApiError({ status: 401, detail: "Please sign in again" }))).toBeNull();
    expect(downloadFailure(new ApiError({ status: 404, detail: "Not Found" }))).toBe("Could not download, try again");
    expect(downloadFailure(new ApiError({ status: 422, detail: "Invalid input" }))).toBe("Could not download, try again");
    expect(downloadFailure(new TypeError("Failed to fetch"))).toBe("Could not download, try again");
  });
});
