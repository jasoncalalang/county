import { describe, expect, it } from "vitest";
import { readPrice } from "./price";

// readPrice turns what the owner typed into pesos for the products form: plain digits with up to
// two decimals, an optional leading peso sign, and commas only as thousands separators.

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

  // Commas are only correct thousands separators, and the symbol only leads (plan J5).
  describe("misplaced commas and symbols", () => {
    it.each([
      ["a comma decimal mark", "120,5"],
      ["commas between single digits", "1,2,3"],
      ["a leading comma", ",5"],
      ["a group of two after a comma", "1,00"],
      ["a group of four after a comma", "1,0000"],
      ["a first group of four before a comma", "1000,000"],
      ["a comma before the decimals", "1,000,.50"],
      ["a comma after the decimals", "1.50,000"],
      ["a trailing comma", "1,000,"],
      ["the symbol after the number", "12₱"],
      ["the symbol twice", "₱₱5"],
      ["the symbol with a gap before the number twice", "₱ ₱5"],
      ["the symbol alone", "₱"],
      ["spaces inside the number", "1 2 0"],
      ["a space inside a thousands group", "1,000 000"],
      ["a zero before a comma, as a decimal mark", "0,500"],
      ["a first group that starts with zero", "012,345"],
    ])("rejects %s", (_what, text) => {
      expect(readPrice(text)).toBeNull();
    });

    it("accepts commas as thousands separators", () => {
      expect(readPrice("1,000")).toBe(1000);
      expect(readPrice("12,345.50")).toBe(12345.5);
      expect(readPrice("1,000,000")).toBe(1000000);
      expect(readPrice("₱ 1,200.50")).toBe(1200.5);
    });

    it("applies the ceiling to a number written with separators", () => {
      expect(readPrice("9,999,999,999.99")).toBe(9999999999.99);
      expect(readPrice("10,000,000,000")).toBeNull();
    });
  });
});
