import { describe, expect, it } from "vitest";
import type { PurchaseOrderInput, PurchaseOrderView } from "../api-types";
import { CEBU, MAIN } from "./branches.fixtures";
import { ApiError, type Verbs } from "./api";
import type { PurchaseDraft } from "./purchase-form";
import { cancelPurchase, closePurchase, createPurchase, editPurchase, orderPurchase } from "./purchase-saves";
import { saveKey } from "./stock-forms";

// Plan PI14, W3: what a save does, and what a press whose answer never came may already have done.

const input: PurchaseOrderInput = { supplierId: 3, lines: [{ variantId: 10, unitId: 3, contains: 25, quantity: 10, cost: 1250 }] };
const row = (key: number) => ({ key, goods: null, unitId: "3", contains: "25", quantity: "10", cost: "1250" });
const draft: PurchaseDraft = { supplierId: "3", expectedOn: "", note: "", rows: [row(4), row(9)] };
const stored = (more: Partial<PurchaseOrderView> = {}): PurchaseOrderView => ({
  id: 7,
  number: 12,
  status: "draft",
  revision: 4,
  supplierId: 3,
  supplierName: "Acme",
  expectedOn: null,
  note: "",
  total: 12500,
  createdAt: "2026-11-05T00:00:00Z",
  orderedAt: null,
  closedAt: null,
  lines: [
    { id: 9, variantId: 10, productName: "Flour", variantLabel: "", unitId: 3, unitName: "Sack", fractional: false, contains: 25, baseUnitName: "kg", quantity: 10, cost: 1250, total: 12500, baseQuantity: 250 },
  ],
  ...more,
});
const refusal = (status: number, detail?: string, errors?: Record<string, string>) => new ApiError({ status, detail, errors });

/** An API that answers each call in turn, and what was sent to it. */
function answering(...answers: unknown[]) {
  const calls: [string, string, unknown?][] = [];
  const answer = async (...call: [string, string, unknown?]) => {
    calls.push(call);
    const next = answers.shift();
    if (next instanceof Error) throw next;
    return next;
  };
  const verb = (name: string) => (path: string, body?: unknown) => answer(name, path, ...(body === undefined ? ([] as const) : ([body] as const)));
  const api = { get: verb("GET"), post: verb("POST"), put: verb("PUT") } as unknown as Pick<Verbs, "get" | "post" | "put">;
  return { api, calls };
}
const keys = () => {
  let made = 0;
  return saveKey(() => `key-${(made += 1)}`);
};
const keysSent = (calls: [string, string, unknown?][]) => calls.map(([, , body]) => (body as { idempotencyKey: string }).idempotencyKey);

describe("a new purchase order", () => {
  it("is saved with the form's key", async () => {
    const { api, calls } = answering(stored());
    expect(await createPurchase(api, keys(), draft, input)).toEqual({ kind: "saved", order: stored() });
    expect(calls).toEqual([["POST", "/purchase-orders", { ...input, idempotencyKey: "key-1" }]]);
  });

  it("keeps its key through a refusal, a failed server and an answer that was cut off", async () => {
    const { api, calls } = answering(refusal(422, "Check", { note: "Too long" }), refusal(502), new TypeError("Failed to fetch"), {}, stored());
    const key = keys();
    expect(await createPurchase(api, key, draft, input)).toEqual({ kind: "refused", errors: { note: "Too long" } });
    for (let press = 0; press < 3; press += 1) {
      expect(await createPurchase(api, key, draft, input)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
    }
    expect((await createPurchase(api, key, draft, input)).kind).toBe("saved");
    expect(keysSent(calls)).toEqual(["key-1", "key-1", "key-1", "key-1", "key-1"]);
    expect(key.current()).toBe("key-2");
  });

  it("says that an earlier press was saved when what came back is not what was sent", async () => {
    const { api } = answering(refusal(502), stored());
    const key = keys();
    await createPurchase(api, key, draft, input);
    const later = { ...input, lines: [{ ...input.lines[0], quantity: 11 }] };
    expect(await createPurchase(api, key, draft, later)).toEqual({
      kind: "earlier",
      order: stored(),
      message: "An earlier press was saved as PO 12. Your later changes are not in it: check them and press Save",
    });
  });

  // Plan PI15, B-W8: a save of the stored draft names no branch, so another press of Save cannot put it right.
  it("says at which branch an earlier press was saved, and keeps the form", async () => {
    const { api } = answering(refusal(502), stored({ branchId: 3 }));
    const key = keys();
    await createPurchase(api, key, draft, { ...input, branchId: 3 }, [MAIN, CEBU]);
    expect(await createPurchase(api, key, draft, { ...input, branchId: 4 }, [MAIN, CEBU])).toEqual({
      kind: "earlier",
      order: stored({ branchId: 3 }),
      message: "This purchase order was already saved for Main. Its branch cannot be changed: cancel it and write another.",
    });
  });
});

describe("a draft that is stored", () => {
  it("is saved whole, without a key", async () => {
    const { api, calls } = answering(stored({ revision: 5 }));
    expect(await editPurchase(api, 7, draft, input)).toEqual({ kind: "saved", order: stored({ revision: 5 }) });
    expect(calls).toEqual([["PUT", "/purchase-orders/7", input]]);
  });

  it("is no draft any more after a conflict: it shows what it is now", async () => {
    const { api, calls } = answering(refusal(409, "This purchase order is now ordered"), stored({ status: "ordered" }));
    expect(await editPurchase(api, 7, draft, input)).toEqual({
      kind: "over",
      order: stored({ status: "ordered" }),
      message: "This purchase order is now ordered: your changes were not saved",
    });
    expect(calls[1]).toEqual(["GET", "/purchase-orders/7"]);
  });

  it("asks to try again when what it is now cannot be read", async () => {
    const { api } = answering(refusal(409, "This purchase order is now ordered"), refusal(502));
    expect(await editPurchase(api, 7, draft, input)).toEqual({ kind: "refused", errors: { form: "Could not save, try again" } });
  });
});

describe("what a refused save says", () => {
  const said = async (error: Error) => {
    const { api } = answering(error);
    const outcome = await editPurchase(api, 7, draft, input);
    return outcome.kind === "refused" ? outcome.errors : outcome;
  };

  it("is under the field of the row that was sent", async () => {
    expect(
      await said(
        refusal(422, "Check the submitted fields", {
          supplierId: "This supplier is retired",
          expectedOn: "Check the year",
          lines: "The total is above 9999999999.99",
          "lines[0].variantId": "Flour is no longer available",
          "lines[1].unitId": "This unit is retired",
          "lines[1].contains": "Use 1",
          "lines[1].quantity": "Use a whole number",
          "lines[1].cost": "Use 0 or more",
          "lines[2].cost": "of no row",
        }),
      ),
    ).toEqual({
      supplierId: "This supplier is retired",
      expectedOn: "Check the year",
      lines: "The total is above 9999999999.99",
      rows: {
        4: { goods: "Flour is no longer available" },
        9: { unit: "This unit is retired", contains: "Use 1", quantity: "Use a whole number", cost: "Use 0 or more" },
      },
      form: "of no row",
    });
  });

  // Plan PI15, B-W3
  it("is under the branch when that takes no more", async () => {
    const { api } = answering(refusal(422, "Check", { branchId: "This branch is closed" }));
    expect(await createPurchase(api, keys(), draft, input)).toEqual({ kind: "refused", errors: { branchId: "This branch is closed" } });
  });

  it("is what is gone, or why else; nothing for a sign-in", async () => {
    expect(await said(refusal(404, "Not found"))).toEqual({ form: "The supplier, an item or a unit no longer exists. Reload and try again." });
    expect(await said(refusal(403))).toEqual({ form: "Only the owner can do this" });
    expect(await said(refusal(401))).toEqual({});
  });
});

describe("ordering, closing and cancelling", () => {
  it("orders the revision that was read", async () => {
    const { api, calls } = answering(stored({ status: "ordered" }));
    expect(await orderPurchase(api, stored())).toEqual({ order: stored({ status: "ordered" }), message: "Purchase order 12 ordered", refused: false });
    expect(calls).toEqual([["POST", "/purchase-orders/7/order", { revision: 4 }]]);
  });

  it("closes and cancels by its id", async () => {
    const { api, calls } = answering(stored({ status: "closed" }), stored({ status: "cancelled" }));
    expect(await closePurchase(api, stored({ status: "ordered" }))).toEqual({ order: stored({ status: "closed" }), message: "Purchase order 12 closed", refused: false });
    expect(await cancelPurchase(api, stored())).toEqual({ order: stored({ status: "cancelled" }), message: "Purchase order 12 cancelled", refused: false });
    expect(calls).toEqual([
      ["POST", "/purchase-orders/7/close"],
      ["POST", "/purchase-orders/7/cancel"],
    ]);
  });

  it("shows the draft as it is now when another window changed it", async () => {
    const { api, calls } = answering(refusal(409, "This draft was changed: check it before ordering"), stored({ revision: 5 }));
    expect(await orderPurchase(api, stored())).toEqual({
      order: stored({ revision: 5 }),
      message: "This draft was changed in another window: check it before ordering",
      refused: true,
    });
    expect(calls[1]).toEqual(["GET", "/purchase-orders/7"]);
  });

  it("says what it is now when it moved on", async () => {
    const { api } = answering(refusal(409, "This purchase order is now ordered"), stored({ status: "ordered" }));
    expect(await orderPurchase(api, stored())).toEqual({ order: stored({ status: "ordered" }), message: "This purchase order is now ordered", refused: true });
  });

  it("gives the API's own reason when nothing moved", async () => {
    const { api } = answering(refusal(409, "This supplier is retired"), stored());
    expect(await orderPurchase(api, stored())).toEqual({ order: stored(), message: "This supplier is retired", refused: true });
  });

  it("keeps what is shown when it is not known what became of it", async () => {
    const again = { order: null, message: "Could not save, try again", refused: true };
    const { api } = answering(refusal(502), refusal(409, "Moved"), new TypeError("Failed to fetch"), {}, refusal(401));
    expect(await closePurchase(api, stored())).toEqual(again);
    expect(await closePurchase(api, stored())).toEqual(again);
    expect(await closePurchase(api, stored())).toEqual(again);
    expect(await closePurchase(api, stored())).toEqual({ order: null, message: null, refused: true });
  });
});
