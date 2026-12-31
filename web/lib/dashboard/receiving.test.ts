import { describe, expect, it } from "vitest";
import type { LotCorrectionInput, ReceivingLineView } from "../api-types";
import { arrivalRows, equals, lineProgress, namesALot, PROGRESS_LABEL, readArrival, unitsOf, withUnit, type ArrivalRow } from "./receiving";
import type { Read } from "./stock-forms";

/** Ten sacks of 25 kg of flour, four of which came. */
const flour = (more: Partial<ReceivingLineView> = {}): ReceivingLineView => ({
  id: 9,
  variantId: 10,
  productId: 5,
  productName: "Flour",
  variantLabel: "",
  unitName: "Sack",
  contains: 25,
  baseUnitName: "kg",
  baseFractional: true,
  ordered: 250,
  received: 100,
  outstanding: 150,
  tracked: true,
  lotsTracked: false,
  ...more,
});
/** Casings bought by the piece they are counted in. */
const casing = (more: Partial<ReceivingLineView> = {}) =>
  flour({ id: 4, variantId: 11, productId: 6, productName: "Casing", unitName: "pc", contains: 1, baseUnitName: "pc", baseFractional: false, ordered: 100, received: 0, outstanding: 100, ...more });
const typed = (lineId: number, quantity: string, unit: ArrivalRow["unit"] = "own"): ArrivalRow => ({ lineId, quantity, unit });

// Plan PI14, W6: how much came of what was ordered.
describe("what is still to come", () => {
  it("is said of a purchase order in a word", () => {
    expect(PROGRESS_LABEL).toEqual({ none: "Nothing came yet", partly: "Partly received", fully: "Fully received" });
  });

  it("is said of a line in the product's own unit", () => {
    expect(lineProgress(flour())).toBe("100 of 250 kg received, 150 kg outstanding");
    expect(lineProgress(flour({ received: 0, outstanding: 250 }))).toBe("0 of 250 kg received, 250 kg outstanding");
    expect(lineProgress(flour({ received: 250, outstanding: 0 }))).toBe("250 of 250 kg received");
  });

  it("says how much more came than was ordered", () => {
    expect(lineProgress(flour({ received: 262, outstanding: 0 }))).toBe("262 of 250 kg received, 12 kg more than ordered");
    // 0.3 less 0.1 is not 0.2 in binary.
    expect(lineProgress(flour({ ordered: 0.1, received: 0.3, outstanding: 0 }))).toBe("0.3 of 0.1 kg received, 0.2 kg more than ordered");
  });
});

describe("what came, as it is typed", () => {
  it("starts as what is outstanding, in the unit it was bought in when that is a whole number of them", () => {
    expect(arrivalRows({ lines: [flour(), casing()] })).toEqual([typed(9, "6", "bought"), typed(4, "100", "own")]);
    expect(arrivalRows({ lines: [flour({ outstanding: 130 })] })).toEqual([typed(9, "130", "own")]);
    expect(arrivalRows({ lines: [flour({ outstanding: 0.5 })] })).toEqual([typed(9, "0.5", "own")]);
  });

  it("starts as nothing for a line that came", () => {
    expect(arrivalRows({ lines: [flour({ received: 262, outstanding: 0 })] })).toEqual([typed(9, "", "bought")]);
    expect(arrivalRows({ lines: [casing({ received: 100, outstanding: 0 })] })).toEqual([typed(4, "", "own")]);
  });

  it("is in one of two units, or in the one unit there is", () => {
    expect(unitsOf(flour())).toEqual([
      { unit: "bought", label: "Sack" },
      { unit: "own", label: "kg" },
    ]);
    expect(unitsOf(casing())).toEqual([{ unit: "own", label: "pc" }]);
    // Another unit that happens to hold one of it is still another.
    expect(unitsOf(flour({ unitName: "Bag", contains: 1 }))).toHaveLength(2);
  });

  it("is the same goods in the other unit, and nothing when that has no such number", () => {
    expect(withUnit(typed(9, "6", "bought"), flour(), "own")).toEqual(typed(9, "150", "own"));
    expect(withUnit(typed(9, "150", "own"), flour(), "bought")).toEqual(typed(9, "6", "bought"));
    expect(withUnit(typed(9, "130", "own"), flour(), "bought")).toEqual(typed(9, "5.2", "bought"));
    expect(withUnit(typed(9, "1.1", "bought"), flour({ contains: 3 }), "own")).toEqual(typed(9, "3.3", "own"));
    expect(withUnit(typed(9, "1", "own"), flour({ contains: 3 }), "bought")).toEqual(typed(9, "", "bought"));
    expect(withUnit(typed(9, "six", "bought"), flour(), "own")).toEqual(typed(9, "", "own"));
    expect(withUnit(typed(9, "", "bought"), flour(), "own")).toEqual(typed(9, "", "own"));
    expect(withUnit(typed(9, "six", "own"), flour(), "own")).toEqual(typed(9, "six", "own"));
  });

  it("is said in both units", () => {
    expect(equals(typed(9, "6", "bought"), flour())).toBe("6 Sack = 150 kg");
    expect(equals(typed(9, "150", "own"), flour())).toBe("6 Sack = 150 kg");
    expect(equals(typed(9, " 2.5 ", "bought"), flour())).toBe("2.5 Sack = 62.5 kg");
    for (const quantity of ["", "0", "six", "-1"]) expect(equals(typed(9, quantity, "bought"), flour())).toBeNull();
    expect(equals(typed(9, "1", "own"), flour({ contains: 3 }))).toBeNull();
    expect(equals(typed(4, "100"), casing())).toBeNull();
  });

  it("names a lot only where lots are on", () => {
    expect(namesALot({ tracked: true, lotsTracked: true })).toBe(true);
    expect(namesALot({ tracked: true, lotsTracked: false })).toBe(false);
    expect(namesALot({ tracked: false, lotsTracked: true })).toBe(false);
  });
});

describe("reading what came", () => {
  const byLot = flour({ lotsTracked: true });
  const noLot = (): never => {
    throw new Error("Nothing asked for a lot");
  };
  const read = (rows: ArrivalRow[], lines: ReceivingLineView[], { reference = "", lotOf = noLot }: { reference?: string; lotOf?: (lineId: number) => Read<LotCorrectionInput> } = {}) =>
    readArrival(rows, { lines }, { reference, lotOf });

  it("sends the product's own unit, with what the form showed as received before", () => {
    expect(read([typed(9, "6", "bought"), typed(4, " 40 ")], [flour(), casing({ received: 60 })], { reference: " DR 118 " })).toEqual({
      ok: true,
      input: {
        reference: "DR 118",
        lines: [
          { lineId: 9, baseQuantity: 150, expectedReceived: 100 },
          { lineId: 4, baseQuantity: 40, expectedReceived: 60 },
        ],
      },
    });
  });

  it("leaves out the lines nothing came of, and a reference that is not there", () => {
    const answer = read([typed(9, "", "bought"), typed(4, "40"), typed(5, "0")], [flour(), casing(), casing({ id: 5 })]);
    expect(answer).toEqual({ ok: true, input: { reference: undefined, lines: [{ lineId: 4, baseQuantity: 40, expectedReceived: 0 }] } });
  });

  it("sends the lot of a line that names one, and asks for none of a line nothing came of", () => {
    const lotOf = (lineId: number) => (lineId === 9 ? ({ ok: true, input: { code: "A1", expiresOn: "2027-02-20" } } as const) : noLot());
    expect(read([typed(9, "6", "bought"), typed(4, "")], [byLot, casing({ lotsTracked: true })], { lotOf })).toEqual({
      ok: true,
      input: { reference: undefined, lines: [{ lineId: 9, baseQuantity: 150, expectedReceived: 100, lotCode: "A1", expiresOn: "2027-02-20" }] },
    });
  });

  it("wants something to have come", () => {
    expect(read([typed(9, ""), typed(4, "0")], [flour(), casing()])).toEqual({ ok: false, errors: { form: "Enter how much came of at least one item." } });
  });

  it("says what is wrong with a quantity, by its line", () => {
    const wrong = (row: ArrivalRow, line: ReceivingLineView) => {
      const answer = read([row], [line]);
      return answer.ok ? null : answer.errors.lines?.[line.id]?.quantity;
    };
    const kilos = "Enter a number with up to 3 decimals that comes to at most 9999999.999 kg.";
    const pieces = "Enter what comes to a whole number of pc, at most 9999999.";
    for (const quantity of ["six", "-1", "1.2345", "10000000"]) expect(wrong(typed(9, quantity), flour())).toBe("Enter a number from 0.001 to 9999999.999, with up to 3 decimals.");
    for (const quantity of ["six", "1.2345", "400000"]) expect(wrong(typed(9, quantity, "bought"), flour())).toBe(kilos);
    expect(wrong(typed(4, "1.5"), casing())).toBe("Enter a whole number from 1 to 9999999.");
    const boxes = casing({ unitName: "Box", contains: 10 });
    expect(wrong(typed(4, "0.25", "bought"), boxes)).toBe(pieces);
    expect(wrong(typed(4, "0.5", "bought"), boxes)).toBeNull();
  });

  it("says everything that is wrong at once", () => {
    const lotOf = () => ({ ok: false, errors: { code: "Give a lot code or an expiry date." } }) as const;
    expect(read([typed(9, "six", "bought"), typed(4, "x")], [byLot, casing()], { reference: "R".repeat(41), lotOf })).toEqual({
      ok: false,
      errors: {
        reference: "Use 40 characters or fewer.",
        lines: {
          9: { quantity: "Enter a number with up to 3 decimals that comes to at most 9999999.999 kg.", code: "Give a lot code or an expiry date." },
          4: { quantity: "Enter a whole number from 1 to 9999999." },
        },
      },
    });
    expect(read([typed(4, "1")], [casing()], { reference: "R".repeat(40) }).ok).toBe(true);
  });
});
