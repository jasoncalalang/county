import { describe, expect, it } from "vitest";
import type { StockMovementView } from "../api-types";
import { lotControl, lotMark, lotName, movedLot, receivePath, rowActions, withoutLot } from "./lots";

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
  });

  it("is as before with lots off, and on an API release before lots", () => {
    for (const row of [{ id: 12, productId: 7, lotsTracked: false }, { id: 12, productId: 7 }]) {
      expect(rowActions(row, false)[0]).toEqual({ action: "adjust", label: "Received or removed" });
      expect(receivePath(row)).toBeNull();
    }
  });
});
