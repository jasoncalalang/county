import { describe, expect, it } from "vitest";
import type { ProductStockView, StockRowView } from "../api-types";
import { ApiError, type Verbs } from "./api";
import { CEBU, MAIN } from "./branches.fixtures";
import {
  adjustReasons,
  countedField,
  openingFigures,
  readAdjustForm,
  readCountForm,
  readOpeningForm,
  readReorderForm,
  rowIn,
  REASONS,
  saveAdjustment,
  saveCount,
  saveKey,
  saveReorderPoint,
  startTracking,
  stopTracking,
  stockOf,
} from "./stock-forms";

// Plan PI11, W2 to W4: the four forms that change stock, the key of a save, and what a refusal does.

const row = (id: number, variantLabel: string, more: Partial<StockRowView> = {}): StockRowView => ({
  id,
  productId: 7,
  productName: "Tocino",
  variantLabel,
  unitName: "Pack",
  active: true,
  onHand: 40,
  committed: 5,
  available: 35,
  reorderPoint: null,
  low: false,
  ...more,
});
const row11 = row(11, "250 g");
const row12 = row(12, "500 g");
const stock = (more: Partial<ProductStockView> = {}): ProductStockView => ({
  productId: 7,
  productName: "Tocino",
  tracked: true,
  unitName: "Pack",
  fractional: false,
  variants: [row(11, "250 g"), row(12, "500 g", { onHand: 0, committed: 20, available: -20 })],
  ...more,
});
const byTheKilo = stock({ unitName: "Kilo", fractional: true });

const form = (values: Record<string, string>) => {
  const data = new FormData();
  for (const [name, value] of Object.entries(values)) data.set(name, value);
  return data;
};

const ABOVE_NOTHING = "Enter a whole number from 1 to 9999999.";
const WHOLE = "Enter a whole number from 0 to 9999999.";
const DECIMAL = "Enter a number from 0 to 9999999.999, with up to 3 decimals.";

describe("the adjust form", () => {
  it("reads a reason, a quantity above 0 and a note, trimmed", () => {
    expect(readAdjustForm(form({ reason: "received", quantity: " 10 ", note: " From the plant " }), stock())).toEqual({
      ok: true,
      input: { reason: "received", quantity: 10, note: "From the plant" },
    });
    expect(readAdjustForm(form({ reason: "own_use", quantity: "0.125", note: "  " }), byTheKilo)).toEqual({
      ok: true,
      input: { reason: "own_use", quantity: 0.125, note: undefined },
    });
  });

  it("refuses what the API would, each under its field", () => {
    const refused = (quantity: string, of = stock()) => {
      const read = readAdjustForm(form({ reason: "lost", quantity }), of);
      return read.ok ? null : read.errors.quantity;
    };
    for (const text of ["", "0", "-5", "1.5", "10000000", "1e3", "ten"]) expect(refused(text), text).toBe(ABOVE_NOTHING);
    for (const text of ["", "0", "0.000", "0.0001", "10000000", "-1"]) {
      expect(refused(text, byTheKilo), text).toBe("Enter a number from 0.001 to 9999999.999, with up to 3 decimals.");
    }
    expect(refused("9999999")).toBeNull();
    expect(refused("9999999.999", byTheKilo)).toBeNull();
    for (const reason of ["", "delivered", "count"]) {
      expect(readAdjustForm(form({ reason, quantity: "1" }), stock())).toEqual({ ok: false, errors: { reason: "Choose a reason." } });
    }
    expect(readAdjustForm(form({ reason: "lost", quantity: "1", note: "a".repeat(201) }), stock())).toEqual({
      ok: false,
      errors: { note: "Use 200 characters or fewer." },
    });
    expect(readAdjustForm(form({ reason: "lost", quantity: "1", note: "a".repeat(200) }), stock()).ok).toBe(true);
  });

  it("counts the characters of a note as the API does, an emoji as two", () => {
    const noted = (emoji: number) => readAdjustForm(form({ reason: "lost", quantity: "1", note: "\u{1F4E6}".repeat(emoji) }), stock());
    expect(noted(101)).toEqual({ ok: false, errors: { note: "Use 200 characters or fewer." } });
    expect(noted(100).ok).toBe(true);
  });

  // Plan PI12, WA3: with lots on, goods in name a lot in a form of their own.
  it("offers only the reasons that take from stock when lots are on", () => {
    expect(adjustReasons(stock())).toEqual(REASONS);
    expect(adjustReasons(stock({ lotsTracked: false }))).toEqual(REASONS);
    expect(adjustReasons(stock({ lotsTracked: true })).map(({ label }) => label)).toEqual(["Takes from stock"]);
  });

  it("offers each reason by the way it moves stock", () => {
    expect(REASONS.map(({ label, reasons }) => [label, reasons.map(({ reason }) => reason)])).toEqual([
      ["Adds to stock", ["received", "returned"]],
      ["Takes from stock", ["damaged", "spoiled", "lost", "own_use"]],
    ]);
  });
});

describe("the count form", () => {
  it("sends the figure shown as on hand with the count, which may be 0", () => {
    expect(readCountForm(form({ counted: "37" }), stock(), row11)).toEqual({ ok: true, input: { counted: 37, expectedOnHand: 40, note: undefined } });
    expect(readCountForm(form({ counted: "0", note: "Freezer 2" }), stock(), row12)).toEqual({
      ok: true,
      input: { counted: 0, expectedOnHand: 0, note: "Freezer 2" },
    });
  });

  it("refuses what the API would", () => {
    for (const text of ["", "-1", "1.5", "10000000"]) {
      expect(readCountForm(form({ counted: text }), stock(), row11), text).toEqual({ ok: false, errors: { counted: WHOLE } });
    }
    expect(readCountForm(form({ counted: "0.0001" }), byTheKilo, row11)).toEqual({ ok: false, errors: { counted: DECIMAL } });
    expect(readCountForm(form({ counted: "1", note: "a".repeat(201) }), stock(), row11).ok).toBe(false);
  });
});

describe("the form that starts tracking", () => {
  const typed = (small: string, large: string) => form({ [countedField({ id: 11 })]: small, [countedField({ id: 12 })]: large });

  it("sends a count of every variant with the figure shown as promised", () => {
    expect(readOpeningForm(typed("40", "0"), stock())).toEqual({
      ok: true,
      input: {
        counts: [
          { variantId: 11, counted: 40, expectedCommitted: 5 },
          { variantId: 12, counted: 0, expectedCommitted: 20 },
        ],
      },
    });
  });

  it("needs a count for every variant", () => {
    expect(readOpeningForm(typed("40", ""), stock())).toEqual({ ok: false, errors: { [countedField({ id: 12 })]: WHOLE } });
    expect(readOpeningForm(typed("-1", "1.5"), stock())).toEqual({
      ok: false,
      errors: { [countedField({ id: 11 })]: WHOLE, [countedField({ id: 12 })]: WHOLE },
    });
  });

  it("says what a count leaves available before it is saved", () => {
    expect(openingFigures({ committed: 5 }, "", false)).toBe("5 promised");
    expect(openingFigures({ committed: 5 }, "x", false)).toBe("5 promised");
    expect(openingFigures({ committed: 5 }, "40", false)).toBe("5 promised, so 35 available");
    expect(openingFigures({ committed: 20 }, "15", false)).toBe("20 promised, so short by 5");
    expect(openingFigures({ committed: 0.1 }, "0.3", true)).toBe("0.1 promised, so 0.2 available");
  });
});

describe("the reorder point form", () => {
  it("sends the point, or null when nothing is typed", () => {
    expect(readReorderForm(form({ reorderPoint: "12" }), stock())).toEqual({ ok: true, input: { reorderPoint: 12 } });
    expect(readReorderForm(form({ reorderPoint: "0" }), stock())).toEqual({ ok: true, input: { reorderPoint: 0 } });
    expect(readReorderForm(form({ reorderPoint: " " }), stock())).toEqual({ ok: true, input: { reorderPoint: null } });
  });

  it("refuses what the API would", () => {
    for (const text of ["-1", "1.5", "10000000"]) expect(readReorderForm(form({ reorderPoint: text }), stock())).toEqual({ ok: false, errors: { reorderPoint: WHOLE } });
    expect(readReorderForm(form({ reorderPoint: "1.0001" }), byTheKilo)).toEqual({ ok: false, errors: { reorderPoint: DECIMAL } });
  });
});

/** An API that gives these answers in turn to what is sent, and `now` to a read of the stock. */
function fakeApi(answers: unknown[], now: ProductStockView | Error = stock()) {
  const sent: { path: string; body: unknown }[] = [];
  const reads: string[] = [];
  const answer = async <T,>(path: string, body?: unknown): Promise<T> => {
    sent.push({ path, body });
    const next = answers.shift();
    if (next instanceof Error) throw next;
    return next as T;
  };
  const get: Verbs["get"] = async <T,>(path: string) => {
    reads.push(path);
    if (now instanceof Error) throw now;
    return now as T;
  };
  return { api: { get, post: answer, put: answer }, sent, reads };
}
const refusal = (status: number, detail?: string, errors?: Record<string, string>) => new ApiError({ status, detail, errors });
const lost = () => new TypeError("Failed to fetch");
/** Keys k1, k2 and so on. */
const keys = () => {
  let made = 0;
  return saveKey(() => `k${(made += 1)}`);
};
const keysOf = (sent: { body: unknown }[]) => sent.map(({ body }) => (body as { idempotencyKey: string }).idempotencyKey);
const received = { reason: "received" as const, quantity: 10 };
const counted = { counted: 37, expectedOnHand: 40 };

type Press = (api: ReturnType<typeof fakeApi>["api"], key: ReturnType<typeof keys>) => Promise<unknown>;

describe.each<[string, string, Press]>([
  ["an adjustment", "/stock/11/adjustments", (api, key) => saveAdjustment(api, key, stock(), row11, received)],
  ["a count", "/stock/11/counts", (api, key) => saveCount(api, key, stock(), row11, counted)],
])("the key of %s", (_name, path, press) => {
  it("is the same until an answer arrives and after a refusal, and new after a save and a conflict", async () => {
    const change = { level: row(11, "250 g"), movement: {} };
    const { api, sent } = fakeApi([lost(), lost(), change, refusal(422, "x", { note: "No" }), refusal(409), change]);
    const key = keys();
    expect(await press(api, key)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    await press(api, key);
    expect(await press(api, key)).toEqual({ kind: "saved", result: change });
    for (let i = 0; i < 3; i += 1) await press(api, key);
    expect(keysOf(sent)).toEqual(["k1", "k1", "k1", "k2", "k2", "k3"]);
    expect(new Set(sent.map((each) => each.path))).toEqual(new Set([path]));
  });

  // The API may have saved before the edge answered 502 or 504 for it, or refused the next press itself with a 429.
  it("is the same after an answer that does not say whether it was saved", async () => {
    const change = { level: row(11, "250 g"), movement: {} };
    const { api, sent } = fakeApi([refusal(502), refusal(504), refusal(500), refusal(429), change, change]);
    const key = keys();
    for (let i = 0; i < 4; i += 1) expect(await press(api, key)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    expect(await press(api, key)).toEqual({ kind: "saved", result: change });
    await press(api, key);
    expect(keysOf(sent)).toEqual(["k1", "k1", "k1", "k1", "k1", "k2"]);
  });

  // `api.ts` reads a 2xx whose body was cut off as {}: it was saved, but nothing says what is on hand.
  it("is the same after an answer that does not hold the level", async () => {
    const change = { level: row(11, "250 g"), movement: {} };
    const { api, sent } = fakeApi([{}, change, change]);
    const key = keys();
    expect(await press(api, key)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    expect(await press(api, key)).toEqual({ kind: "saved", result: change });
    await press(api, key);
    expect(keysOf(sent)).toEqual(["k1", "k1", "k2"]);
  });

  // The API reads the body before the key, so a 422 may come back under a key that an unanswered press has spent.
  it("is the same after a refusal that follows a lost answer, so that the corrected save is a conflict", async () => {
    const { api, sent } = fakeApi([refusal(502), refusal(422, "x", { note: "No" }), refusal(409), refusal(409)]);
    const key = keys();
    await press(api, key);
    expect(await press(api, key)).toEqual({ kind: "refused", errors: { note: "No" } });
    expect(await press(api, key)).toMatchObject({ kind: "changed" });
    await press(api, key);
    expect(keysOf(sent)).toEqual(["k1", "k1", "k1", "k2"]);
  });

  // Edited after a 502 it is a 409, and "try again" does not say that the first press was saved.
  it("is the same after a conflict until the figures now are shown", async () => {
    const key = keys();
    const unread = fakeApi([refusal(409)], lost());
    expect(await press(unread.api, key)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    const read = fakeApi([refusal(409), refusal(409)]);
    expect(await press(read.api, key)).toMatchObject({ kind: "changed" });
    await press(read.api, key);
    expect(keysOf([...unread.sent, ...read.sent])).toEqual(["k1", "k1", "k2"]);
  });
});

describe("a conflict", () => {
  const NOW = "On hand is now 10. It changed since you opened this, or an earlier save went through: check before saving again.";
  const now = stock({ variants: [row(11, "250 g", { onHand: 10 }), row(12, "500 g")] });

  it.each(["Idempotency key already used", "Stock on hand is now 10", "Anything 99"])(
    "of a tracked product shows what is on hand now, by a new read and never by the refusal: %s",
    async (detail) => {
      const { api, reads } = fakeApi([refusal(409, detail), refusal(409, detail)], now);
      expect(await saveAdjustment(api, keys(), stock(), row11, received)).toEqual({ kind: "changed", stock: now, message: NOW });
      const save = await saveCount(api, keys(), stock(), row11, counted);
      expect(save).toEqual({ kind: "changed", stock: now, message: NOW });
      expect(reads).toEqual(["/products/7/stock", "/products/7/stock"]);
      // The next count goes with the figure read now.
      if (save.kind !== "changed") throw new Error("not changed");
      expect(readCountForm(form({ counted: "37" }), save.stock, row11)).toEqual({ ok: true, input: { counted: 37, expectedOnHand: 10, note: undefined } });
    },
  );

  it("of a product no longer tracked ends the dialog", async () => {
    const over = { kind: "over", message: "Tocino is no longer tracked." };
    const { api } = fakeApi([refusal(409), refusal(409), refusal(409), refusal(409)], stock({ tracked: false }));
    expect(await saveAdjustment(api, keys(), stock(), row11, received)).toEqual(over);
    expect(await saveCount(api, keys(), stock(), row11, counted)).toEqual(over);
    expect(await saveReorderPoint(api, stock(), row11, { reorderPoint: 5 })).toEqual(over);
    expect(await stopTracking(api, stock())).toEqual(over);
  });

  it("of a start shows what is promised now, and ends when another start was first", async () => {
    const counting = stock({ tracked: false });
    const promised = stock({ tracked: false, variants: [row(11, "250 g", { committed: 0 }), row(12, "500 g", { committed: 20 })] });
    const input = { counts: [{ variantId: 11, counted: 40, expectedCommitted: 5 }] };
    const first = fakeApi([refusal(409)], promised);
    const save = await startTracking(first.api, counting, input);
    expect(save).toEqual({
      kind: "changed",
      stock: promised,
      message: "Orders changed while you were counting. Promised now: Tocino · 250 g 0, Tocino · 500 g 20. Check before saving again.",
    });
    expect(first.sent).toEqual([{ path: "/products/7/stock-tracking/start", body: input }]);
    if (save.kind !== "changed") throw new Error("not changed");
    const again = readOpeningForm(form({ [countedField({ id: 11 })]: "40", [countedField({ id: 12 })]: "0" }), save.stock);
    expect(again.ok && again.input.counts.map((count) => count.expectedCommitted)).toEqual([0, 20]);
    expect(await startTracking(fakeApi([refusal(409)], stock()).api, counting, input)).toEqual({ kind: "over", message: "Tocino is already tracked." });
  });

  // Plan PI12, WA4: with lots a conflict may be a rule, and its sentence is the only way out.
  it("that left every figure shown as it was shows its own sentence", async () => {
    const byLot = stock({ lotsTracked: true });
    const RECEIVE = "This product is tracked by lot: receive into a lot";
    const { api } = fakeApi([refusal(409, RECEIVE), refusal(409, "Idempotency key already used"), refusal(409, "Stop lot tracking first"), refusal(409)], byLot);
    expect(await saveAdjustment(api, keys(), stock(), row11, received)).toEqual({ kind: "changed", stock: byLot, message: RECEIVE });
    expect(await saveCount(api, keys(), stock(), row11, counted)).toEqual({ kind: "changed", stock: byLot, message: "Idempotency key already used" });
    expect(await stopTracking(api, stock())).toEqual({ kind: "changed", stock: byLot, message: "Stop lot tracking first" });
    expect(await stopTracking(api, stock())).toEqual({ kind: "changed", stock: byLot, message: "Could not save, try again" });
  });

  it("that is a rule says what is on hand now all the same when that moved too", async () => {
    const { api } = fakeApi([refusal(409, "This product is tracked by lot: receive into a lot")], now);
    expect(await saveAdjustment(api, keys(), stock(), row11, received)).toEqual({ kind: "changed", stock: now, message: NOW });
  });

  it("of a start whose orders are as they were shows its own sentence", async () => {
    const counting = stock({ tracked: false });
    const { api } = fakeApi([refusal(409, "Another rule")], counting);
    expect(await startTracking(api, counting, { counts: [] })).toEqual({ kind: "changed", stock: counting, message: "Another rule" });
  });

  it("whose new read fails asks to try again", async () => {
    const { api } = fakeApi([refusal(409)], lost());
    expect(await saveCount(api, keys(), stock(), row11, counted)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
  });
});

describe("any other refusal", () => {
  const refused = async (error: Error) => {
    const save = await saveAdjustment(fakeApi([error]).api, keys(), stock(), row11, received);
    return save.kind === "refused" ? save.errors : save;
  };

  it("is shown under its field, or on the form", async () => {
    expect(await refused(refusal(422, "x", { quantity: "Only 5 on hand: count the stock instead", note: "Too long" }))).toEqual({
      quantity: "Only 5 on hand: count the stock instead",
      note: "Too long",
    });
    expect(await refused(refusal(422, "x", { idempotencyKey: "must not be null" }))).toEqual({ form: "must not be null" });
    expect(await refused(refusal(404))).toEqual({ form: "This product or variant no longer exists." });
    expect(await refused(refusal(403))).toEqual({ form: "Only the owner can do this" });
    expect(await refused(refusal(500))).toEqual({ form: "Could not save, try again" });
    // Already on the way to sign-in.
    expect(await refused(refusal(401))).toEqual({});
  });

  it("of a count to start with is shown under the variant it names", async () => {
    const start = async (errors: Record<string, string>) => startTracking(fakeApi([refusal(422, "x", errors)]).api, stock({ tracked: false }), { counts: [] });
    expect(await start({ "counts[1].counted": "Use a whole number" })).toEqual({ kind: "refused", errors: { [countedField({ id: 12 })]: "Use a whole number" } });
    expect(await start({ "counts[9].counted": "Use a whole number" })).toEqual({ kind: "refused", errors: { form: "Use a whole number" } });
    expect(await start({ counts: "Count every variant of this product" })).toEqual({
      kind: "refused",
      errors: { form: "Count every variant of this product. Its variants changed: close this and start again." },
    });
  });
});

describe("a save that is answered", () => {
  it("resolves with what the API says now", async () => {
    const { api, sent } = fakeApi([row(11, "250 g", { reorderPoint: 12 }), stock({ tracked: false })]);
    expect(await saveReorderPoint(api, stock(), row11, { reorderPoint: 12 })).toEqual({ kind: "saved", result: row(11, "250 g", { reorderPoint: 12 }) });
    expect(await stopTracking(api, stock())).toEqual({ kind: "saved", result: stock({ tracked: false }) });
    expect(sent).toEqual([
      { path: "/stock/11/reorder-point", body: { reorderPoint: 12 } },
      { path: "/products/7/stock-tracking/stop", body: undefined },
    ]);
  });
});

// Plan PI15, A-W1: a level is a variant at a branch. An API release before branches names none, and is sent none.
describe("the branch of a row", () => {
  const change = { level: row(11, "250 g"), movement: {} };
  const at = (branchId?: number) => stock({ variants: [row(12, "500 g", { branchId: 8 }), row(11, "250 g", { branchId })] });
  type Save = (api: ReturnType<typeof fakeApi>["api"], shown: ProductStockView) => Promise<unknown>;

  it.each<[string, object, Save]>([
    ["an adjustment", { ...received, idempotencyKey: "k1" }, (api, shown) => saveAdjustment(api, keys(), shown, row11, received)],
    ["a count", { ...counted, idempotencyKey: "k1" }, (api, shown) => saveCount(api, keys(), shown, row11, counted)],
    ["a reorder point", { reorderPoint: 5 }, (api, shown) => saveReorderPoint(api, shown, row11, { reorderPoint: 5 })],
  ])("goes with %s of it", async (_name, body, save) => {
    const { api, sent } = fakeApi([change, change]);
    await save(api, at(3));
    await save(api, at());
    expect(sent.map((each) => JSON.parse(JSON.stringify(each.body)))).toEqual([{ ...body, branchId: 3 }, body]);
  });

  it("goes with each count that starts tracking", async () => {
    const { api, sent } = fakeApi([stock()]);
    const shown = at(3);
    const [large, small] = shown.variants;
    const read = readOpeningForm(form({ [countedField(small)]: "40", [countedField(large)]: "0" }), shown);
    if (!read.ok) throw new Error("not read");
    await startTracking(api, shown, read.input);
    expect(sent[0].body).toEqual({
      counts: [
        { variantId: 12, branchId: 8, counted: 0, expectedCommitted: 5 },
        { variantId: 11, branchId: 3, counted: 40, expectedCommitted: 5 },
      ],
    });
  });
});

// Plan PI15, A-W1. This dashboard may still run once a variant has a row at each of two branches: in a tab opened before
// that release, or after a rollback from it.
describe("a form opened on one of two rows of a variant", () => {
  const main = row(11, "250 g", { branchId: 3, onHand: 14 });
  const cebu = row(11, "250 g", { branchId: 4, onHand: 7 });
  const both = stock({ variants: [main, cebu] });
  const change = { level: cebu, movement: {} };
  type Save = (api: ReturnType<typeof fakeApi>["api"], opened: StockRowView) => Promise<unknown>;

  it.each<[string, object, Save]>([
    ["an adjustment", { ...received, idempotencyKey: "k1" }, (api, opened) => saveAdjustment(api, keys(), both, opened, received)],
    ["a count", { ...counted, idempotencyKey: "k1" }, (api, opened) => saveCount(api, keys(), both, opened, counted)],
    ["a reorder point", { reorderPoint: 5 }, (api, opened) => saveReorderPoint(api, both, opened, { reorderPoint: 5 })],
  ])("sends %s to the branch of that row", async (_name, body, save) => {
    const { api, sent } = fakeApi([change, change]);
    await save(api, cebu);
    await save(api, main);
    expect(sent.map((each) => each.body)).toEqual([{ ...body, branchId: 4 }, { ...body, branchId: 3 }]);
  });

  it("goes by what is on hand in that row", async () => {
    expect(readCountForm(form({ counted: "9" }), both, cebu)).toEqual({ ok: true, input: { counted: 9, expectedOnHand: 7, note: undefined } });
    const now = stock({ variants: [main, { ...cebu, onHand: 2 }] });
    const answer = await saveAdjustment(fakeApi([refusal(409, "A rule")], now).api, keys(), both, cebu, received);
    expect(answer).toMatchObject({ kind: "changed", message: expect.stringContaining("On hand is now 2.") });
    const elsewhere = stock({ variants: [{ ...main, onHand: 2 }, cebu] });
    expect(await saveAdjustment(fakeApi([refusal(409, "A rule")], elsewhere).api, keys(), both, cebu, received)).toMatchObject({ kind: "changed", message: "A rule" });
  });

  it("shows that row as it is now", () => {
    const now = { ...cebu, onHand: 2 };
    expect(rowIn(stock({ variants: [main, now] }), cebu)).toBe(now);
    expect(rowIn(both, main)).toBe(main);
  });

  it("shows it as it was opened when the product has it no more", () => {
    expect(rowIn(stock({ variants: [main] }), cebu)).toBe(cebu);
  });

  // While A rolls out, the list and the dialog may be answered by different releases. The older one has one row of a variant.
  it("finds the one row of a variant when either was read from an API release before branches", () => {
    expect(rowIn(stock(), cebu)).toEqual(row11);
    expect(rowIn(stock({ variants: [row12, main] }), row11)).toBe(main);
  });
});

// Plan PI15, A-W1: this form shows every row of the product, so a variant at two branches has two counts in it.
describe("the form that starts tracking a variant with two rows", () => {
  const main = row(11, "250 g", { branchId: 3 });
  const cebu = row(11, "250 g", { branchId: 4, committed: 2 });
  const both = stock({ tracked: false, variants: [main, cebu] });
  const typed = (atMain: string, atCebu: string) => {
    // As a browser sends inputs of one name: both values, the first of them read.
    const data = new FormData();
    data.append(countedField(main), atMain);
    data.append(countedField(cebu), atCebu);
    return data;
  };

  it("sends each row the count typed for it", () => {
    expect(readOpeningForm(typed("40", "5"), both)).toEqual({
      ok: true,
      input: {
        counts: [
          { variantId: 11, branchId: 3, counted: 40, expectedCommitted: 5 },
          { variantId: 11, branchId: 4, counted: 5, expectedCommitted: 2 },
        ],
      },
    });
  });

  it("asks for the count of the row that has none", () => {
    expect(readOpeningForm(typed("40", ""), both)).toEqual({ ok: false, errors: { [countedField(cebu)]: WHOLE } });
  });

  it("shows a refused count under its row alone", async () => {
    const { api } = fakeApi([refusal(422, "x", { "counts[1].counted": "Use a whole number" })]);
    const save = await startTracking(api, both, { counts: [] });
    if (save.kind !== "refused") throw new Error("not refused");
    expect([main, cebu].map((each) => save.errors[countedField(each)])).toEqual([undefined, "Use a whole number"]);
  });
});

// Plan PI15, B-W3: tracking starts from a count at every open branch.
describe("a start that a change of the branches overtook", () => {
  const main = row(11, "250 g", { branchId: 3 });
  const cebu = row(11, "250 g", { branchId: 4, committed: 0 });
  const counting = stock({ tracked: false, variants: [main] });
  const CHANGED = "Branches changed while you were counting";
  const both = stock({ tracked: false, variants: [main, cebu] });

  it("says so, and asks for the count of the branch that is new", async () => {
    const save = await startTracking(fakeApi([refusal(409, CHANGED)], both).api, counting, { counts: [] }, [MAIN, CEBU]);
    expect(save).toEqual({ kind: "changed", stock: both, message: CHANGED });
  });

  it("says at which branch orders changed", async () => {
    const now = stock({ tracked: false, variants: [main, { ...cebu, committed: 2 }] });
    const save = await startTracking(fakeApi([refusal(409)], now).api, both, { counts: [] }, [MAIN, CEBU]);
    expect(save).toMatchObject({
      kind: "changed",
      message: "Orders changed while you were counting. Promised now: Tocino · 250 g at Main 5, Tocino · 250 g at Cebu 2. Check before saving again.",
    });
  });
});

// Plan PI15, B-W7: a closed branch's row is only in the stock asked for with it.
describe("the stock of a product", () => {
  it("is asked for at a branch, or at every open one", async () => {
    const { api, reads } = fakeApi([], stock());
    await stockOf(api, 7, 4);
    await stockOf(api, 7);
    expect(reads).toEqual(["/products/7/stock?branchId=4", "/products/7/stock"]);
  });
});
