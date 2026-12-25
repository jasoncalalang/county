import { describe, expect, test } from "vitest";
import type { DiscrepancyView } from "./api-types";
import {
  canFile,
  canResolve,
  discrepancyApiErrors,
  discrepancyInput,
  partyLabel,
  receivedDefaults,
  receivedRow,
  receivedText,
  reportState,
  reportTimeline,
  resolveBody,
  shortfallText,
  DISCREPANCY_STATUS_LABEL,
} from "./discrepancy";

const KEY = "0b6f2c1e-8a3d-4f5b-9c7e-1d2e3f4a5b6c";
const lines = [
  { sellingUnitId: 11, productId: 1, unit: "pack" as const, quantity: 10 },
  { sellingUnitId: 13, productId: 3, unit: "kg" as const, quantity: 5 },
];

const WHOLE = "Enter a whole number from 0 to 9999";
const DECIMAL = "Enter a number from 0 to 9999, with up to 3 decimals";
const NOTHING = "Change at least one received quantity to report a problem.";
const BLANK = "Enter the quantity received";

describe("discrepancyInput", () => {
  test("sends only the lines that differ from the order", () => {
    const result = discrepancyInput({ received: { s11: "8", s13: "5" }, note: "" }, lines, KEY);

    expect(result).toEqual({ ok: true, input: { lines: [{ sellingUnitId: 11, receivedQuantity: 8 }], idempotencyKey: KEY } });
  });

  test("zero means nothing arrived, more than ordered is over-delivery, a kg line takes decimals", () => {
    const result = discrepancyInput({ received: { s11: "0", s13: "5.25" }, note: "" }, lines, KEY);

    expect(result).toEqual({
      ok: true,
      input: {
        lines: [
          { sellingUnitId: 11, receivedQuantity: 0 },
          { sellingUnitId: 13, receivedQuantity: 5.25 },
        ],
        idempotencyKey: KEY,
      },
    });
    const over = discrepancyInput({ received: { s11: "12", s13: "5" }, note: "" }, lines, KEY);
    expect(over).toMatchObject({ ok: true, input: { lines: [{ sellingUnitId: 11, receivedQuantity: 12 }] } });
  });

  test("a line of the business's own unit takes decimals when the unit does", () => {
    const own = [
      { sellingUnitId: 14, productId: 4, unit: "Gram", fractional: true, quantity: 2 },
      { sellingUnitId: 15, productId: 5, unit: "Tray", fractional: false, quantity: 2 },
    ];

    expect(discrepancyInput({ received: { s14: "1.5", s15: "1" }, note: "" }, own, KEY)).toMatchObject({
      ok: true,
      input: {
        lines: [
          { sellingUnitId: 14, receivedQuantity: 1.5 },
          { sellingUnitId: 15, receivedQuantity: 1 },
        ],
      },
    });
    expect(discrepancyInput({ received: { s14: "1.2345", s15: "1.5" }, note: "" }, own, KEY)).toEqual({
      ok: false,
      errors: { lines: { s14: DECIMAL, s15: WHOLE } },
    });
  });

  test("a quantity written differently but equal to the order is not a difference", () => {
    expect(discrepancyInput({ received: { s11: "10", s13: "5.000" }, note: "" }, lines, KEY)).toEqual({
      ok: false,
      errors: { lines: {}, form: NOTHING },
    });
  });

  test("the note is trimmed and left out when empty", () => {
    const withNote = discrepancyInput({ received: { s11: "8" }, note: "  two were crushed \n" }, lines, KEY);
    expect(withNote).toMatchObject({ ok: true, input: { note: "two were crushed" } });
    const blank = discrepancyInput({ received: { s11: "8" }, note: "   " }, lines, KEY);
    expect(blank).toMatchObject({ ok: true });
    expect("note" in (blank as { input: object }).input).toBe(false);
  });

  test("a product that is not on the order is ignored", () => {
    const result = discrepancyInput({ received: { s11: "8", s99: "4" }, note: "" }, lines, KEY);

    expect(result).toMatchObject({ ok: true, input: { lines: [{ sellingUnitId: 11, receivedQuantity: 8 }] } });
  });

  test("each bad quantity gets its own message, all at once, and nothing is sent", () => {
    const result = discrepancyInput(
      { received: { s11: "1.5", s13: "4.1234" }, note: "" },
      lines,
      KEY,
    );

    expect(result).toEqual({ ok: false, errors: { lines: { s11: WHOLE, s13: DECIMAL } } });
  });

  test("a blank box, text and a number above 9999 are refused", () => {
    expect(discrepancyInput({ received: { s11: "", s13: "abc" }, note: "" }, lines, KEY)).toEqual({
      ok: false,
      errors: { lines: { s11: BLANK, s13: DECIMAL } },
    });
    expect(discrepancyInput({ received: { s11: "10000" }, note: "" }, lines, KEY)).toEqual({
      ok: false,
      errors: { lines: { s11: WHOLE } },
    });
    expect(discrepancyInput({ received: { s11: "-1" }, note: "" }, lines, KEY)).toEqual({
      ok: false,
      errors: { lines: { s11: WHOLE } },
    });
  });

  test("when nothing differs the form says so, once", () => {
    expect(discrepancyInput({ received: { s11: "10", s13: "5" }, note: "" }, lines, KEY)).toEqual({
      ok: false,
      errors: { lines: {}, form: NOTHING },
    });
    expect(discrepancyInput({ received: {}, note: "" }, lines, KEY)).toEqual({
      ok: false,
      errors: { lines: {}, form: NOTHING },
    });
  });

  test("a note over 500 characters is refused", () => {
    const result = discrepancyInput({ received: { s11: "8" }, note: "x".repeat(501) }, lines, KEY);

    expect(result).toEqual({ ok: false, errors: { lines: {}, note: "Use 500 characters or fewer" } });
    expect(discrepancyInput({ received: { s11: "8" }, note: "x".repeat(500) }, lines, KEY)).toMatchObject({ ok: true });
  });
});

// Plan PI9, W12. Selling unit 3 is Longganisa's Pack while product 3 is Tocino.
describe("a report of lines that name a selling unit", () => {
  const sold = [
    { sellingUnitId: 3, productId: 1, unit: "Pack", fractional: false, quantity: 2 },
    { sellingUnitId: 7, productId: 1, unit: "Case", fractional: false, quantity: 1 },
    { sellingUnitId: 5, productId: 3, unit: "Kilo", fractional: true, quantity: 5 },
  ];
  const file = (received: Record<string, string>) => discrepancyInput({ received, note: "" }, sold, KEY);

  test("starts a box for each line, under its own key", () => {
    expect(receivedDefaults(sold)).toEqual({ s3: "2", s7: "1", s5: "5" });
  });

  test("sends the line that differs by its selling unit, not the other line of the product", () => {
    expect(file({ s3: "2", s7: "0", s5: "4.5" })).toMatchObject({
      ok: true,
      input: {
        lines: [
          { sellingUnitId: 7, receivedQuantity: 0 },
          { sellingUnitId: 5, receivedQuantity: 4.5 },
        ],
      },
    });
  });

  test("puts a bad quantity on its own line", () => {
    expect(file({ s3: "2", s7: "1.5", s5: "5" })).toEqual({ ok: false, errors: { lines: { s7: WHOLE } } });
  });

  test("leaves out a number that is no line's key, though it is a product's", () => {
    expect(file({ "3": "4.5" })).toEqual({ ok: false, errors: { lines: {}, form: NOTHING } });
  });

  test("ties the API's message to the line that was sent", () => {
    const sent = [{ sellingUnitId: 7 }, { sellingUnitId: 5 }];
    expect(discrepancyApiErrors({ "lines[0].sellingUnitId": "Not on the order", "lines[1].receivedQuantity": "Too many" }, sent)).toEqual({
      lines: { s7: "Not on the order", s5: "Too many" },
    });
  });
});

describe("receivedDefaults", () => {
  test("starts every box at what was ordered", () => {
    expect(receivedDefaults(lines)).toEqual({ s11: "10", s13: "5" });
    expect(receivedDefaults([{ sellingUnitId: 14, productId: 4, unit: "kg", quantity: 1.5 }])).toEqual({ s14: "1.5" });
  });
});

describe("discrepancyApiErrors", () => {
  const sent = [{ sellingUnitId: 11 }, { sellingUnitId: 13 }];

  test("a line error goes back to the product it was sent for", () => {
    expect(
      discrepancyApiErrors(
        {
          "lines[1].receivedQuantity": "Received quantity matches what was ordered",
          "lines[0].sellingUnitId": "This item is not on the order",
        },
        sent,
      ),
    ).toEqual({
      lines: { s13: "Received quantity matches what was ordered", s11: "This item is not on the order" },
    });
  });

  test("the note and the report as a whole have their own places", () => {
    expect(discrepancyApiErrors({ note: "size must be between 0 and 500" }, sent)).toEqual({
      lines: {},
      note: "size must be between 0 and 500",
    });
    expect(discrepancyApiErrors({ lines: "Shortfall is too large" }, sent)).toEqual({
      lines: {},
      form: "Shortfall is too large",
    });
  });

  test("a path that names nothing on the form becomes the form message", () => {
    expect(discrepancyApiErrors({ idempotencyKey: "must not be null" }, sent)).toEqual({
      lines: {},
      form: "must not be null",
    });
    expect(discrepancyApiErrors({}, sent)).toEqual({ lines: {} });
  });
});

describe("labels", () => {
  test("statuses", () => {
    expect(DISCREPANCY_STATUS_LABEL).toEqual({ open: "Open", approved: "Approved", declined: "Declined" });
  });

  test("a party is named from the viewer's side", () => {
    expect(partyLabel("reseller", "reseller")).toBe("You");
    expect(partyLabel("owner", "owner")).toBe("You");
    expect(partyLabel("owner", "reseller")).toBe("Your supplier");
    expect(partyLabel("reseller", "owner")).toBe("The reseller");
  });

  test("a shortfall reads as short, and over-delivery reads as over, never as a negative", () => {
    expect(shortfallText(240)).toBe("₱240.00 short");
    expect(shortfallText(25)).toBe("₱25.00 short");
    expect(shortfallText(-240)).toBe("₱240.00 over");
    expect(shortfallText(0)).toBe("No difference in value");
    expect(shortfallText(-1234.5)).not.toContain("-");
  });

  test("what arrived, against what was ordered", () => {
    expect(receivedText({ orderedQuantity: 10, receivedQuantity: 8, unit: "pack" })).toBe("8 of 10 pack");
    expect(receivedText({ orderedQuantity: 1.5, receivedQuantity: 0, unit: "kg" })).toBe("0 of 1.5 kg");
    expect(receivedText({ orderedQuantity: 10, receivedQuantity: 12, unit: "pc" })).toBe("12 of 10 pc");
  });
});

describe("who may do what", () => {
  test("only a delivered order with no report can be reported", () => {
    expect(canFile("delivered", false)).toBe(true);
    expect(canFile("delivered", true)).toBe(false);
    for (const status of ["placed", "confirmed", "cancelled"] as const) expect(canFile(status, false)).toBe(false);
  });

  test("the other party answers an open report, once", () => {
    expect(canResolve({ status: "open", filedBy: "reseller" }, "owner")).toBe(true);
    expect(canResolve({ status: "open", filedBy: "owner" }, "reseller")).toBe(true);
    expect(canResolve({ status: "open", filedBy: "reseller" }, "reseller")).toBe(false);
    expect(canResolve({ status: "open", filedBy: "owner" }, "owner")).toBe(false);
    expect(canResolve({ status: "approved", filedBy: "owner" }, "reseller")).toBe(false);
    expect(canResolve({ status: "declined", filedBy: "reseller" }, "owner")).toBe(false);
  });

  test("the resolve body is a JSON object, with the note only when there is one", () => {
    expect(resolveBody("")).toEqual({});
    expect(resolveBody("   ")).toEqual({});
    expect(resolveBody("  fine  ")).toEqual({ note: "fine" });
    expect(resolveBody("x".repeat(600)).note).toHaveLength(500);
  });
});

describe("reportTimeline", () => {
  const open: DiscrepancyView = {
    id: 5,
    orderId: 41,
    orderNumber: 9,
    filedBy: "reseller",
    filedAt: "2026-11-27T03:00:00Z",
    status: "open",
    note: "",
    resolutionNote: "",
    resolvedBy: null,
    resolvedAt: null,
    shortfallTotal: 240,
    lines: [],
  };

  test("an open report says who filed it and when, in Manila time", () => {
    expect(reportTimeline(open, "owner")).toEqual(["The reseller reported this Fri 11:00 AM"]);
    expect(reportTimeline(open, "reseller")).toEqual(["You reported this Fri 11:00 AM"]);
    expect(reportTimeline({ ...open, filedBy: "owner" }, "reseller")).toEqual(["Your supplier reported this Fri 11:00 AM"]);
  });

  test("an answered report adds who answered, what they did and when", () => {
    const approved = { ...open, status: "approved", resolvedBy: "owner", resolvedAt: "2026-11-28T01:30:00Z" } as DiscrepancyView;
    expect(reportTimeline(approved, "owner")).toEqual([
      "The reseller reported this Fri 11:00 AM",
      "You approved this Sat 9:30 AM",
    ]);
    const declined = { ...approved, status: "declined" } as DiscrepancyView;
    expect(reportTimeline(declined, "reseller")).toEqual([
      "You reported this Fri 11:00 AM",
      "Your supplier declined this Sat 9:30 AM",
    ]);
  });
});

describe("reportState", () => {
  const report = { id: 5 } as DiscrepancyView;

  test("nothing read yet is loading", () => {
    expect(reportState(null)).toEqual({ kind: "loading" });
  });

  test("a report that was read is the report", () => {
    expect(reportState({ report })).toEqual({ kind: "report", report });
  });

  test("a 404 means the order has no report", () => {
    expect(reportState({ status: 404 })).toEqual({ kind: "none" });
  });

  test("any other failure is failed, so that the screen can offer a retry", () => {
    for (const status of [0, 401, 403, 409, 500, 503]) expect(reportState({ status })).toEqual({ kind: "failed" });
  });
});

// Plan PI10, W10: two sizes of one product by one unit are two lines the owner has to tell apart.
describe("receivedRow", () => {
  const line = (sellingUnitId: number, variantLabel: string | undefined, quantity: number) => ({
    sellingUnitId,
    productName: "Longganisa",
    variantLabel,
    unit: "pack",
    quantity,
  });

  test("names the size and the unit of each line, over its box and on it", () => {
    expect([line(11, "250 g", 2), line(12, "500 g", 3)].map(receivedRow)).toEqual([
      { key: "s11", title: "Longganisa · 250 g", ordered: "Ordered 2 pack", label: "Received quantity of Longganisa · 250 g, pack" },
      { key: "s12", title: "Longganisa · 500 g", ordered: "Ordered 3 pack", label: "Received quantity of Longganisa · 500 g, pack" },
    ]);
  });

  test.each(["", undefined])("reads as it did for a line with the label %j", (label) => {
    expect(receivedRow(line(11, label, 2))).toEqual({
      key: "s11",
      title: "Longganisa",
      ordered: "Ordered 2 pack",
      label: "Received quantity of Longganisa, pack",
    });
  });
});
