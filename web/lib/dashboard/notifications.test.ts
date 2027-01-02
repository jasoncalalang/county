import { describe, expect, it, vi } from "vitest";
import type { NotificationView } from "../api-types";
import { ApiError } from "./api";
import { listFailure, notificationLine, readUnread } from "./notifications";

const answering = (body: unknown) => vi.fn().mockResolvedValue(body);
const refusing = (error: unknown) => vi.fn().mockRejectedValue(error);

describe("readUnread", () => {
  it("is the API's number", async () => {
    const get = answering({ unread: 4 });
    expect(await readUnread(get)).toBe(4);
    expect(get).toHaveBeenCalledWith("/notifications/count");
    expect(await readUnread(answering({ unread: 0 }))).toBe(0);
  });

  it("is null for an API of before notifications, and for a body that was cut off", async () => {
    expect(await readUnread(refusing(new ApiError({ status: 404 })))).toBeNull();
    expect(await readUnread(answering({}))).toBeNull();
    expect(await readUnread(answering({ unread: "4" }))).toBeNull();
  });

  it("throws any other failure, so that the link keeps the number it had", async () => {
    await expect(readUnread(refusing(new ApiError({ status: 500 })))).rejects.toBeInstanceOf(ApiError);
    await expect(readUnread(refusing(new TypeError("network")))).rejects.toThrow("network");
  });
});

const ORDER = { orderId: 41, orderNumber: 12 };
const QUOTE = { quoteId: 7, quoteNumber: 3 };
/** One notification of Aling Rosa, of the newest kind there is no word for unless it is given one. */
const told = (more: Record<string, unknown>): NotificationView =>
  ({ id: 1, at: "2027-01-02T01:12:00Z", orderId: null, orderNumber: null, quoteId: null, quoteNumber: null, resellerId: 5, resellerName: "Aling Rosa", branchId: 1, unread: true, ...more }) as NotificationView;

describe("notificationLine", () => {
  const order = { text: "order #12", href: "/orders/41" };
  it.each([
    ["order_placed", ORDER, { before: "Aling Rosa placed ", link: order, after: "" }],
    ["order_cancelled", ORDER, { before: "Aling Rosa cancelled ", link: order, after: "" }],
    ["quote_accepted", { ...ORDER, ...QUOTE }, { before: "Aling Rosa accepted quote #Q3, now ", link: order, after: "" }],
    ["quote_declined", QUOTE, { before: "Aling Rosa declined ", link: { text: "quote #Q3", href: "/quotes/7" }, after: "" }],
    ["discrepancy_reported", ORDER, { before: "Aling Rosa reported a problem with the delivery of ", link: order, after: "" }],
    ["paid_online", ORDER, { before: "An online payment came in for ", link: order, after: " of Aling Rosa" }],
  ])("says of %s what happened, and links what it is about", (kind, about, line) => {
    expect(notificationLine(told({ kind, ...about }))).toEqual(line);
  });

  it("gives a name of markup back as it is", () => {
    const resellerName = "<img src=x onerror=alert(1)>";
    expect(notificationLine(told({ kind: "order_placed", ...ORDER, resellerName })).before).toBe(`${resellerName} placed `);
    expect(notificationLine(told({ kind: "paid_online", ...ORDER, resellerName })).after).toBe(` of ${resellerName}`);
  });

  it.each(["lot_expired", "toString", "constructor"])("says of a newer API's kind (%s) that something happened, and links what it names", (kind) => {
    expect(notificationLine(told({ kind, ...ORDER }))).toEqual({ before: "Something new happened on ", link: order, after: "" });
    expect(notificationLine(told({ kind, ...QUOTE }))).toEqual({ before: "Something new happened on ", link: { text: "quote #Q3", href: "/quotes/7" }, after: "" });
    expect(notificationLine(told({ kind }))).toEqual({ before: "Something new happened. Reload to see it.", link: null, after: "" });
  });

  it.each([0, -1, 1.5, Number.NaN, "41", "../settings", "//example.com", undefined, null])("links nothing for the id %s, and still says what happened", (id) => {
    expect(notificationLine(told({ kind: "order_placed", ...ORDER, orderId: id }))).toEqual({ before: "Aling Rosa placed order #12", link: null, after: "" });
    expect(notificationLine(told({ kind: "quote_declined", ...QUOTE, quoteId: id }))).toEqual({ before: "Aling Rosa declined quote #Q3", link: null, after: "" });
    expect(notificationLine(told({ kind: "paid_online", ...ORDER, orderId: id }))).toEqual({ before: "An online payment came in for order #12", link: null, after: " of Aling Rosa" });
  });
});

describe("listFailure", () => {
  it("says for an API of before notifications that there are none yet", () => {
    expect(listFailure(new ApiError({ status: 404 }))).toBe("Notifications are not available yet. Reload and try again.");
  });

  it("says of any other failure to try again", () => {
    for (const error of [new ApiError({ status: 500 }), new ApiError({ status: 403 }), new TypeError("network")]) {
      expect(listFailure(error)).toBe("Could not load notifications, try again");
    }
  });

  it("says nothing of a 401, which is on its way to sign-in", () => {
    expect(listFailure(new ApiError({ status: 401 }))).toBeNull();
  });
});
