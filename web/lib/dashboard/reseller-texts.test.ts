import { describe, expect, it, vi } from "vitest";
import type { ResellerView } from "../api-types";
import { ApiError } from "./api";
import { setTexts, textsAction, textsLine } from "./reseller-texts";

// Texts to one reseller (plan PI19, E-W2): who sees what, and what a press of "Turn on" or "Stop texts" came to.

const MARKUP = "<img src=x onerror=alert(1)>";

const ROSA: ResellerView = {
  id: 4,
  name: "Aling Rosa",
  mobile: "+639171234567",
  status: "active",
  token: "t",
  orderLink: "https://county.example/order/t",
  linkExpiresAt: "2027-02-14T00:00:00Z",
  lastOrderAt: "2026-11-15T02:00:00Z",
  priceTierId: null,
  deliveryDays: [1],
  branchId: 1,
  owed: 1200,
  credit: 50,
  sms: false,
};

describe("textsLine", () => {
  it("says that texts are on, and nothing when they are off or the API has none", () => {
    expect([textsLine({ sms: true }), textsLine({ sms: false }), textsLine({})]).toEqual(["Texts on", null, null]);
  });
});

describe("textsAction", () => {
  it("lets the owner turn them on and stop them", () => {
    expect([textsAction({ sms: false }, true), textsAction({ sms: true }, true)]).toEqual(["start", "stop"]);
  });

  it("lets staff stop them, and not turn them on", () => {
    expect([textsAction({ sms: false }, false), textsAction({ sms: true }, false)]).toEqual([null, "stop"]);
  });

  it("offers nothing where the API has no texts", () => {
    expect([textsAction({}, true), textsAction({}, false)]).toEqual([null, null]);
  });
});

describe("setTexts", () => {
  /** What the API answers: it says neither when they last ordered nor what they owe. */
  const answer = (sms: boolean): ResellerView => ({ ...ROSA, sms, lastOrderAt: null, owed: null, credit: null });
  const answering = (sms: boolean) => ({ post: vi.fn().mockResolvedValue(answer(sms)) });
  const refusing = (error: unknown) => ({ post: vi.fn().mockRejectedValue(error) });

  it("turns them on with nothing but the address, and keeps what only the list knows", async () => {
    const api = answering(true);
    expect(await setTexts(api, ROSA, "start")).toEqual({ kind: "saved", reseller: { ...ROSA, sms: true }, message: "Texts turned on for Aling Rosa" });
    expect(api.post.mock.calls).toEqual([["/resellers/4/sms/start"]]);
  });

  it("stops them the same way", async () => {
    const api = answering(false);
    expect(await setTexts(api, { ...ROSA, sms: true }, "stop")).toEqual({ kind: "saved", reseller: ROSA, message: "Texts stopped for Aling Rosa" });
    expect(api.post.mock.calls).toEqual([["/resellers/4/sms/stop"]]);
  });

  it("says a name as it is, markup too", async () => {
    const named = { ...ROSA, name: MARKUP };
    const [on, off] = [await setTexts(answering(true), named, "start"), await setTexts(answering(false), named, "stop")];
    expect([on.message, off.message]).toEqual([`Texts turned on for ${MARKUP}`, `Texts stopped for ${MARKUP}`]);
  });

  it("says that only the owner may for a 403, and nothing for a 401", async () => {
    expect(await setTexts(refusing(new ApiError({ status: 403 })), ROSA, "start")).toEqual({ kind: "refused", message: "Only the owner can do this" });
    expect(await setTexts(refusing(new ApiError({ status: 401 })), ROSA, "start")).toEqual({ kind: "refused", message: null });
  });

  it("says to try again for anything else, and never the number", async () => {
    for (const error of [new ApiError({ status: 404 }), new ApiError({ status: 500, detail: ROSA.mobile }), new TypeError("Failed to fetch")]) {
      expect(await setTexts(refusing(error), ROSA, "stop")).toEqual({ kind: "refused", message: "Could not save, try again" });
    }
  });
});
