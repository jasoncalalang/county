import { describe, expect, it } from "vitest";
import type { LotCorrectionInput, PurchaseOrderLineView, PurchaseOrderView, PurchaseReceiptInput, PurchaseReceiptView, ReceivingLineView, ReceivingView } from "../api-types";
import { ApiError, type Verbs } from "./api";
import { CEBU, MAIN } from "./branches.fixtures";
import {
  arrivalNotes,
  arrivalRows,
  closedBy,
  equals,
  lineProgress,
  namesALot,
  overText,
  PROGRESS_LABEL,
  readArrival,
  receiptGoods,
  receivedLines,
  receivedText,
  receiveTitle,
  savePurchaseReceipt,
  unitsOf,
  withUnit,
  type ArrivalRow,
} from "./receiving";
import { saveKey, type Read } from "./stock-forms";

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

// Plan PI14, W7: what a save does, and what is said before it.
describe("what a save will do", () => {
  it("is what goes into stock, with any of it that is more than was ordered", () => {
    const lines = [flour(), casing({ received: 60, outstanding: 40 })];
    expect(arrivalNotes([typed(9, "6", "bought"), typed(4, "40")], { lines })).toEqual(["+150 kg Flour", "+40 pc Casing"]);
    expect(arrivalNotes([typed(9, "162"), typed(4, "")], { lines })).toEqual(["+162 kg Flour, 12 kg more than ordered"]);
    expect(arrivalNotes([typed(9, "10")], { lines: [flour({ received: 260, outstanding: 0 })] })).toEqual(["+10 kg Flour, 20 kg more than ordered"]);
  });

  it("is nothing in stock of what is not tracked", () => {
    const lines = [flour({ tracked: false, variantLabel: "Bread" })];
    expect(arrivalNotes([typed(9, "150")], { lines })).toEqual(["150 kg Flour · Bread, not added to stock: it is not tracked"]);
    expect(arrivalNotes([typed(9, "151")], { lines })).toEqual(["151 kg Flour · Bread, 1 kg more than ordered, not added to stock: it is not tracked"]);
  });

  it("is not said of what does not read", () => {
    expect(arrivalNotes([typed(9, "six"), typed(4, "0")], { lines: [flour(), casing()] })).toEqual([]);
  });
});

describe("saving what came", () => {
  const receipt = { id: 3, at: "2026-11-05T02:00:00Z", reference: "", actorName: "Ana", actorRole: "staff" as const, lines: [{ lineId: 9, baseQuantity: 150, lotCode: "", expiresOn: null }] };
  const order = (more: Partial<ReceivingView> = {}): ReceivingView => ({ id: 7, number: 12, supplierName: "Acme", expectedOn: null, progress: "partly", status: "ordered", lines: [flour(), casing()], receipts: [], ...more });
  const sends = (lineId: number, expectedReceived: number): Omit<PurchaseReceiptInput, "idempotencyKey"> => ({ lines: [{ lineId, baseQuantity: 150, expectedReceived }] });
  const input = sends(9, 100);
  const received = order({ lines: [flour({ received: 250, outstanding: 0 }), casing()], receipts: [receipt] });
  const closed = order({ status: "closed", receipts: [receipt] });
  const refusal = (status: number, detail?: string, errors?: Record<string, string>) => new ApiError({ status, detail, errors });
  const LOTS_FULL = "This variant already has 50 lots with stock";
  const MOVED = "Received so far changed since you opened this, or an earlier save went through: check the receipts below before saving again";

  /** An API that answers each call in turn, and what was sent to it. */
  function answering(...answers: unknown[]) {
    const calls: [string, string, unknown?][] = [];
    const answer = async (...call: [string, string, unknown?]) => {
      calls.push(call);
      const next = answers.shift();
      if (next instanceof Error) throw next;
      return next;
    };
    const api = { get: (path: string) => answer("GET", path), post: (path: string, body: unknown) => answer("POST", path, body) } as unknown as Pick<Verbs, "get" | "post">;
    return { api, calls, keys: () => calls.flatMap(([method, , body]) => (method === "POST" ? [(body as PurchaseReceiptInput).idempotencyKey] : [])) };
  }
  const keys = () => {
    let made = 0;
    return saveKey(() => `key-${(made += 1)}`);
  };

  it("sends it under the dialog's key, which then ends", async () => {
    const { api, calls } = answering(received);
    const key = keys();
    expect(await savePurchaseReceipt(api, key, order(), input)).toEqual({ kind: "saved", order: received });
    expect(calls).toEqual([["POST", "/receiving/7/receipts", { ...input, idempotencyKey: "key-1" }]]);
    expect(key.current()).toBe("key-2");
  });

  it("says that it was received, and whether that was the rest", () => {
    expect(receivedText(order())).toBe("Purchase order 12: received");
    expect(receivedText(closed)).toBe("Purchase order 12: all of it was received");
  });

  it("goes by the figures now when what came moved, and sends those under a new key", async () => {
    const { api, calls, keys: sent } = answering(refusal(409, "Goods were received meanwhile"), received, received);
    const key = keys();
    expect(await savePurchaseReceipt(api, key, order(), input)).toEqual({ kind: "changed", order: received, message: MOVED });
    expect(calls[1]).toEqual(["GET", "/receiving/7"]);
    expect((await savePurchaseReceipt(api, key, received, sends(9, 250))).kind).toBe("saved");
    expect(calls[2][2]).toEqual({ ...sends(9, 250), idempotencyKey: "key-2" });
    expect(sent()).toEqual(["key-1", "key-2"]);
  });

  it("gives the refusal's own words when no figure moved, never that one did", async () => {
    const { api, keys: sent } = answering(refusal(409, LOTS_FULL), order(), refusal(409), order(), received);
    const key = keys();
    expect(await savePurchaseReceipt(api, key, order(), input)).toEqual({ kind: "changed", order: order(), message: LOTS_FULL });
    expect(await savePurchaseReceipt(api, key, order(), input)).toEqual({ kind: "changed", order: order(), message: "Could not save, try again" });
    expect((await savePurchaseReceipt(api, key, order(), input)).kind).toBe("saved");
    expect(sent()).toEqual(["key-1", "key-2", "key-3"]);
  });

  it("is over once it is closed, with the receipts, and once it is cancelled", async () => {
    const { api } = answering(refusal(409, "This purchase order is now closed"), closed, refusal(409, "This purchase order is now cancelled"), refusal(404));
    const over = "Purchase order 12 is now closed: nothing more can be received. If you pressed Save before, that receipt is below";
    expect(await savePurchaseReceipt(api, keys(), order(), input)).toEqual({ kind: "over", order: closed, message: over });
    expect(await savePurchaseReceipt(api, keys(), order(), input)).toEqual({ kind: "over", order: null, message: "This purchase order was cancelled." });
    expect([overText(closed), overText(null), overText(order())]).toEqual([over, "This purchase order was cancelled.", null]);
  });

  it("keeps its key through a refusal, a failed server, an answer that was cut off and a conflict it could not read again", async () => {
    const { api, keys: sent } = answering(refusal(422, "Check", { reference: "Too long" }), refusal(502), {}, refusal(409, LOTS_FULL), refusal(502), received);
    const key = keys();
    expect(await savePurchaseReceipt(api, key, order(), input)).toEqual({ kind: "refused", errors: { reference: "Too long" } });
    for (let press = 0; press < 3; press += 1) {
      expect(await savePurchaseReceipt(api, key, order(), input)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    }
    expect((await savePurchaseReceipt(api, key, order(), input)).kind).toBe("saved");
    expect(sent()).toEqual(["key-1", "key-1", "key-1", "key-1", "key-1"]);
  });

  it("puts what the API refuses of a line under the field of that line", async () => {
    const both = { lines: [...sends(9, 100).lines, ...sends(4, 0).lines] };
    const byLot = order({ lines: [flour({ lotsTracked: true }), casing({ lotsTracked: true })] });
    const refused = async (errors: Record<string, string>, shown = byLot) => {
      const answer = await savePurchaseReceipt(answering(refusal(422, "Check", errors)).api, keys(), shown, both);
      return answer.kind === "refused" ? answer.errors : answer.kind;
    };
    expect(await refused({ "lines[1].lotCode": "Give a lot code or an expiry date" })).toEqual({ lines: { 4: { code: "Give a lot code or an expiry date" } } });
    expect(await refused({ "lines[0].expiresOn": "Check the year", "lines[0].baseQuantity": "Use a whole number" })).toEqual({
      lines: { 9: { expiresOn: "Check the year", quantity: "Use a whole number" } },
    });
    expect(await refused({ "lines[0].lineId": "This item and lot are already on another line" })).toEqual({ lines: { 9: { quantity: "This item and lot are already on another line" } } });
    expect(await refused({ "lines[7].lotCode": "Not here" })).toEqual({ form: "Not here" });
    expect(await refused({ constructor: "Not a field" })).toEqual({ form: "Not a field" });
    // The lots were turned on since the form was opened: it has no field for one.
    expect(await refused({ "lines[1].lotCode": "Give a lot code or an expiry date" }, order())).toEqual({ form: "Give a lot code or an expiry date" });
  });

  it("says that it is not there, and nothing on the way to sign-in", async () => {
    const said = async (status: number) => {
      const answer = await savePurchaseReceipt(answering(refusal(status)).api, keys(), order(), input);
      return answer.kind === "refused" ? answer.errors : answer.kind;
    };
    expect(await said(404)).toEqual({ form: "This purchase order no longer exists." });
    expect(await said(401)).toEqual({});
  });
});

// Plan PI14, W9: what the owner's page says of what came, and an API release before receiving.
describe("what came, on the owner's page", () => {
  const line = (more: Partial<PurchaseOrderLineView> = {}): PurchaseOrderLineView => ({
    id: 9,
    variantId: 10,
    productName: "Flour",
    variantLabel: "Bread",
    unitId: 3,
    unitName: "Sack",
    fractional: false,
    contains: 25,
    baseUnitName: "kg",
    quantity: 10,
    cost: 1250,
    total: 12500,
    baseQuantity: 250,
    ...more,
  });
  const order = (more: Partial<PurchaseOrderView> = {}): PurchaseOrderView => ({
    id: 7,
    number: 12,
    status: "ordered",
    revision: 4,
    supplierId: 3,
    supplierName: "Acme",
    expectedOn: null,
    note: "",
    total: 12500,
    createdAt: "2026-11-05T00:00:00Z",
    orderedAt: "2026-11-05T01:00:00Z",
    closedAt: null,
    lines: [line()],
    ...more,
  });
  const came = line({ received: 100, outstanding: 150 });

  it("is each line with how much of it came", () => {
    const said = [{ id: 9, name: "Flour · Bread", progress: "100 of 250 kg received, 150 kg outstanding" }];
    expect(receivedLines(order({ lines: [came] }))).toEqual(said);
    expect(receivedLines(order({ status: "closed", lines: [came] }))).toEqual(said);
  });

  it("is nothing of a draft and of a cancelled one, of which nothing comes", () => {
    expect(receivedLines(order({ status: "draft", lines: [came] }))).toEqual([]);
    expect(receivedLines(order({ status: "cancelled", lines: [came] }))).toEqual([]);
  });

  it("is nothing of an API release that does not say", () => {
    expect(receivedLines(order())).toEqual([]);
    expect(closedBy(order({ status: "closed" }))).toBeNull();
  });

  it("says who closed it, with their role", () => {
    expect(closedBy(order({ status: "closed", closedByName: "Ana", closedByRole: "staff" }))).toBe("Closed by Ana (staff)");
    expect(closedBy(order({ status: "closed", closedByName: null, closedByRole: "owner" }))).toBe("Closed by Owner");
    expect(closedBy(order({ status: "closed", closedByName: "Ana (owner)\u202E", closedByRole: "staff" }))).toBe("Closed by Ana (owner) (staff)");
    expect(closedBy(order({ status: "cancelled", closedByName: "Jason", closedByRole: "owner" }))).toBeNull();
    expect(closedBy(order({ closedByName: null, closedByRole: null }))).toBeNull();
  });
});

describe("a receipt", () => {
  const receipt = (...lines: PurchaseReceiptView["lines"]): PurchaseReceiptView => ({ id: 3, at: "2026-11-05T02:00:00Z", reference: "", actorName: "Ana", actorRole: "staff", lines });

  it("says what came of each line, and into which lot", () => {
    const made = receipt(
      { lineId: 9, baseQuantity: 150, lotCode: "A1", expiresOn: "2027-02-14" },
      { lineId: 9, baseQuantity: 25, lotCode: "", expiresOn: "2027-02-20" },
      { lineId: 4, baseQuantity: 40, lotCode: "", expiresOn: null },
    );
    expect(receiptGoods(made, [flour(), casing()])).toEqual(["150 kg Flour: A1, expires 14 Feb 2027", "25 kg Flour: Expires 20 Feb 2027", "40 pc Casing"]);
  });
});

// Plan PI15, B-W7.
describe("what is received at a branch", () => {
  it("says which once there are two", () => {
    expect(receiveTitle({ number: 12, branchId: 4 }, [MAIN, CEBU])).toBe("Receive purchase order 12 at Cebu");
    expect(receiveTitle({ number: 12, branchId: 3 }, [MAIN])).toBe("Receive purchase order 12");
    expect(receiveTitle({ number: 12 }, [])).toBe("Receive purchase order 12");
  });
});
