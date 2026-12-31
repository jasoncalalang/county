import { describe, expect, test } from "vitest";
import type { OrderCountsView, OrderEventView, OrderSummaryView } from "../api-types";
import { branchLabel, calendarOf } from "./branches";
import { CEBU, CLOSED, MAIN } from "./branches.fixtures";
import {
  confirmedFooter,
  defaultDeliveryDate,
  emptyDateNote,
  itemsSummary,
  orderChips,
  orderHistory,
  ordersPath,
  ordersQuery,
  previewQuery,
  runRowKey,
  stepDeliveryDay,
  summarize,
} from "./orders";
import { listPath } from "./paging";

const counts = (
  placed: [number, number],
  confirmed: [number, number],
  delivered: [number, number] = [0, 0],
  cancelled: [number, number] = [0, 0],
  earliestOpenDeliveryDate: string | null = null,
): OrderCountsView => ({
  placed: { count: placed[0], total: placed[1] },
  confirmed: { count: confirmed[0], total: confirmed[1] },
  delivered: { count: delivered[0], total: delivered[1] },
  cancelled: { count: cancelled[0], total: cancelled[1] },
  earliestOpenDeliveryDate,
});

describe("orders list", () => {
  test("the chips carry each status's count and All is their sum", () => {
    expect(orderChips(counts([1, 2200], [2, 3080], [3, 900], [4, 500]))).toEqual([
      { filter: "all", count: 10 },
      { filter: "placed", count: 1 },
      { filter: "confirmed", count: 2 },
      { filter: "delivered", count: 3 },
      { filter: "cancelled", count: 4 },
    ]);
  });

  test("without counts the chips show no numbers, never zeros", () => {
    expect(orderChips(null).map((c) => c.count)).toEqual([null, null, null, null, null]);
    expect(orderChips(null).map((c) => c.filter)).toEqual(["all", "placed", "confirmed", "delivered", "cancelled"]);
  });

  test("summary totals everything but cancelled and counts what needs confirmation", () => {
    expect(summarize(counts([1, 2200], [2, 3080], [0, 0], [1, 500]))).toEqual({
      main: "4 orders · ₱5,280.00",
      warning: "1 needs confirmation",
    });
  });

  test("summary reads one order in the singular and has no warning when nothing is placed", () => {
    expect(summarize(counts([0, 0], [1, 920]))).toEqual({ main: "1 order · ₱920.00", warning: null });
  });

  test("summary is null without counts", () => {
    expect(summarize(null)).toBeNull();
  });

  test("the Production run footer counts the confirmed orders and what they come to", () => {
    expect(confirmedFooter(counts([5, 100], [2, 3080]))).toBe("2 confirmed orders · ₱3,080.00");
    expect(confirmedFooter(counts([0, 0], [1, 920]))).toBe("1 confirmed order · ₱920.00");
  });

  test("the Production run footer is null without counts", () => {
    expect(confirmedFooter(null)).toBeNull();
  });

  test("date arrows step over days the business does not deliver", () => {
    const monWedFri = [1, 3, 5];
    expect(stepDeliveryDay("2026-11-27", monWedFri, 1)).toBe("2026-11-30"); // Fri to Mon
    expect(stepDeliveryDay("2026-11-30", monWedFri, -1)).toBe("2026-11-27"); // Mon to Fri
  });

  // Plan PI15, B-W6
  test("the arrows reach every day that some branch delivers", () => {
    const { deliveryDays } = calendarOf([MAIN, CEBU], null, { cutoff: "16:00:00", deliveryDays: MAIN.deliveryDays });
    expect(stepDeliveryDay("2026-11-27", deliveryDays, 1)).toBe("2026-11-28"); // Fri to Sat
    expect(stepDeliveryDay("2026-11-27", MAIN.deliveryDays, 1)).toBe("2026-11-30");
  });

  test("an empty date says until when orders for it are placed, and no time where branches differ", () => {
    expect(emptyDateNote("16:00:00")).toBe("Orders placed before 4:00 PM today will show here.");
    expect(emptyDateNote(null)).toBe("Orders placed today will show here.");
  });

  test("the preview is asked of a branch", () => {
    expect(previewQuery("10:00:00", [6, 7], 4)).toBe("cutoff=10%3A00&deliveryDays=6&deliveryDays=7&branchId=4");
  });

  test("opens on the earliest open delivery date, else the next delivery day", () => {
    expect(defaultDeliveryDate("2026-11-27", [1, 2, 3, 4, 5, 6], "2026-12-01")).toBe("2026-11-27");
    expect(defaultDeliveryDate(null, [1, 2, 3, 4, 5, 6], "2026-12-01")).toBe("2026-12-01");
    // Without the API's answer: Saturday 28 Nov 2026 in Manila, Monday to Saturday: Monday.
    expect(defaultDeliveryDate(null, [1, 2, 3, 4, 5, 6], undefined, new Date("2026-11-28T02:00:00Z"))).toBe("2026-11-30");
  });

  test("items read as one line of quantity, unit and product", () => {
    expect(
      itemsSummary([
        { productName: "Hamonado", unit: "pack", quantity: 10 },
        { productName: "Tocino", unit: "kg", quantity: 5 },
      ]),
    ).toBe("10 pack Hamonado, 5 kg Tocino");
  });

  // Plan PI10, W8.
  test("an item of a labelled variant reads its label", () => {
    expect(
      itemsSummary([
        { productName: "Longganisa", variantLabel: "500 g", unit: "pack", quantity: 10 },
        { productName: "Tocino", variantLabel: "", unit: "kg", quantity: 5 },
      ]),
    ).toBe("10 pack Longganisa · 500 g, 5 kg Tocino");
  });

  test("the preview query repeats deliveryDays and trims seconds from the cut-off", () => {
    expect(previewQuery("16:00:00", [1, 4])).toBe("cutoff=16%3A00&deliveryDays=1&deliveryDays=4");
  });
});

// Plan PI15, C-W1
describe("the orders of a branch", () => {
  test("are asked for by their day, their status and the branch that is chosen", () => {
    expect(listPath("/orders", ordersQuery("2026-11-06", CEBU, "placed"))).toBe("/orders?date=2026-11-06&status=placed&branchId=4");
    expect(listPath("/orders", ordersQuery("2026-11-06", CEBU, "all"))).toBe("/orders?date=2026-11-06&branchId=4");
    // The counts are of the same orders, whatever their status.
    expect(listPath("/orders/counts", ordersQuery("2026-11-06", CEBU))).toBe("/orders/counts?date=2026-11-06&branchId=4");
    expect(listPath("/orders", ordersQuery("2026-11-06", null, "placed"))).toBe("/orders?date=2026-11-06&status=placed");
  });

  test("are led to from another screen of that branch", () => {
    expect(ordersPath("2026-11-06", CEBU, "placed")).toBe("/orders?date=2026-11-06&status=placed&branch=4");
    expect(ordersPath("2026-11-06", CEBU)).toBe("/orders?date=2026-11-06&branch=4");
    expect(ordersPath("2026-11-06", null)).toBe("/orders?date=2026-11-06");
  });

  test("each say where they are, and nothing while there is one branch or an older API", () => {
    expect(branchLabel([MAIN, CEBU], { id: 7, branchId: 4 } as OrderSummaryView)).toBe("Cebu");
    expect(branchLabel([MAIN], { id: 7, branchId: 3 } as OrderSummaryView)).toBeNull();
    expect(branchLabel([MAIN, CEBU], { id: 7 } as OrderSummaryView)).toBeNull();
  });

  test("have the arrows and the cut-off of the branch that is chosen", () => {
    const { cutoff, deliveryDays } = calendarOf([MAIN, CEBU], CEBU, MAIN);
    expect(stepDeliveryDay("2026-11-27", deliveryDays, 1)).toBe("2026-11-28"); // Fri to Sat
    expect(stepDeliveryDay("2026-11-29", deliveryDays, 1)).toBe("2026-12-05"); // Sun to Sat
    expect(emptyDateNote(cutoff, CEBU)).toBe("Orders placed before 10:00 AM today will show here.");
  });

  test("do not come to a branch that is closed", () => {
    expect(emptyDateNote("10:00:00", CLOSED)).toBe("Davao is closed: it gets no more orders.");
  });
});

const placed = {
  placedAt: "2026-11-26T02:00:00Z",
  resellerName: "Aling Rosa",
  confirmedAt: null,
  deliveredAt: null,
  cancelledAt: null,
  paidAt: null,
};

describe("production run", () => {
  // The API gives a second row to lines that took fractions where the product's unit now does not,
  // under the name they kept, which can be the name of the unit of today.
  test("two rows of one product under one unit name have their own keys", () => {
    const rows = [
      { productId: 5, unit: "kg" },
      { productId: 5, unit: "kg" },
    ];
    expect(new Set(rows.map(runRowKey)).size).toBe(2);
  });

  // Plan PI10, W8.
  test("a row's key is its variant, its unit and its position", () => {
    const sizes = [
      { productId: 5, variantId: 21, unit: "pack" },
      { productId: 5, variantId: 22, unit: "pack" },
    ];
    expect(sizes.map((row) => runRowKey(row, 0))).toEqual(["21 pack 0", "22 pack 0"]);
    expect(runRowKey({ ...sizes[0], unit: "kg" }, 0)).toBe("21 kg 0");
  });

  test("a row from an API release before variants is keyed by its product", () => {
    expect(runRowKey({ productId: 5, unit: "kg" }, 3)).toBe("5 kg 3");
  });
});

const event = (
  at: string,
  fromStatus: OrderEventView["fromStatus"],
  toStatus: OrderEventView["toStatus"],
  paid: boolean,
  actorType: OrderEventView["actorType"] = "owner",
  actorName: string | null = "Nena Santos",
  actorRole?: OrderEventView["actorRole"],
): OrderEventView => ({ at, fromStatus, toStatus, paid, actorType, actorName, ...(actorRole === undefined ? {} : { actorRole }) });

describe("order history", () => {
  test("lists the placement, then each event with its label and who did it", () => {
    const events = [
      event("2026-11-26T03:00:00Z", "placed", "confirmed", false),
      event("2026-11-27T03:00:00Z", "confirmed", "delivered", false),
      event("2026-11-28T03:00:00Z", "delivered", "delivered", true),
    ];

    expect(orderHistory({ ...placed, events })).toEqual([
      { label: "Placed", at: "2026-11-26T02:00:00Z", by: "Aling Rosa" },
      { label: "Confirmed", at: "2026-11-26T03:00:00Z", by: "Nena Santos" },
      { label: "Delivered", at: "2026-11-27T03:00:00Z", by: "Nena Santos" },
      { label: "Marked paid", at: "2026-11-28T03:00:00Z", by: "Nena Santos" },
    ]);
  });

  test("delivering as paid is one entry", () => {
    const events = [
      event("2026-11-26T03:00:00Z", "placed", "confirmed", false),
      event("2026-11-27T03:00:00Z", "confirmed", "delivered", true),
    ];

    expect(orderHistory({ ...placed, events }).map((e) => e.label)).toEqual([
      "Placed",
      "Confirmed",
      "Delivered and paid",
    ]);
  });

  test("a cancellation names whoever did it, the reseller or the owner", () => {
    const byReseller = [event("2026-11-26T03:00:00Z", "placed", "cancelled", false, "reseller", "Aling Rosa")];
    const byOwner = [event("2026-11-26T03:00:00Z", "confirmed", "cancelled", false)];

    expect(orderHistory({ ...placed, events: byReseller }).at(-1)).toEqual({
      label: "Cancelled",
      at: "2026-11-26T03:00:00Z",
      by: "Aling Rosa",
    });
    expect(orderHistory({ ...placed, events: byOwner }).at(-1)?.by).toBe("Nena Santos");
  });

  test("an owner with no display name reads Owner", () => {
    const events = [event("2026-11-26T03:00:00Z", "placed", "confirmed", false, "owner", null)];

    expect(orderHistory({ ...placed, events }).at(-1)?.by).toBe("Owner");
  });

  test("a nameless event reads Staff for staff and Owner for the owner", () => {
    const events = [
      event("2026-11-26T03:00:00Z", "placed", "confirmed", false, "owner", null, "staff"),
      event("2026-11-27T03:00:00Z", "confirmed", "delivered", false, "owner", null, "owner"),
    ];

    expect(orderHistory({ ...placed, events }).map((e) => e.by)).toEqual(["Aling Rosa", "Staff", "Owner"]);
  });

  test("an event with a name keeps the name whatever the role", () => {
    const events = [event("2026-11-26T03:00:00Z", "placed", "confirmed", false, "owner", "Ramon Cruz", "staff")];

    expect(orderHistory({ ...placed, events }).at(-1)?.by).toBe("Ramon Cruz");
  });

  test("an older API sends no role, and a nameless owner's event still reads Owner", () => {
    const events = [event("2026-11-26T03:00:00Z", "placed", "confirmed", false, "owner", null)];

    expect("actorRole" in events[0]).toBe(false);
    expect(orderHistory({ ...placed, events }).at(-1)?.by).toBe("Owner");
  });

  test("a reseller's nameless event has no name, with or without a role", () => {
    const events = [event("2026-11-26T03:00:00Z", "placed", "cancelled", false, "reseller", null, null)];

    expect(orderHistory({ ...placed, events }).at(-1)?.by).toBeNull();
  });

  test("without events, it falls back to the order's timestamps; only the placement names the reseller", () => {
    const order = {
      ...placed,
      confirmedAt: "2026-11-26T03:00:00Z",
      deliveredAt: "2026-11-27T03:00:00Z",
      paidAt: "2026-11-28T03:00:00Z",
      events: [],
    };

    expect(orderHistory(order)).toEqual([
      { label: "Placed", at: "2026-11-26T02:00:00Z", by: "Aling Rosa" },
      { label: "Confirmed", at: "2026-11-26T03:00:00Z", by: null },
      { label: "Delivered", at: "2026-11-27T03:00:00Z", by: null },
      { label: "Paid", at: "2026-11-28T03:00:00Z", by: null },
    ]);
    expect(orderHistory({ ...placed, cancelledAt: "2026-11-26T04:00:00Z", events: [] }).map((e) => e.label)).toEqual([
      "Placed",
      "Cancelled",
    ]);
  });

  test("a freshly placed order has no events and still shows who placed it", () => {
    expect(orderHistory({ ...placed, events: [] })).toEqual([
      { label: "Placed", at: "2026-11-26T02:00:00Z", by: "Aling Rosa" },
    ]);
  });
});
