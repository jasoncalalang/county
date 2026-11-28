import { describe, expect, it } from "vitest";
import { ORDER_FILTERS, orderFilter } from "./orders";
import { QUOTE_FILTERS, quoteFilter } from "./quotes";

// The status chips on the orders and quotes pages are chosen by `?status=` in the address, which
// anyone can edit: only a status the page lists is believed.

describe("orderFilter", () => {
  it.each(ORDER_FILTERS)("believes %s", (status) => {
    expect(orderFilter(status)).toBe(status);
  });

  it("falls back to all when there is no status", () => {
    expect(orderFilter(null)).toBe("all");
    expect(orderFilter("")).toBe("all");
  });

  it("falls back to all for anything the page does not list", () => {
    for (const wanted of ["expired", "Placed", "PLACED", " placed", "placed ", "__proto__", "toString", "<script>", "placed&status=delivered"]) {
      expect(orderFilter(wanted)).toBe("all");
    }
  });
});

describe("quoteFilter", () => {
  it.each(QUOTE_FILTERS)("believes %s", (status) => {
    expect(quoteFilter(status)).toBe(status);
  });

  it("falls back to all when there is no status", () => {
    expect(quoteFilter(null)).toBe("all");
    expect(quoteFilter("")).toBe("all");
  });

  it("falls back to all for anything the page does not list", () => {
    for (const wanted of ["placed", "Sent", "SENT", " sent", "__proto__", "constructor", "<script>"]) {
      expect(quoteFilter(wanted)).toBe("all");
    }
  });
});
