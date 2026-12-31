import { describe, expect, it } from "vitest";
import type { BranchView, StockMovementView, StockRowView } from "../api-types";
import { ApiError } from "./api";
import { CEBU, CLOSED, MAIN } from "./branches.fixtures";
import { beforeStock, historyLine, idIn, lowMark, newVariantNote, openingNote, stockActions, stockFigures, stockName, stockPath, stockRowKey, stockTabs, stockTitle, trackingControl, variantRow } from "./stock";

// Plan PI11, W1, W5, W8 and W9: what the screens say of stock on hand.

describe("a variant's figures", () => {
  it("are what is on hand, promised and available", () => {
    expect(stockFigures({ onHand: 12, committed: 5, available: 7 })).toBe("12 on hand, 5 promised, 7 available");
    expect(stockFigures({ onHand: 5, committed: 5, available: 0 })).toBe("5 on hand, 5 promised, 0 available");
    expect(stockFigures({ onHand: 2.5, committed: 0.125, available: 2.375 })).toBe("2.5 on hand, 0.125 promised, 2.375 available");
  });

  // Plan PI12, WB1: an API release before the expiring list says nothing of what is expired.
  it("say what of it is expired, and nothing of it when nothing is", () => {
    expect(stockFigures({ onHand: 20, expired: 4, committed: 6, available: 10 })).toBe("20 on hand, 4 expired, 6 promised, 10 available");
    expect(stockFigures({ onHand: 20, expired: 0, committed: 6, available: 14 })).toBe("20 on hand, 6 promised, 14 available");
  });

  // Plan PI14, W8 and W9: an API release before receiving says nothing of what is on order.
  it("say what is on order, and nothing of it when nothing is", () => {
    const figures = { onHand: 12, committed: 5, available: 7 };
    expect(stockFigures({ ...figures, onOrder: 8 })).toBe("12 on hand, 5 promised, 7 available, 8 on order");
    expect(stockFigures({ ...figures, onOrder: 0.125 })).toBe("12 on hand, 5 promised, 7 available, 0.125 on order");
    expect(stockFigures({ onHand: 3, committed: 7, available: -4, onOrder: 10 })).toBe("3 on hand, 7 promised, short by 4, 10 on order");
    expect(stockFigures({ ...figures, onOrder: 0 })).toBe("12 on hand, 5 promised, 7 available");
    expect(stockFigures(figures)).toBe("12 on hand, 5 promised, 7 available");
  });

  it("say how much is short when more is promised or gone than there was", () => {
    expect(stockFigures({ onHand: 3, committed: 7, available: -4 })).toBe("3 on hand, 7 promised, short by 4");
    expect(stockFigures({ onHand: -3, committed: 0, available: -3 })).toBe("-3 on hand, 0 promised, short by 3");
  });

  it("are of the product and its label", () => {
    expect(stockName({ productName: "Tocino", variantLabel: "250 g" })).toBe("Tocino · 250 g");
    expect(stockName({ productName: "Puto", variantLabel: "" })).toBe("Puto");
  });

  it("are marked low by the API's word, with the point", () => {
    expect(lowMark({ low: true, reorderPoint: 6 })).toBe("Low: order again at 6");
    expect(lowMark({ low: false, reorderPoint: 6 })).toBeNull();
    expect(lowMark({ low: false, reorderPoint: null })).toBeNull();
  });
});

// Plan PI15, A-W1
describe("a row of stock", () => {
  it("is a variant at a branch, and the variant alone from an API release before branches", () => {
    const keys = [{ id: 11, branchId: 1 }, { id: 11, branchId: 2 }, { id: 1, branchId: 11 }, { id: 11 }].map(stockRowKey);
    expect(new Set(keys).size).toBe(4);
    expect(stockRowKey({ id: 11, branchId: 2 })).toBe(keys[1]);
  });
});

describe("what a member may do", () => {
  it("is to receive, remove and count; the reorder point is the owner's", () => {
    const staff = [
      { action: "adjust", label: "Received or removed" },
      { action: "count", label: "Count" },
    ];
    expect(stockActions(false)).toEqual(staff);
    expect(stockActions(true)).toEqual([...staff, { action: "reorder", label: "Reorder point" }]);
  });

  it("is the owner's to start and stop tracking, and nobody's on an older server", () => {
    expect(trackingControl({ stockTracked: false }, true)).toBe("Track stock");
    expect(trackingControl({ stockTracked: true }, true)).toBe("Stop tracking");
    expect(trackingControl({}, true)).toBeNull();
    expect(trackingControl({ stockTracked: false }, false)).toBeNull();
    expect(trackingControl({ stockTracked: true }, false)).toBeNull();
  });

  // Plan PI12, WA3: the API refuses it until the lots are off, and their own control stands beside it.
  it("is not to stop tracking while lots are on", () => {
    expect(trackingControl({ stockTracked: true, lotsTracked: true }, true)).toBeNull();
    expect(trackingControl({ stockTracked: true, lotsTracked: false }, true)).toBe("Stop tracking");
    expect(trackingControl({ stockTracked: false, lotsTracked: true }, true)).toBe("Track stock");
  });
});

describe("an older server", () => {
  it("is known by a 404 for the list of stock, and by nothing else", () => {
    expect(beforeStock(new ApiError({ status: 404 }))).toBe(true);
    for (const error of [new ApiError({ status: 403 }), new ApiError({ status: 500 }), new TypeError("Failed to fetch"), null]) {
      expect(beforeStock(error)).toBe(false);
    }
  });
});

describe("starting to track a product", () => {
  // Plan PI11, W7.
  it("says what to count, and that orders above it are refused from then on", () => {
    expect(openingNote({ unitName: "Pack" })).toBe(
      "Count what you have, in Pack. Count what open orders hold too, but nothing that has left. From then on, orders above what is available are refused.",
    );
  });
});

describe("adding a variant", () => {
  it("asks for its count when the product is tracked", () => {
    expect(newVariantNote({ stockTracked: true })).toBe("This product is tracked: count the new variant on Stock before resellers can order it.");
    expect(newVariantNote({ stockTracked: false })).toBeNull();
    expect(newVariantNote({})).toBeNull();
  });

  // Plan PI12, WA3.
  it("asks to receive it into a lot when lots are on", () => {
    expect(newVariantNote({ stockTracked: true, lotsTracked: true })).toBe(
      "This product is tracked by lot: receive the new variant into a lot on Stock before resellers can order it.",
    );
    expect(newVariantNote({ stockTracked: true, lotsTracked: false })).toBe("This product is tracked: count the new variant on Stock before resellers can order it.");
    expect(newVariantNote({ stockTracked: false, lotsTracked: true })).toBeNull();
  });
});

describe("a line of the history", () => {
  const movement = (more: Partial<StockMovementView>) => historyLine({ reason: "received", change: 10, actorName: "Jason", actorRole: "owner", ...more });

  // Plan PI13, B31
  it("says what a run made and what it used, with the address of the run, of a lot or of none", () => {
    for (const lotId of [null, 21, undefined]) {
      expect(movement({ reason: "produced", change: 96, lotId, productionRunId: 7 })).toMatchObject({ what: "Made", change: "+96", run: "/production-run?made=7" });
      expect(movement({ reason: "used", change: -20, lotId, productionRunId: 8 })).toMatchObject({ what: "Used to make", change: "-20", run: "/production-run?made=8" });
    }
    expect(movement({ reason: "delivered", productionRunId: null }).run).toBeNull();
    expect(movement({ reason: "delivered" }).run).toBeNull();
  });

  // Plan PI14, W8
  it("says of whom goods were received and for which purchase order, and nothing more of goods entered by hand", () => {
    const from = (supplierName: string) => movement({ purchaseOrderId: 7, purchaseOrderNumber: 12, supplierName }).what;
    expect(from("Acme")).toBe("Received from Acme, purchase order 12");
    // A direction control in the name would turn round the number after it.
    expect(from("\u202EemcA\u2066")).toBe("Received from emcA, purchase order 12");
    expect(movement({ purchaseOrderId: null, purchaseOrderNumber: null, supplierName: null }).what).toBe("Received");
    expect(movement({}).what).toBe("Received");
  });

  // Plan PI15, C-W1
  it("says where goods went and where they came from, by the branch as it is called now", () => {
    const went = (reason: string, otherBranchId?: number | null, branches = [MAIN, CEBU]) =>
      historyLine({ reason, change: 5, actorName: null, actorRole: "owner", otherBranchId }, branches).what;
    expect(went("transfer_out", CEBU.id)).toBe("Moved to Cebu");
    expect(went("transfer_in", MAIN.id)).toBe("Moved from Main");
    expect(went("transfer_out", CLOSED.id, [MAIN, CLOSED])).toBe("Moved to Davao");
    // The branches could not be read, or one was added since they were.
    expect(went("transfer_out", 99)).toBe("Moved to another branch");
    expect(went("transfer_in", CEBU.id, [])).toBe("Moved from another branch");
    // Another reason names no branch, whatever comes with it.
    expect(went("received", CEBU.id)).toBe("Received");
  });

  it("says what moved the stock and which way", () => {
    const said = (reason: string, change: number) => {
      const line = movement({ reason, change });
      return `${line.what} ${line.change}`;
    };
    expect(said("opening", 0)).toBe("First count 0");
    expect(said("count", -3)).toBe("Counted -3");
    expect(said("received", 10)).toBe("Received +10");
    expect(said("returned", 0.125)).toBe("Returned +0.125");
    expect(said("damaged", -1)).toBe("Damaged -1");
    expect(said("spoiled", -1)).toBe("Spoiled -1");
    expect(said("lost", -1)).toBe("Lost -1");
    expect(said("own_use", -1)).toBe("Used by the business -1");
    expect(said("delivered", -27)).toBe("Delivered -27");
    // A newer server may have one more, and a name the page looks up must not be one of Object's.
    expect(said("repacked", 5)).toBe("Changed +5");
    expect(said("constructor", 5)).toBe("Changed +5");
  });

  it("names who made it with their role, which no name can hide", () => {
    expect(movement({}).who).toBe("Jason (owner)");
    expect(movement({ actorName: "Jason (owner)\u202E", actorRole: "staff" }).who).toBe("Jason (owner) (staff)");
    expect(movement({ actorName: null }).who).toBe("Owner");
    expect(movement({ actorName: null, actorRole: "staff" }).who).toBe("Staff");
  });
});

// Plan PI12, WB1
describe("a line of a lot", () => {
  it("says to whom a delivery went, and nothing of an API release that does not", () => {
    const delivered = { reason: "delivered", change: -3, actorName: "Jason", actorRole: "owner" as const };
    expect(historyLine({ ...delivered, resellerName: "Rosa" })).toEqual({ what: "Delivered", to: "to Rosa", change: "-3", who: "Jason (owner)", run: null });
    expect(historyLine(delivered).to).toBeNull();
    expect(historyLine({ ...delivered, reason: "received", resellerName: null }).to).toBeNull();
  });

  it("says whether goods went into the lot or out of it, and neither of the goods in none", () => {
    const said = (change: number, lotId: number | null) => {
      const moved = { reason: "lotted", change, lotId, actorName: "Jason", actorRole: "owner" as const };
      return historyLine(moved).what;
    };
    expect(said(3, 21)).toBe("Sorted into a lot");
    expect(said(-3, null)).toBe("Moved between lots and no lot");
    expect(said(-5, 21)).toBe("Taken out of the lot");
    expect(said(5, null)).toBe("Moved between lots and no lot");
  });
});

describe("the address of a variant's history", () => {
  it("has the variant and its product", () => {
    expect(stockPath({ id: 12, productId: 7 })).toBe("/stock/12?product=7");
  });

  // Plan PI15, B-W7.
  it("has the branch of the row once there are two", () => {
    expect(stockPath({ id: 12, productId: 7, branchId: 4 }, [MAIN, CEBU])).toBe("/stock/12?product=7&branch=4");
    expect(stockPath({ id: 12, productId: 7, branchId: 5 }, [MAIN, CLOSED])).toBe("/stock/12?product=7&branch=5");
    expect(stockPath({ id: 12, productId: 7, branchId: 3 }, [MAIN])).toBe("/stock/12?product=7");
    expect(stockPath({ id: 12, productId: 7 }, [MAIN, CEBU])).toBe("/stock/12?product=7");
  });

  it("is read back as ids, and anything else as none", () => {
    expect(idIn("12")).toBe(12);
    for (const text of [null, undefined, "", "0", "-1", "1.5", "1e3", "12/..", "9999999999999999"]) expect(idIn(text)).toBeNull();
  });
});

// Plan PI14: purchase orders are the owner's, and the pages under a tab are of it.
describe("the tabs of Stock", () => {
  const labels = (owner: boolean) => stockTabs(owner, "/stock").map(({ label }) => label);
  const current = (pathname: string) => stockTabs(true, pathname).filter((tab) => tab.current).map(({ label }) => label);

  it("are of the owner and of staff", () => {
    expect(labels(true)).toEqual(["On hand", "Expiring", "Receiving", "Purchase orders"]);
    expect(labels(false)).toEqual(["On hand", "Expiring", "Receiving"]);
  });

  it("lead to the pages", () => {
    expect(stockTabs(true, "/stock").map(({ href }) => href)).toEqual(["/stock", "/stock/expiring", "/stock/receiving", "/stock/purchase-orders"]);
  });

  // Plan PI15, C-W1
  it("have the transfers once there are two branches, a closed one too, and for staff as well", () => {
    const of = (owner: boolean, branches: BranchView[]) => stockTabs(owner, "/stock/transfers", branches).map(({ label, current }) => (current ? `${label}, current` : label));
    expect(of(true, [MAIN, CEBU])).toEqual(["On hand", "Expiring", "Receiving", "Transfers, current", "Purchase orders"]);
    expect(of(false, [MAIN, CLOSED])).toEqual(["On hand", "Expiring", "Receiving", "Transfers, current"]);
    expect(of(true, [MAIN])).toEqual(["On hand", "Expiring", "Receiving", "Purchase orders"]);
    expect(stockTabs(true, "/stock", [MAIN, CEBU]).find(({ label }) => label === "Transfers")?.href).toBe("/stock/transfers");
  });

  it("mark the one a page is under", () => {
    expect(current("/stock")).toEqual(["On hand"]);
    expect(current("/stock/expiring")).toEqual(["Expiring"]);
    expect(current("/stock/receiving")).toEqual(["Receiving"]);
    for (const path of ["/stock/purchase-orders", "/stock/purchase-orders/new", "/stock/purchase-orders/12", "/stock/suppliers"]) {
      expect(current(path)).toEqual(["Purchase orders"]);
    }
  });
});

// Plan PI15, B-W7: a variant has a row at each branch.
describe("a variant at a branch", () => {
  const at = (branchId?: number) => ({ id: 12, productName: "Tocino", variantLabel: "250 g", branchId }) as StockRowView;

  it("is named with the branch once there are two", () => {
    expect(stockTitle(at(4), [MAIN, CEBU])).toBe("Tocino · 250 g at Cebu");
    expect(stockTitle(at(3), [MAIN])).toBe("Tocino · 250 g");
    expect(stockTitle(at(), [])).toBe("Tocino · 250 g");
  });

  it("has the row its page shows", () => {
    const variants = [{ ...at(3), id: 11 }, at(3), at(4)];
    expect(variantRow({ variants }, 12, CEBU)).toBe(variants[2]);
    expect(variantRow({ variants }, 12, MAIN)).toBe(variants[1]);
    expect(variantRow({ variants }, 12, CLOSED)).toBeUndefined();
    expect(variantRow({ variants }, 13, MAIN)).toBeUndefined();
  });

  it("has its only row while there is one branch, and with an API release before branches", () => {
    for (const only of [at(3), at()]) expect(variantRow({ variants: [only] }, 12, null)).toBe(only);
  });
});
