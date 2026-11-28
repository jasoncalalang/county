import { describe, expect, it } from "vitest";
import { readPrice } from "./price";

// readPrice turns what the owner typed into pesos for the products form. These tests pin what
// the products page accepted before it moved here.

describe("readPrice", () => {
  it.each([
    ["120", 120],
    ["120.5", 120.5],
    ["120.50", 120.5],
    ["  120  ", 120],
    ["\t120\n", 120],
    ["₱120", 120],
    ["₱ 120.00", 120],
    ["0.01", 0.01],
    ["007", 7],
  ])("accepts %j as %d", (text, pesos) => {
    expect(readPrice(text)).toBe(pesos);
  });

  it("accepts thousands separators, as the function's own comment shows", () => {
    expect(readPrice("1,200.50")).toBe(1200.5);
    expect(readPrice("1,000")).toBe(1000);
  });

  it.each([
    ["empty", ""],
    ["blank", "   "],
    ["letters", "abc"],
    ["a negative price", "-1"],
    ["a plus sign", "+5"],
    ["zero", "0"],
    ["zero with decimals", "0.00"],
    ["exponent notation", "1e5"],
    ["hex", "0x10"],
    ["three decimals", "1.234"],
    ["no digit before the point", ".5"],
    ["no digit after the point", "120."],
    ["two points", "1.2.3"],
    ["a unit after the number", "120 pesos"],
    ["not a number", "NaN"],
    ["infinity", "Infinity"],
  ])("rejects %s", (_what, text) => {
    expect(readPrice(text)).toBeNull();
  });

  describe("the money ceiling", () => {
    it("accepts the largest price the API accepts, exactly", () => {
      const price = readPrice("9999999999.99");
      expect(price).toBe(9999999999.99);
      expect(JSON.stringify(price)).toBe("9999999999.99");
    });

    it("rejects a price above it", () => {
      expect(readPrice("10000000000")).toBeNull();
      expect(readPrice("10000000000.00")).toBeNull();
      expect(readPrice("99999999999.99")).toBeNull();
    });
  });

  // Today's behaviour that looks wrong. Pinned so a move cannot change it; reported, not fixed.
  describe("loose input accepted today", () => {
    it("drops every separator and symbol, wherever it sits", () => {
      expect(readPrice("1,2,3")).toBe(123);
      expect(readPrice("1 2 0")).toBe(120);
      expect(readPrice("₱₱5")).toBe(5);
      expect(readPrice("12₱")).toBe(12);
      expect(readPrice(",5")).toBe(5);
    });

    it("reads a comma decimal mark as a thousands separator", () => {
      expect(readPrice("120,5")).toBe(1205);
    });
  });
});
