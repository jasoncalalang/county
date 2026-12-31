import { describe, expect, it } from "vitest";
import type { PurchaseOrderStatus } from "../api-types";
import { ApiError } from "./api";
import { CEBU, MAIN } from "./branches.fixtures";
import {
  amountText,
  beforePurchasing,
  lineTotal,
  orderTotal,
  paperHeading,
  PURCHASE_FILTERS,
  PURCHASE_STATUS_LABEL,
  purchaseActions,
  purchaseAt,
  purchaseFilter,
  purchaseTitle,
} from "./purchase-orders";

const STATUSES: PurchaseOrderStatus[] = ["draft", "ordered", "closed", "cancelled"];

// Plan PI14, W2: the figures, as the API works them out.
describe("what a purchase order comes to", () => {
  it.each([
    [1250, 10, 12500],
    [99.99, 0.333, 33.3],
    [0.05, 0.5, 0.03],
    [1.01, 0.5, 0.51],
    [0.01, 0.499, 0],
    [0, 9999, 0],
    [1.15, 3, 3.45],
    [9999999999.99, 1, 9999999999.99],
    [12345678.91, 809.5, 9993827077.65],
  ])("%s x %s is %s, half up to centavos", (cost, quantity, total) => {
    expect(lineTotal(cost, quantity)).toBe(total);
  });

  it("adds the lines to the centavo", () => {
    expect(orderTotal([0.1, 0.2])).toBe(0.3);
    expect(orderTotal([33.3, 12500, 0.03])).toBe(12533.33);
    expect(orderTotal([])).toBe(0);
  });

  it("says how much that is in the product's own unit", () => {
    const line = { quantity: 10, unitName: "Sack", contains: 25, baseUnitName: "kg" };
    expect(amountText(line)).toBe("10 Sack of 25 kg = 250 kg");
    expect(amountText({ ...line, quantity: 2.5 })).toBe("2.5 Sack of 25 kg = 62.5 kg");
    expect(amountText({ ...line, quantity: 0.001, contains: 3 })).toBe("0.001 Sack of 3 kg = 0.003 kg");
    expect(amountText({ ...line, quantity: 1.1, contains: 3 })).toBe("1.1 Sack of 3 kg = 3.3 kg");
    expect(amountText({ quantity: 10, unitName: "kg", contains: 1, baseUnitName: "kg" })).toBe("10 kg");
    // Another unit that happens to hold one of it is still said to.
    expect(amountText({ quantity: 10, unitName: "Bag", contains: 1, baseUnitName: "kg" })).toBe("10 Bag of 1 kg = 10 kg");
  });
});

// Plan PI14, W3 and W5: what each status is called, offers and prints as.
describe("the status of a purchase order", () => {
  it("has a word and a chip for each", () => {
    expect(STATUSES.map((status) => PURCHASE_STATUS_LABEL[status])).toEqual(["Draft", "Ordered", "Closed", "Cancelled"]);
    expect(PURCHASE_FILTERS).toEqual(["all", ...STATUSES]);
  });

  it("is taken from the address, or is every one", () => {
    expect(STATUSES.map(purchaseFilter)).toEqual(STATUSES);
    expect([null, "", "received", "toString"].map(purchaseFilter)).toEqual(["all", "all", "all", "all"]);
  });

  it("says what the owner may do", () => {
    expect(purchaseActions("draft")).toEqual(["save", "order", "cancel"]);
    expect(purchaseActions("ordered")).toEqual(["close", "cancel", "print", "copy"]);
    expect(purchaseActions("closed")).toEqual(["print", "copy"]);
    expect(purchaseActions("cancelled")).toEqual([]);
  });

  it("heads a paper that is no order", () => {
    expect(STATUSES.map(paperHeading)).toEqual(["DRAFT, not ordered", null, null, "CANCELLED"]);
  });

  it("is titled by its number", () => {
    expect(purchaseTitle(12)).toBe("Purchase order 12");
  });

  // Plan PI15, B-W7.
  it("is titled with its branch once there are two", () => {
    expect(purchaseAt({ number: 12, branchId: 4 }, [MAIN, CEBU])).toBe("Purchase order 12 at Cebu");
    expect(purchaseAt({ number: 12, branchId: 3 }, [MAIN])).toBe("Purchase order 12");
    expect(purchaseAt({ number: 12 }, [])).toBe("Purchase order 12");
  });
});

it("reads a list that is not there as an older server, and nothing else", () => {
  expect(beforePurchasing(new ApiError({ status: 404 }))).toBe(true);
  expect(beforePurchasing(new ApiError({ status: 502 }))).toBe(false);
  expect(beforePurchasing(new TypeError("Failed to fetch"))).toBe(false);
  expect(beforePurchasing(null)).toBe(false);
});
