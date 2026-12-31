import { describe, expect, it } from "vitest";
import type { LotView, TransferView } from "../api-types";
import { ApiError, type Verbs } from "./api";
import { CEBU, CLOSED, MAIN } from "./branches.fixtures";
import type { Get } from "./paging";
import { saveKey } from "./stock-forms";
import { canMove, lotChoices, MAX_LINES, movableAt, newTransfer, readTransfer, saveTransfer, withFrom, withGoods, withLine, withoutLine, withTyped, WITHOUT_LOT, type Movable, type TransferDraft, type TransferRow } from "./transfer-form";

// Plan PI15, C-W1: the form that moves stock from one branch to another.

const DAVAO = { ...CLOSED, active: true };
const BOTH = [MAIN, CEBU];
const packs = (more: Partial<Movable> = {}): Movable => ({ variantId: 12, name: "Tocino · 250 g", unitName: "Pack", fractional: false, onHand: 12, lotsTracked: false, withoutLot: 12, ...more });
const pork = packs({ variantId: 31, name: "Pork", unitName: "kg", fractional: true });
const inLots = packs({ variantId: 14, name: "Puto", lotsTracked: true, withoutLot: 2 });
const row = (key: number, goods: Movable | null, quantity: string, lot = ""): TransferRow => ({ key, goods, lot, quantity });
const draft = (more: Partial<TransferDraft> = {}): TransferDraft => ({ from: "3", to: "4", note: "", rows: [row(0, packs(), "5")], ...more });
const errorsOf = (more: Partial<TransferDraft>) => {
  const read = readTransfer(draft(more), BOTH);
  return read.ok ? null : read.errors;
};

describe("moving stock", () => {
  it("needs two open branches", () => {
    expect(canMove(BOTH)).toBe(true);
    expect(canMove([MAIN, CLOSED])).toBe(false);
    expect(canMove([MAIN])).toBe(false);
    expect(canMove([])).toBe(false);
  });
});

describe("the form", () => {
  it("starts with one line and no branch", () => {
    expect(newTransfer()).toEqual({ from: "", to: "", note: "", rows: [row(0, null, "")] });
  });

  it("starts its lines again for another branch, whose stock is not the same", () => {
    const typed = draft({ note: "By van" });
    expect(withFrom(typed, "5", [MAIN, CEBU, DAVAO])).toEqual({ from: "5", to: "4", note: "By van", rows: [row(0, null, "")] });
    expect(withFrom(typed, "4", [MAIN, CEBU, DAVAO])).toMatchObject({ from: "4", to: "" });
  });

  it("goes to the other branch when there is only one", () => {
    expect(withFrom(newTransfer(), "3", BOTH).to).toBe("4");
    expect(withFrom(draft(), "4", [...BOTH, CLOSED]).to).toBe("3");
    expect(withFrom(draft(), "", BOTH).to).toBe("");
    expect(withFrom(newTransfer(), "3", [MAIN, CEBU, DAVAO]).to).toBe("");
  });

  it("has a line more or less, up to the most one may have", () => {
    const two = withLine(draft());
    expect(two.rows.map(({ key }) => key)).toEqual([0, 1]);
    const last = withoutLine(two, 0);
    expect(last.rows.map(({ key }) => key)).toEqual([1]);
    // A line's key is its own: a new one never takes that of a line that is there.
    expect(withLine(last).rows.map(({ key }) => key)).toEqual([1, 2]);
    const full = draft({ rows: Array.from({ length: MAX_LINES }, (_, key) => row(key, null, "")) });
    expect(MAX_LINES).toBe(50);
    expect(withLine(full)).toBe(full);
  });

  it("keeps a quantity but no lot when a line is of something else", () => {
    const typed = draft({ rows: [row(0, inLots, "5", "21"), row(1, null, "")] });
    expect(withGoods(typed, 0, packs()).rows).toEqual([row(0, packs(), "5"), row(1, null, "")]);
    expect(withTyped(typed, 1, { quantity: "7" }).rows[1]).toEqual(row(1, null, "7"));
    expect(withTyped(typed, 0, { lot: WITHOUT_LOT }).rows[0]).toEqual(row(0, inLots, "5", WITHOUT_LOT));
  });
});

describe("what can go from a branch", () => {
  const stock = (id: number, productId: number, onHand: number, more: object = {}) => ({ id, branchId: 4, productId, productName: productId === 7 ? "Tocino" : "Pork", variantLabel: id === 12 ? "250 g" : "", unitName: productId === 7 ? "Pack" : "kg", onHand, committed: 0, available: onHand, lotsTracked: false, withoutLot: onHand, ...more });

  it("is what it has on hand, with whether it may be cut in decimals", async () => {
    const asked: string[] = [];
    const get = (async (path: string) => {
      asked.push(path);
      if (path.startsWith("/stock?")) return { items: [stock(12, 7, 12), stock(13, 7, 0), stock(31, 8, 2.5), stock(14, 7, -1, { lotsTracked: true, withoutLot: -3 })], nextCursor: null };
      return { items: [{ id: 7, name: "Tocino", fractional: false }, { id: 8, name: "Pork", fractional: true }], nextCursor: null };
    }) as Get;
    expect(await movableAt(get, 4)).toEqual([
      packs(),
      packs({ variantId: 31, name: "Pork", unitName: "kg", fractional: true, onHand: 2.5, withoutLot: 2.5 }),
      // More went out of no lot than there was, and its lots still hold some.
      packs({ variantId: 14, name: "Tocino", onHand: -1, lotsTracked: true, withoutLot: -3 }),
    ]);
    expect(asked).toEqual(["/stock?branchId=4&limit=200", "/products?limit=200"]);
  });

  it("is nothing of goods with lots of which there are none", async () => {
    const get = (async (path: string) => ({
      items: path.startsWith("/stock?") ? [stock(14, 7, 0, { lotsTracked: true }), stock(12, 7, -2, { lotsTracked: true }), stock(13, 7, 0, { lotsTracked: true, withoutLot: -4 })] : [],
      nextCursor: null,
    })) as Get;
    // The last has 4 in its lots, and 4 more went out of no lot than there were.
    expect((await movableAt(get, 4)).map(({ variantId }) => variantId)).toEqual([13]);
  });

  it("is of a lot, or of what is in none when there is any", () => {
    const lot = (id: number, more: Partial<LotView>): LotView => ({ id, variantId: 14, code: "", expiresOn: null, onHand: 4, expired: false, daysLeft: null, ...more });
    const lots = [lot(21, { code: "A1", expiresOn: "2027-02-20" }), lot(22, { code: "OLD", expired: true, onHand: 1 })];
    expect(lotChoices(inLots, lots)).toEqual([
      { value: "21", label: "A1, expires 20 Feb 2027 (4 Pack)" },
      { value: "22", label: "OLD, no expiry date (1 Pack, expired)" },
      { value: WITHOUT_LOT, label: "Without a lot (2 Pack)" },
    ]);
    expect(lotChoices(packs({ withoutLot: 0 }), lots).map(({ value }) => value)).toEqual(["21", "22"]);
    expect(lotChoices(packs({ withoutLot: -3 }), [])).toEqual([]);
  });
});

describe("the request", () => {
  it("has the branches and each line, those of a lot apart", () => {
    const rows = [row(4, packs(), "5"), row(7, inLots, "3", "21"), row(8, pork, "0.125"), row(9, inLots, " 2 ", WITHOUT_LOT)];
    expect(readTransfer(draft({ rows, note: "  By van " }), BOTH)).toEqual({
      ok: true,
      input: {
        fromBranchId: 3,
        toBranchId: 4,
        note: "By van",
        lines: [{ variantId: 12, quantity: 5 }, { variantId: 31, quantity: 0.125 }, { variantId: 14, quantity: 2 }],
        lotLines: [{ lotId: 21, quantity: 3 }],
      },
    });
    expect(readTransfer(draft(), BOTH)).toEqual({ ok: true, input: { fromBranchId: 3, toBranchId: 4, lines: [{ variantId: 12, quantity: 5 }] } });
  });

  it("asks for two branches, open and not the same", () => {
    expect(errorsOf({ from: "", to: "" })).toEqual({ from: "Choose a branch.", to: "Choose a branch." });
    expect(errorsOf({ to: "3" })).toEqual({ to: "Choose another branch." });
    const read = readTransfer(draft({ to: String(CLOSED.id) }), [...BOTH, CLOSED]);
    expect(read).toEqual({ ok: false, errors: { to: "Choose a branch." } });
  });

  it("asks for a line, for what it is of and for its lot", () => {
    expect(errorsOf({ rows: [] })).toEqual({ lines: "Add at least one item." });
    expect(errorsOf({ rows: [row(3, null, "5")] })).toEqual({ rows: { 3: { goods: "Choose an item." } } });
    expect(errorsOf({ rows: [row(3, inLots, "5")] })).toEqual({ rows: { 3: { lot: "Choose a lot." } } });
    // What a quantity is of says what it may be: a line of nothing is asked for that alone.
    expect(errorsOf({ rows: [row(3, null, "")] })).toEqual({ rows: { 3: { goods: "Choose an item." } } });
  });

  it("asks for a quantity within the bounds of its unit", () => {
    for (const quantity of ["", "0", "-1", "1.5", "10000000", "1e3", "five"]) {
      expect(errorsOf({ rows: [row(3, packs(), quantity)] }), quantity).toEqual({ rows: { 3: { quantity: "Enter a whole number from 1 to 9999999." } } });
    }
    for (const quantity of ["", "0", "0.000", "0.0001", "-1", "10000000"]) {
      expect(errorsOf({ rows: [row(3, pork, quantity)] }), quantity).toEqual({ rows: { 3: { quantity: "Enter a number from 0.001 to 9999999.999, with up to 3 decimals." } } });
    }
    for (const [goods, quantity] of [[packs(), "1"], [packs(), "9999999"], [pork, "0.001"], [pork, "9999999.999"]] as const) {
      expect(errorsOf({ rows: [row(3, goods, quantity)] }), quantity).toBeNull();
    }
  });

  it("takes goods once, and each lot of them once", () => {
    expect(errorsOf({ rows: [row(3, packs(), "5"), row(4, packs(), "2")] })).toEqual({ rows: { 4: { goods: "This item is already on another line." } } });
    expect(errorsOf({ rows: [row(3, inLots, "5", "21"), row(4, inLots, "2", "21")] })).toEqual({ rows: { 4: { lot: "This lot is already on another line." } } });
    expect(errorsOf({ rows: [row(3, inLots, "1", WITHOUT_LOT), row(4, inLots, "2", WITHOUT_LOT)] })).toEqual({ rows: { 4: { lot: "This lot is already on another line." } } });
    expect(errorsOf({ rows: [row(3, inLots, "5", "21"), row(4, inLots, "2", "22"), row(5, inLots, "2", WITHOUT_LOT)] })).toBeNull();
  });

  it("asks for a short note", () => {
    expect(errorsOf({ note: "n".repeat(201) })).toEqual({ note: "Use 200 characters or fewer." });
    expect(errorsOf({ note: "n".repeat(200) })).toBeNull();
  });
});

const moved: TransferView = { id: 7, fromBranchId: 3, toBranchId: 4, at: "2027-02-14T02:00:00Z", note: "", actorName: null, actorRole: "owner", lines: [] };
const refusal = (status: number, detail?: string, errors?: Record<string, string>) => new ApiError({ status, detail, errors });

/** An API that answers each press in turn, and the bodies it was sent. */
function answering(...answers: unknown[]) {
  const sent: { path: string; body: { idempotencyKey: string } }[] = [];
  const post = async (path: string, body: { idempotencyKey: string }) => {
    sent.push({ path, body });
    const next = answers.shift();
    if (next instanceof Error) throw next;
    return next;
  };
  return { api: { post } as unknown as Pick<Verbs, "post">, sent };
}
const keys = () => {
  let made = 0;
  return saveKey(() => `key-${(made += 1)}`);
};
const input = { fromBranchId: 3, toBranchId: 4, lines: [{ variantId: 12, quantity: 5 }] };

describe("a save", () => {
  it("sends the form's key, and has a new one once it is saved", async () => {
    const { api, sent } = answering(moved);
    const key = keys();
    expect(await saveTransfer(api, key, draft(), input)).toEqual({ kind: "saved", transfer: moved });
    expect(sent).toEqual([{ path: "/stock/transfers", body: { ...input, idempotencyKey: "key-1" } }]);
    expect(key.current()).toBe("key-2");
  });

  it("keeps its key through a refusal, a failed server, too many requests and an answer that was cut off", async () => {
    const { api, sent } = answering(refusal(422, "Check", { note: "Too long" }), refusal(502), refusal(429), new TypeError("Failed to fetch"), {}, moved);
    const key = keys();
    expect(await saveTransfer(api, key, draft(), input)).toEqual({ kind: "refused", errors: { note: "Too long" } });
    for (let press = 0; press < 4; press += 1) expect(await saveTransfer(api, key, draft(), input)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    expect((await saveTransfer(api, key, draft(), input)).kind).toBe("saved");
    expect(sent.map(({ body }) => body.idempotencyKey)).toEqual(Array(6).fill("key-1"));
  });

  it("says each refusal under the line it is of", async () => {
    const rows = [row(4, packs(), "5"), row(7, inLots, "3", "21"), row(8, pork, "50"), row(9, inLots, "9", "22")];
    const { api } = answering(
      refusal(422, "Check", {
        "lines[1].quantity": "Only 12 on hand: count the stock instead",
        "lotLines[1].quantity": "Only 3 in this lot: count it instead",
        "lotLines[0].lotId": "This lot is at another branch",
        "lines[0].variantId": "This item is already on another line",
        fromBranchId: "Choose a branch",
        toBranchId: "Choose another branch",
        lines: "Use at most 50 lines",
        idempotencyKey: "must not be null",
      }),
    );
    expect(await saveTransfer(api, keys(), draft({ rows }), input)).toEqual({
      kind: "refused",
      errors: {
        from: "Choose a branch",
        to: "Choose another branch",
        lines: "Use at most 50 lines",
        form: "must not be null",
        rows: { 4: { goods: "This item is already on another line" }, 7: { lot: "This lot is at another branch" }, 8: { quantity: "Only 12 on hand: count the stock instead" }, 9: { quantity: "Only 3 in this lot: count it instead" } },
      },
    });
  });

  it("says why there is a conflict, and that an earlier press may have been saved when its answer was lost", async () => {
    const { api, sent } = answering(refusal(409, "This branch is closed"), refusal(503), refusal(409, "Idempotency key already used"));
    const key = keys();
    expect(await saveTransfer(api, key, draft(), input)).toEqual({ kind: "refused", errors: { form: "This branch is closed" } });
    await saveTransfer(api, key, draft(), input);
    expect(await saveTransfer(api, key, draft(), input)).toEqual({
      kind: "refused",
      errors: { form: "Idempotency key already used. An earlier save may have gone through: close this and check the transfers before saving again." },
    });
    // It is the same form still, so no press of it moves the goods twice.
    expect(sent.map(({ body }) => body.idempotencyKey)).toEqual(["key-1", "key-1", "key-1"]);
  });

  it("says what is gone, who may not, and nothing on the way to sign-in", async () => {
    const { api } = answering(refusal(404), refusal(403), refusal(401));
    const errors = async () => {
      const save = await saveTransfer(api, keys(), draft(), input);
      return save.kind === "refused" ? save.errors : null;
    };
    expect(await errors()).toEqual({ form: "A branch, an item or a lot no longer exists. Close this and start again." });
    expect(await errors()).toEqual({ form: "Only the owner can do this" });
    expect(await errors()).toEqual({});
  });
});
