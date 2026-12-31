import { describe, expect, it } from "vitest";
import type { LotView, ProductStockView, StockRowView } from "../api-types";
import { ApiError, type Verbs } from "./api";
import {
  expiryHint,
  lotField,
  readCorrectForm,
  readLotCountForm,
  readReceiveForm,
  readRemovalForm,
  readSortForm,
  RECEIVE_REASONS,
  saveCorrection,
  saveLotCount,
  saveReceipt,
  saveRemoval,
  saveSort,
  startLots,
  stopLots,
  stopLotsNotes,
  type LotStock,
  lotsOf,
} from "./lot-forms";
import { saveKey } from "./stock-forms";

// Plan PI12, WA2: the forms that change a variant's lots, and what a refusal does to them.

const NOW = new Date("2027-02-14T02:00:00Z");
/** Still the 13th in UTC, and the 14th in Manila. */
const JUST_AFTER_MIDNIGHT = new Date("2027-02-13T16:30:00Z");

const row = (more: Partial<StockRowView> = {}): StockRowView => ({
  id: 11,
  productId: 7,
  productName: "Tocino",
  variantLabel: "250 g",
  unitName: "Pack",
  active: true,
  lotsTracked: true,
  onHand: 14,
  withoutLot: 4,
  committed: 5,
  available: 9,
  reorderPoint: null,
  low: false,
  ...more,
});
const stock = (more: Partial<ProductStockView> = {}): ProductStockView => ({
  productId: 7,
  productName: "Tocino",
  tracked: true,
  lotsTracked: true,
  unitName: "Pack",
  fractional: false,
  variants: [row()],
  ...more,
});
const lot = (more: Partial<LotView> = {}): LotView => ({ id: 21, variantId: 11, code: "A1", expiresOn: "2027-02-20", onHand: 10, expired: false, daysLeft: 6, ...more });
const shown = (more: Partial<LotStock> = {}): LotStock => ({ ...stock(), lot: lot(), ...more });
const byTheKilo = stock({ unitName: "Kilo", fractional: true });

const form = (values: Record<string, string>) => {
  const data = new FormData();
  for (const [name, value] of Object.entries(values)) data.set(name, value);
  return data;
};

const WHOLE = "Enter a whole number from 1 to 9999999.";
const NOTE = { note: "a".repeat(201) };
const NOTE_REFUSED = { note: "Use 200 characters or fewer." };

// Plan PI14, W6: a form that receives several lines names a lot for each.
describe("the lot of one line of a form", () => {
  it("is read from the fields of that line", () => {
    const data = form({ "code-9": " A1 ", "expiresOn-9": "2027-02-20", "code-4": "", "expiresOn-4": "", code: "Another" });
    expect([lotField("code", 9), lotField("expiresOn", 9), lotField("code"), lotField("expiresOn")]).toEqual(["code-9", "expiresOn-9", "code", "expiresOn"]);
    expect(readCorrectForm(data, NOW, false, 9)).toEqual({ ok: true, input: { code: "A1", expiresOn: "2027-02-20" } });
    expect(readCorrectForm(data, NOW, false, 4)).toEqual({ ok: false, errors: { code: "Give a lot code or an expiry date." } });
    expect(readCorrectForm(data, NOW, true, 9)).toEqual({ ok: false, errors: { expiresOn: "Enter the whole date, or clear it." } });
  });
});

describe("the form that receives into a lot", () => {
  const receipt = { reason: "received", quantity: "10", code: "A1", expiresOn: "2027-02-20" };
  const read = (values: Record<string, string>, of = stock(), now = NOW) => readReceiveForm(form({ ...receipt, ...values }), of, now);
  const errors = (values: Record<string, string>, of?: ProductStockView) => {
    const answer = read(values, of);
    return answer.ok ? null : answer.errors;
  };

  it("reads the code, the date or both off the pack", () => {
    expect(read({ code: " A1 ", note: " From the plant " })).toEqual({
      ok: true,
      input: { reason: "received", quantity: 10, code: "A1", expiresOn: "2027-02-20", note: "From the plant" },
    });
    expect(read({ reason: "returned", expiresOn: "" })).toEqual({ ok: true, input: { reason: "returned", quantity: 10, code: "A1", expiresOn: undefined, note: undefined } });
    expect(read({ code: "" })).toEqual({ ok: true, input: { reason: "received", quantity: 10, code: undefined, expiresOn: "2027-02-20", note: undefined } });
    expect(read({ quantity: "0.125" }, byTheKilo).ok).toBe(true);
  });

  it("refuses what the API would, each under its field", () => {
    for (const reason of ["", "damaged", "delivered"]) expect(errors({ reason })).toEqual({ reason: "Choose a reason." });
    for (const quantity of ["", "0", "-5", "1.5", "10000000"]) expect(errors({ quantity }), quantity).toEqual({ quantity: WHOLE });
    expect(errors({ quantity: "0.0001" }, byTheKilo)).toEqual({ quantity: "Enter a number from 0.001 to 9999999.999, with up to 3 decimals." });
    expect(errors({ code: "a".repeat(41) })).toEqual({ code: "Use 40 characters or fewer." });
    expect(errors({ code: "a".repeat(40) })).toBeNull();
    expect(errors({ code: "  ", expiresOn: "" })).toEqual({ code: "Give a lot code or an expiry date." });
    for (const expiresOn of ["2027-02-30", "soon", "20/02/2027"]) expect(errors({ expiresOn }), expiresOn).toEqual({ expiresOn: "Enter a date such as 2027-02-20." });
    expect(errors(NOTE)).toEqual(NOTE_REFUSED);
  });

  it("asks to check a year before 2000 or more than ten years ahead, by the day in Manila", () => {
    for (const expiresOn of ["1999-12-31", "2037-02-15", "2072-02-14"]) expect(errors({ expiresOn }), expiresOn).toEqual({ expiresOn: "Check the year." });
    for (const expiresOn of ["2000-01-01", "2037-02-14"]) expect(errors({ expiresOn }), expiresOn).toBeNull();
    expect(read({ expiresOn: "2037-02-14" }, stock(), JUST_AFTER_MIDNIGHT).ok).toBe(true);
  });

  it("does not save a date that is typed in part as no date", () => {
    expect(readReceiveForm(form({ ...receipt, expiresOn: "" }), stock(), NOW, true)).toEqual({ ok: false, errors: { expiresOn: "Enter the whole date, or clear it." } });
  });

  it("offers the reasons that bring goods in", () => {
    expect(RECEIVE_REASONS.map(({ reason }) => reason)).toEqual(["received", "returned"]);
  });
});

// Plan PI12, WB2
describe("the form that sorts goods into a lot", () => {
  const sorted = { quantity: "3", code: "A1", expiresOn: "2027-02-20" };
  const read = (values: Record<string, string>, of = stock()) => readSortForm(form({ ...sorted, ...values }), of, NOW);

  it("reads how many, and the code, the date or both off the pack", () => {
    expect(read({ code: " A1 ", note: " From the shelf " })).toEqual({ ok: true, input: { quantity: 3, code: "A1", expiresOn: "2027-02-20", note: "From the shelf" } });
    expect(read({ code: "" })).toEqual({ ok: true, input: { quantity: 3, code: undefined, expiresOn: "2027-02-20", note: undefined } });
    expect(read({ quantity: "0.125" }, byTheKilo).ok).toBe(true);
  });

  it("refuses what the API would, each under its field", () => {
    expect(read({ quantity: "0" })).toEqual({ ok: false, errors: { quantity: WHOLE } });
    expect(read({ code: "a".repeat(41) })).toEqual({ ok: false, errors: { code: "Use 40 characters or fewer." } });
    expect(read({ code: "", expiresOn: "" })).toEqual({ ok: false, errors: { code: "Give a lot code or an expiry date." } });
    expect(read({ expiresOn: "2037-02-15" })).toEqual({ ok: false, errors: { expiresOn: "Check the year." } });
    expect(read(NOTE)).toEqual({ ok: false, errors: NOTE_REFUSED });
    expect(readSortForm(form({ ...sorted, expiresOn: "" }), stock(), NOW, true)).toEqual({ ok: false, errors: { expiresOn: "Enter the whole date, or clear it." } });
  });
});

// Plan PI12, WB2
describe("the form that corrects a lot", () => {
  const read = (code: string, expiresOn: string) => readCorrectForm(form({ code, expiresOn }), NOW);

  it("sends the whole code and date, without the one that is none", () => {
    expect(read(" A2 ", "2027-02-20")).toEqual({ ok: true, input: { code: "A2", expiresOn: "2027-02-20" } });
    expect(read("", "2027-02-20")).toEqual({ ok: true, input: { code: undefined, expiresOn: "2027-02-20" } });
    expect(read("A2", "")).toEqual({ ok: true, input: { code: "A2", expiresOn: undefined } });
  });

  it("refuses what the API would, each under its field", () => {
    expect(read("", "")).toEqual({ ok: false, errors: { code: "Give a lot code or an expiry date." } });
    expect(read("a".repeat(41), "1999-12-31")).toEqual({ ok: false, errors: { code: "Use 40 characters or fewer.", expiresOn: "Check the year." } });
    expect(readCorrectForm(form({ code: "A2", expiresOn: "" }), NOW, true)).toEqual({ ok: false, errors: { expiresOn: "Enter the whole date, or clear it." } });
  });
});

describe("the hint of a date", () => {
  it("says that it has passed, which still saves", () => {
    expect(expiryHint("2027-02-13", NOW)).toBe("This date has passed.");
    expect(expiryHint("2027-02-13", JUST_AFTER_MIDNIGHT)).toBe("This date has passed.");
    expect(readReceiveForm(form({ reason: "received", quantity: "1", expiresOn: "2027-02-13" }), stock(), NOW).ok).toBe(true);
  });

  it("is none for a day that is still good, and for what is no date", () => {
    for (const text of ["2027-02-14", "2027-02-15", "", "2027-02-", "0001-02-30"]) expect(expiryHint(text, NOW), text).toBeNull();
  });
});

describe("the form that writes off from a lot", () => {
  it("reads a reason that takes from stock, a quantity and a note", () => {
    expect(readRemovalForm(form({ reason: "spoiled", quantity: "3", note: "" }), shown())).toEqual({ ok: true, input: { reason: "spoiled", quantity: 3, note: undefined } });
  });

  it("refuses what the API would", () => {
    for (const reason of ["", "received", "returned"]) expect(readRemovalForm(form({ reason, quantity: "3" }), shown())).toEqual({ ok: false, errors: { reason: "Choose a reason." } });
    expect(readRemovalForm(form({ reason: "lost", quantity: "0" }), shown())).toEqual({ ok: false, errors: { quantity: WHOLE } });
    expect(readRemovalForm(form({ reason: "lost", quantity: "1", ...NOTE }), shown())).toEqual({ ok: false, errors: NOTE_REFUSED });
  });
});

describe("the form that counts a lot", () => {
  it("sends what the lot was shown to hold with the count, which may be 0", () => {
    expect(readLotCountForm(form({ counted: "0" }), shown())).toEqual({ ok: true, input: { counted: 0, expectedOnHand: 10, note: undefined } });
  });

  it("refuses what the API would", () => {
    for (const counted of ["", "-1", "1.5"]) {
      expect(readLotCountForm(form({ counted }), shown()), counted).toEqual({ ok: false, errors: { counted: "Enter a whole number from 0 to 9999999." } });
    }
    expect(readLotCountForm(form({ counted: "1", ...NOTE }), shown())).toEqual({ ok: false, errors: NOTE_REFUSED });
  });
});

/** An API that gives these answers in turn to what is sent, and what is there now to a read. */
function fakeApi(answers: unknown[], now: { stock?: ProductStockView; lots?: LotView[] } | Error = {}) {
  const sent: { path: string; body: unknown }[] = [];
  const reads: string[] = [];
  const post: Verbs["post"] = async <T,>(path: string, body?: unknown): Promise<T> => {
    sent.push({ path, body });
    const next = answers.shift();
    if (next instanceof Error) throw next;
    return next as T;
  };
  const get: Verbs["get"] = async <T,>(path: string) => {
    reads.push(path);
    if (now instanceof Error) throw now;
    return (path === "/stock/11/lots" ? { items: now.lots ?? [lot()] } : (now.stock ?? stock())) as T;
  };
  return { api: { get, post, put: post }, sent, reads };
}
const refusal = (status: number, detail?: string, errors?: Record<string, string>) => new ApiError({ status, detail, errors });
const lost = () => new TypeError("Failed to fetch");
const keys = () => {
  let made = 0;
  return saveKey(() => `k${(made += 1)}`);
};
const keysOf = (sent: { body: unknown }[]) => sent.map(({ body }) => (body as { idempotencyKey: string }).idempotencyKey);

const receipt = { reason: "received" as const, quantity: 10, code: "A1" };
const sorted = { quantity: 3, code: "A1" };
const removal = { reason: "lost" as const, quantity: 3 };
const counted = { counted: 8, expectedOnHand: 10 };
const change = { level: row(), lot: lot(), movement: {} };

type Press = (api: ReturnType<typeof fakeApi>["api"], key: ReturnType<typeof keys>) => Promise<unknown>;
const SAVES: [string, string, object, Press][] = [
  ["a receipt", "/stock/11/lots", receipt, (api, key) => saveReceipt(api, key, stock(), row(), receipt)],
  ["a sort", "/stock/11/sorts", sorted, (api, key) => saveSort(api, key, stock(), row(), sorted)],
  ["a removal", "/lots/21/removals", removal, (api, key) => saveRemoval(api, key, shown(), removal)],
  ["a count", "/lots/21/counts", counted, (api, key) => saveLotCount(api, key, shown(), counted)],
];

describe.each(SAVES)("the save of %s", (_name, path, input, press) => {
  it("keeps its key until it is settled, and then has a new one", async () => {
    const { api, sent } = fakeApi([lost(), refusal(422, "x", { note: "No" }), {}, change, refusal(409, "A rule"), change]);
    const key = keys();
    expect(await press(api, key)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    expect(await press(api, key)).toEqual({ kind: "refused", errors: { note: "No" } });
    expect(await press(api, key)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    expect(await press(api, key)).toEqual({ kind: "saved", result: change });
    expect(await press(api, key)).toMatchObject({ kind: "changed", message: "A rule" });
    await press(api, key);
    expect(keysOf(sent)).toEqual(["k1", "k1", "k1", "k1", "k2", "k3"]);
    expect(sent[0]).toEqual({ path, body: { ...input, idempotencyKey: "k1" } });
  });

  it("ends when lots or stock are no longer tracked", async () => {
    expect(await press(fakeApi([refusal(409)], { stock: stock({ lotsTracked: false }) }).api, keys())).toEqual({ kind: "over", message: "Tocino is no longer tracked by lot." });
    expect(await press(fakeApi([refusal(409)], { stock: stock({ tracked: false }) }).api, keys())).toEqual({ kind: "over", message: "Tocino is no longer tracked." });
  });

  it("shows the refusal's own sentence when nothing it showed moved", async () => {
    for (const detail of ["This variant already has 50 lots with stock", "Lots are not tracked for this product", "Idempotency key already used"]) {
      expect(await press(fakeApi([refusal(409, detail)]).api, keys())).toMatchObject({ kind: "changed", message: detail });
    }
  });

  it("shows a refusal of a field under it", async () => {
    const errors = { quantity: "Only 7 in this lot: count it instead", code: "Give a lot code or an expiry date", expiresOn: "Check the year" };
    expect(await press(fakeApi([refusal(422, "x", errors)]).api, keys())).toEqual({ kind: "refused", errors });
  });

  it("asks to try again when what is there now cannot be read", async () => {
    expect(await press(fakeApi([refusal(409)], lost()).api, keys())).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
  });
});

describe("a conflict on a lot", () => {
  const nowHolds = (figure: number) => `This lot now holds ${figure}. It changed since you opened this, or an earlier save went through: check before saving again.`;

  it("whose figure moved shows it, and the next count goes by it", async () => {
    const { api, reads } = fakeApi([refusal(409, "This lot now holds 99")], { lots: [lot({ id: 22 }), lot({ onHand: 7 })] });
    const save = await saveLotCount(api, keys(), shown(), counted);
    expect(save).toEqual({ kind: "changed", stock: shown({ lot: lot({ onHand: 7 }) }), message: nowHolds(7) });
    expect(reads.sort()).toEqual(["/products/7/stock", "/stock/11/lots"]);
    if (save.kind !== "changed") throw new Error("not changed");
    expect(readLotCountForm(form({ counted: "8" }), save.stock)).toMatchObject({ input: { expectedOnHand: 7 } });
  });

  it("that is gone from the list, which has only lots with stock, holds 0", async () => {
    const { api } = fakeApi([refusal(409)], { lots: [] });
    expect(await saveLotCount(api, keys(), shown(), counted)).toEqual({ kind: "changed", stock: shown({ lot: lot({ onHand: 0 }) }), message: nowHolds(0) });
  });

  it("of a receipt goes by what is on hand of the variant", async () => {
    const now = stock({ variants: [row({ onHand: 9 })] });
    expect(await saveReceipt(fakeApi([refusal(409, "A rule")], { stock: now }).api, keys(), stock(), row(), receipt)).toEqual({
      kind: "changed",
      stock: now,
      message: "On hand is now 9. It changed since you opened this, or an earlier save went through: check before saving again.",
    });
  });
});

// Plan PI12, WB2
describe("a conflict on a sort", () => {
  it("goes by what is without a lot, the figure its dialog shows", async () => {
    const now = stock({ variants: [row({ withoutLot: 2 })] });
    expect(await saveSort(fakeApi([refusal(409, "A rule")], { stock: now }).api, keys(), stock(), row(), sorted)).toEqual({
      kind: "changed",
      stock: now,
      message: "Without a lot is now 2. It changed since you opened this, or an earlier save went through: check before saving again.",
    });
  });
});

// Plan PI12, WB2
describe("the save of a correction", () => {
  const input = { code: "A2", expiresOn: "2027-02-20" };

  it("sends the whole code and date and resolves with the lot", async () => {
    const { api, sent } = fakeApi([lot({ code: "A2" })]);
    expect(await saveCorrection(api, shown(), input)).toEqual({ kind: "saved", result: lot({ code: "A2" }) });
    expect(sent).toEqual([{ path: "/lots/21", body: input }]);
  });

  it("shows why another lot stands in its way, whatever is still tracked", async () => {
    for (const now of [stock(), stock({ tracked: false, lotsTracked: false })]) {
      const answer = await saveCorrection(fakeApi([refusal(409, "Another lot has this code and date")], { stock: now }).api, shown(), input);
      expect(answer).toMatchObject({ kind: "changed", message: "Another lot has this code and date" });
    }
  });

  it("shows a refusal of a field under it, and asks to try again when the answer is lost", async () => {
    expect(await saveCorrection(fakeApi([refusal(422, "x", { expiresOn: "Check the year" })]).api, shown(), input)).toEqual({ kind: "refused", errors: { expiresOn: "Check the year" } });
    expect(await saveCorrection(fakeApi([lost()]).api, shown(), input)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
  });
});

// Plan PI12, WB2
describe("what the dialog that turns lots off says", () => {
  const EMPTIED = "What is in its lots is then without a lot, and goods come in without one. The lots stay in its history.";

  it("is what becomes of the lots", () => {
    expect(stopLotsNotes(stock({ variants: [row({ expired: 0 })] }))).toEqual([EMPTIED]);
  });

  it("warns of the expired goods that resellers could order again, of every variant together", () => {
    expect(stopLotsNotes(stock({ variants: [row({ expired: 4 }), row({ id: 12, expired: 0 })] }))).toEqual([
      EMPTIED,
      "4 expired Pack will count as available again. Write them off first if they must not be sold.",
    ]);
    const kilos = stock({ unitName: "Kilo", variants: [row({ expired: 0.1 }), row({ id: 12, expired: 0.2 })] });
    expect(stopLotsNotes(kilos)[1]).toBe("0.3 expired Kilo will count as available again. Write them off first if they must not be sold.");
  });

  it("is that they have to be empty first on an API release that does not empty them", () => {
    expect(stopLotsNotes(stock())).toEqual(["Its lots have to be empty first. They stay in its history, and goods then come in without a lot."]);
  });
});

describe("turning lots on and off", () => {
  const off = stock({ lotsTracked: false });

  it("asks the API and resolves with what it says now", async () => {
    const { api, sent } = fakeApi([stock(), off]);
    expect(await startLots(api, off)).toEqual({ kind: "saved", result: stock() });
    expect(await stopLots(api, stock())).toEqual({ kind: "saved", result: off });
    expect(sent.map((each) => each.path)).toEqual(["/products/7/lot-tracking/start", "/products/7/lot-tracking/stop"]);
  });

  it("ends when it was done already", async () => {
    expect(await startLots(fakeApi([refusal(409)]).api, off)).toEqual({ kind: "over", message: "Tocino is already tracked by lot." });
    expect(await stopLots(fakeApi([refusal(409)], { stock: off }).api, stock())).toEqual({ kind: "over", message: "Tocino is no longer tracked by lot." });
    expect(await startLots(fakeApi([refusal(409)], { stock: stock({ tracked: false, lotsTracked: false }) }).api, off)).toEqual({ kind: "over", message: "Tocino is no longer tracked." });
  });

  it("shows the rule that refuses it", async () => {
    expect(await stopLots(fakeApi([refusal(409, "Empty the lots first")]).api, stock())).toEqual({ kind: "changed", stock: stock(), message: "Empty the lots first" });
  });
});

// Plan PI15, A-W1: goods that name no lot yet are at the branch of the row; a lot is at its own.
describe("the branch of a row", () => {
  it.each<[string, object, (api: ReturnType<typeof fakeApi>["api"], of: ProductStockView) => Promise<unknown>]>([
    ["a receipt", receipt, (api, of) => saveReceipt(api, keys(), of, row(), receipt)],
    ["a sort", sorted, (api, of) => saveSort(api, keys(), of, row(), sorted)],
  ])("goes with %s, and none from an API release before branches", async (_name, input, save) => {
    const { api, sent } = fakeApi([change, change]);
    await save(api, stock({ variants: [row({ id: 12, branchId: 8 }), row({ branchId: 3 })] }));
    await save(api, stock());
    const body = { ...input, idempotencyKey: "k1" };
    expect(sent.map((each) => JSON.parse(JSON.stringify(each.body)))).toEqual([{ ...body, branchId: 3 }, body]);
  });
});

// Plan PI15, A-W1. This dashboard may still run once a variant has a row at each of two branches.
describe("a form opened on one of two rows of a variant", () => {
  const main = row({ branchId: 3, withoutLot: 14 });
  const cebu = row({ branchId: 4, withoutLot: 7 });
  const both = stock({ variants: [main, cebu] });

  it.each<[string, object, (api: ReturnType<typeof fakeApi>["api"], opened: StockRowView) => Promise<unknown>]>([
    ["a receipt", receipt, (api, opened) => saveReceipt(api, keys(), both, opened, receipt)],
    ["a sort", sorted, (api, opened) => saveSort(api, keys(), both, opened, sorted)],
  ])("sends %s to the branch of that row", async (_name, input, save) => {
    const { api, sent } = fakeApi([change, change]);
    await save(api, cebu);
    await save(api, main);
    const body = { ...input, idempotencyKey: "k1" };
    expect(sent.map((each) => each.body)).toEqual([{ ...body, branchId: 4 }, { ...body, branchId: 3 }]);
  });

  it("sorts by what is without a lot in that row", async () => {
    const now = stock({ variants: [main, { ...cebu, withoutLot: 2 }] });
    const answer = await saveSort(fakeApi([refusal(409, "A rule")], { stock: now }).api, keys(), both, cebu, sorted);
    expect(answer).toMatchObject({ kind: "changed", message: expect.stringContaining("Without a lot is now 2.") });
  });
});

// Plan PI15, B-W7: the lots on a variant's page, and of a dialog on one, are those of one branch.
describe("the lots of a variant at a branch", () => {
  const asks = async (branchId?: number) => {
    const { api, reads } = fakeApi([refusal(409)]);
    await lotsOf(api, 11, branchId);
    await saveLotCount(api, keys(), shown({ lot: lot({ branchId }) }), counted);
    return reads.filter((path) => path.startsWith("/stock/11/lots"));
  };

  it("are asked for with it, and again when a save was overtaken", async () => {
    expect(await asks(4)).toEqual(["/stock/11/lots?branchId=4", "/stock/11/lots?branchId=4"]);
    expect(await asks()).toEqual(["/stock/11/lots", "/stock/11/lots"]);
  });
});
