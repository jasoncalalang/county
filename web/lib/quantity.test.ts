import { describe, expect, test } from "vitest";
import { parseQuantity, quantityAttrs, takesFractions } from "./quantity";

const WHOLE = { error: "Enter a whole number from 0 to 9999" };
const DECIMAL = { error: "Enter a number from 0 to 9999, with up to 3 decimals" };

describe("parseQuantity", () => {
  test("a unit that takes fractions may have up to three decimals", () => {
    expect(parseQuantity("1.5", true)).toEqual({ quantity: 1.5 });
    expect(parseQuantity("0.333", true)).toEqual({ quantity: 0.333 });
    expect(parseQuantity("0.001", true)).toEqual({ quantity: 0.001 });
    expect(parseQuantity("9999", true)).toEqual({ quantity: 9999 });
    expect(parseQuantity(" 2 ", true)).toEqual({ quantity: 2 });
  });

  test("a unit that does not is a whole number", () => {
    expect(parseQuantity("10", false)).toEqual({ quantity: 10 });
    expect(parseQuantity("2.000", false)).toEqual({ quantity: 2 });
    expect(parseQuantity("1.5", false)).toEqual(WHOLE);
    expect(parseQuantity("0.5", false)).toEqual(WHOLE);
  });

  test("a product that is not known is read as whole", () => {
    expect(parseQuantity("3")).toEqual({ quantity: 3 });
    expect(parseQuantity("2.5")).toEqual(WHOLE);
  });

  test("an empty box or zero means not ordered", () => {
    for (const typed of ["", "   ", "0", "0.0", "0.000"]) {
      expect(parseQuantity(typed, true), typed).toEqual({ quantity: null });
    }
    expect(parseQuantity("", false)).toEqual({ quantity: null });
    expect(parseQuantity("0", false)).toEqual({ quantity: null });
  });

  test("anything else is refused with a message", () => {
    for (const typed of ["1.2345", "-1", "1e3", "1,5", "<b>1</b>", "10000", "9999.001", "abc", ".5", "1.", "+1", "1 2", "0x10"]) {
      expect(parseQuantity(typed, true), typed).toEqual(DECIMAL);
    }
    for (const typed of ["-1", "1e3", "10000", "abc", "<b>1</b>"]) {
      expect(parseQuantity(typed, false), typed).toEqual(WHOLE);
    }
  });
});

describe("quantityAttrs", () => {
  test("an input takes decimals for a unit that takes fractions, whole numbers otherwise", () => {
    expect(quantityAttrs(true)).toEqual({ inputMode: "decimal", step: "0.001" });
    expect(quantityAttrs(false)).toEqual({ inputMode: "numeric", step: "1" });
    expect(quantityAttrs()).toEqual({ inputMode: "numeric", step: "1" });
  });
});

describe("takesFractions", () => {
  test("the unit's own rule, whatever the unit is called", () => {
    expect(takesFractions({ unit: "Gram", fractional: true })).toBe(true);
    expect(takesFractions({ unit: "Tray", fractional: false })).toBe(false);
    expect(takesFractions({ unit: "kg", fractional: false })).toBe(false);
  });

  test("an API release that does not say: only kg took decimals then", () => {
    expect(takesFractions({ unit: "kg" })).toBe(true);
    expect(takesFractions({ unit: "pack" })).toBe(false);
    expect(takesFractions({ unit: "pc" })).toBe(false);
  });
});
