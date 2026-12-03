import { describe, expect, test } from "vitest";
import type { OrderCountsView } from "../api-types";
import { confirmedFooter, defaultDeliveryDate, orderChips, summarize } from "./order-counts";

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

describe("order counts", () => {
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

  test("opens on the earliest open delivery date, else the next delivery day", () => {
    expect(defaultDeliveryDate("2026-11-27", [1, 2, 3, 4, 5, 6], "2026-12-01")).toBe("2026-11-27");
    expect(defaultDeliveryDate(null, [1, 2, 3, 4, 5, 6], "2026-12-01")).toBe("2026-12-01");
    // Without the API's answer: Saturday 28 Nov 2026 in Manila, Monday to Saturday: Monday.
    expect(defaultDeliveryDate(null, [1, 2, 3, 4, 5, 6], undefined, new Date("2026-11-28T02:00:00Z"))).toBe("2026-11-30");
  });
});
