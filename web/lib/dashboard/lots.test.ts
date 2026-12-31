import { describe, expect, it } from "vitest";
import type { LotDetailView, OrderLotView, StockMovementView, StockRowView } from "../api-types";
import { ApiError } from "./api";
import { CEBU, CLOSED, MAIN } from "./branches.fixtures";
import {
  alsoAt,
  beforeExpiry,
  expiringDays,
  expiringFailure,
  expiringGroups,
  expiringPath,
  lotControl,
  lotMark,
  lotName,
  lotPath,
  maySort,
  movedLot,
  orderLots,
  receivePath,
  rowActions,
  shownOf,
  withoutLot,
} from "./lots";

// Plan PI12, WA1: what the screens say of the lots of a variant.

describe("a lot's name", () => {
  it("is its code and its last day, or the one it has", () => {
    expect(lotName({ code: "A1", expiresOn: "2027-02-14" })).toBe("A1, expires 14 Feb 2027");
    expect(lotName({ code: "", expiresOn: "2027-12-01" })).toBe("Expires 1 Dec 2027");
    expect(lotName({ code: "A1", expiresOn: null })).toBe("A1, no expiry date");
  });

  it("keeps a code as it was typed, markup and all: the page renders it as text", () => {
    expect(lotName({ code: "<b>A1</b>", expiresOn: null })).toBe("<b>A1</b>, no expiry date");
  });
});

describe("a lot's mark", () => {
  it("goes by what the API says of today", () => {
    expect(lotMark({ expired: true, daysLeft: -3 })).toBe("Expired");
    expect(lotMark({ expired: false, daysLeft: 0 })).toBe("Expires today");
    expect(lotMark({ expired: false, daysLeft: 1 })).toBe("Expires in 1 day");
    expect(lotMark({ expired: false, daysLeft: 6 })).toBe("Expires in 6 days");
  });

  it("is none for a lot with no date", () => {
    expect(lotMark({ expired: false, daysLeft: null })).toBeNull();
  });
});

describe("the goods in no lot", () => {
  it("are said once lots are on, and when short with the two counts that mend it: each lot, then the variant", () => {
    expect(withoutLot({ lotsTracked: true, withoutLot: 3 })).toBe("3 without a lot");
    expect(withoutLot({ lotsTracked: true, withoutLot: 0 })).toBe("0 without a lot");
    expect(withoutLot({ lotsTracked: true, withoutLot: -2.5 })).toBe("2.5 short without a lot: count each lot, then all of it");
  });

  it("are not said with lots off, nor of an API release before lots", () => {
    expect(withoutLot({ lotsTracked: false, withoutLot: 12 })).toBeNull();
    expect(withoutLot({})).toBeNull();
  });
});

describe("the lot of a line of the history", () => {
  const movement = (more: Partial<StockMovementView>) => movedLot({ lotId: 5, lotCode: "A1", lotExpiresOn: "2027-02-14", ...more });

  it("is named as the lot is", () => {
    expect(movement({})).toBe("A1, expires 14 Feb 2027");
    expect(movement({ lotCode: "" })).toBe("Expires 14 Feb 2027");
    expect(movement({ lotExpiresOn: null })).toBe("A1, no expiry date");
  });

  it("is none for the goods in no lot, and for an API release before lots", () => {
    expect(movement({ lotId: null, lotCode: null, lotExpiresOn: null })).toBeNull();
    expect(movedLot({})).toBeNull();
  });
});

describe("the control of a product's lots", () => {
  it("is the owner's, for a product whose stock is tracked", () => {
    expect(lotControl({ stockTracked: true, lotsTracked: false }, true)).toBe("Track lots");
    expect(lotControl({ stockTracked: true, lotsTracked: true }, true)).toBe("Stop lot tracking");
    expect(lotControl({ stockTracked: false, lotsTracked: false }, true)).toBeNull();
    expect(lotControl({ stockTracked: true, lotsTracked: false }, false)).toBeNull();
  });

  it("is still there to turn lots off when an older release stopped the stock under them", () => {
    expect(lotControl({ stockTracked: false, lotsTracked: true }, true)).toBe("Stop lot tracking");
  });

  it("is none on an API release before lots", () => {
    expect(lotControl({ stockTracked: true }, true)).toBeNull();
  });
});

describe("what a member does to a variant", () => {
  it("is to remove what is in no lot once lots are on, and to receive on the variant's page", () => {
    const row = { id: 12, productId: 7, lotsTracked: true };
    expect(rowActions(row, true)).toEqual([
      { action: "adjust", label: "Removed without a lot" },
      { action: "count", label: "Count" },
      { action: "reorder", label: "Reorder point" },
    ]);
    expect(rowActions(row, false).map(({ action }) => action)).toEqual(["adjust", "count"]);
    expect(receivePath(row)).toBe("/stock/12?product=7");
    expect(receivePath({ ...row, branchId: 3 }, [MAIN])).toBe("/stock/12?product=7");
    expect(receivePath({ ...row, branchId: 4 }, [MAIN, CEBU])).toBe("/stock/12?product=7&branch=4");
  });

  it("is as before with lots off, and on an API release before lots", () => {
    for (const row of [{ id: 12, productId: 7, lotsTracked: false }, { id: 12, productId: 7 }]) {
      expect(rowActions(row, false)[0]).toEqual({ action: "adjust", label: "Received or removed" });
      expect(receivePath(row)).toBeNull();
    }
  });
});

// Plan PI12, WB1: the expiring list, a lot's page and an order's lots.

describe("the days of the expiring list", () => {
  it("are read from the address, and are 30 for anything the page does not offer", () => {
    for (const days of [7, 30, 60, 90]) expect(expiringDays(String(days))).toBe(days);
    for (const text of [null, "", "0", "31", "-7", "abc", "07", "7.0", "7,30"]) expect(expiringDays(text), String(text)).toBe(30);
  });

  it("are written to the address, but for the usual ones", () => {
    expect(expiringPath(30)).toBe("/stock/expiring");
    expect(expiringPath(7)).toBe("/stock/expiring?days=7");
  });
});

describe("the expiring list", () => {
  const lot = (more: Partial<LotDetailView>): LotDetailView => ({
    id: 21,
    variantId: 11,
    code: "A1",
    expiresOn: "2027-02-20",
    onHand: 5,
    expired: false,
    daysLeft: 6,
    productId: 7,
    productName: "Tocino",
    variantLabel: "250 g",
    unitName: "Pack",
    createdAt: "2027-02-01T02:00:00Z",
    ...more,
  });

  it("has what is expired apart from what will be, each in the API's order", () => {
    const lots = [lot({ id: 1, expired: true, daysLeft: -3 }), lot({ id: 2, expired: true, daysLeft: -1 }), lot({ id: 3 }), lot({ id: 4 })];
    expect(expiringGroups(lots).map(({ title, lots: of }) => [title, of.map(({ id }) => id)])).toEqual([
      ["Expired", [1, 2]],
      ["Expires soon", [3, 4]],
    ]);
  });

  it("has no part with nothing in it", () => {
    expect(expiringGroups([lot({})]).map(({ title }) => title)).toEqual(["Expires soon"]);
    expect(expiringGroups([lot({ expired: true })]).map(({ title }) => title)).toEqual(["Expired"]);
    expect(expiringGroups([])).toEqual([]);
  });

  it("says when it does not show all there is", () => {
    expect(shownOf(100, 240, "lots")).toBe("The first 100 of 240 lots.");
    expect(shownOf(3, 3, "lots")).toBeNull();
  });

  it("is not available yet on an API release before it, and any other failure is the screen's", () => {
    expect(expiringFailure(new ApiError({ status: 404 }))).toBe("The expiring list is not available yet. Try again in a few minutes.");
    expect(expiringFailure(new ApiError({ status: 500 }))).toBeNull();
    expect(expiringFailure(null)).toBeNull();
  });
});

describe("an API release before the expiring list", () => {
  const row: Pick<StockRowView, "lotsTracked" | "withoutLot" | "expired"> = { lotsTracked: true, withoutLot: 4 };

  it("is told by a row that says nothing of what is expired, and has no sort and no page of a lot", () => {
    expect(beforeExpiry(row)).toBe(true);
    expect(maySort(row)).toBe(false);
    expect(lotPath(row, { id: 21 })).toBeNull();
  });

  it("is not one that says that nothing is", () => {
    expect(beforeExpiry({ expired: 0 })).toBe(false);
    expect(lotPath({ expired: 0 }, { id: 21 })).toBe("/stock/lots/21");
  });
});

describe("sorting goods into a lot", () => {
  it("is offered once lots are on, for goods that are in none", () => {
    expect(maySort({ lotsTracked: true, withoutLot: 4, expired: 0 })).toBe(true);
    expect(maySort({ lotsTracked: true, withoutLot: 0, expired: 0 })).toBe(false);
    expect(maySort({ lotsTracked: true, withoutLot: -2, expired: 0 })).toBe(false);
    expect(maySort({ lotsTracked: false, withoutLot: 4, expired: 0 })).toBe(false);
  });
});

describe("the lots of an order", () => {
  const of = (more: Partial<OrderLotView>): OrderLotView => ({
    variantId: 11,
    productName: "Tocino",
    variantLabel: "250 g",
    unitName: "Pack",
    lotId: 21,
    code: "A1",
    expiresOn: "2027-02-20",
    quantity: 5,
    ...more,
  });

  it("name what was delivered, from which lot and how much", () => {
    expect(orderLots([of({}), of({ code: "", quantity: 2 }), of({ lotId: null, code: null, expiresOn: null, variantLabel: "", quantity: 1.25, unitName: "Kilo" })])).toEqual([
      { name: "Tocino · 250 g", lot: "A1, expires 20 Feb 2027", lotId: 21, quantity: "5 Pack" },
      { name: "Tocino · 250 g", lot: "Expires 20 Feb 2027", lotId: 21, quantity: "2 Pack" },
      { name: "Tocino", lot: "Without a lot", lotId: null, quantity: "1.25 Kilo" },
    ]);
  });

  it("say of a product with no lots that it was without one, on an order that has some of another's", () => {
    const longganisa = of({ variantId: 12, productName: "Longganisa", variantLabel: "", unitName: "Kilo", lotId: null, code: null, expiresOn: null, quantity: 1.25 });
    expect(orderLots([of({}), longganisa]).map(({ name, lot }) => `${name}: ${lot}`)).toEqual(["Tocino · 250 g: A1, expires 20 Feb 2027", "Longganisa: Without a lot"]);
  });

  it("are none when nothing of it was of a lot: the goods of a product with lots off are not said to lack one", () => {
    expect(orderLots([of({ lotId: null, code: null, expiresOn: null })])).toEqual([]);
    expect(orderLots([])).toEqual([]);
  });
});

// Plan PI15, C-W1: a recall asks where the rest of the goods went.
describe("where else a lot is", () => {
  const lot = { unitName: "Pack", alsoAt: [{ branchId: 4, lotId: 21, onHand: 4 }, { branchId: 5, lotId: 22, onHand: 0 }] };

  it("is said of each other branch, with what is there, a closed one and one with nothing left too", () => {
    expect(alsoAt(lot, [MAIN, CEBU, CLOSED])).toEqual([
      { lotId: 21, text: "Cebu, 4 Pack" },
      { lotId: 22, text: "Davao, none left" },
    ]);
    // A branch that was added since the branches were read.
    expect(alsoAt(lot, [MAIN, CEBU])[1]).toEqual({ lotId: 22, text: "Another branch, none left" });
  });

  it("is nowhere for a lot of one place, and with an API release before transfers", () => {
    expect(alsoAt({ ...lot, alsoAt: [] }, [MAIN, CEBU])).toEqual([]);
    expect(alsoAt({ unitName: "Pack" }, [MAIN, CEBU])).toEqual([]);
  });
});
