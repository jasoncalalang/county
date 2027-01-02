import { describe, expect, it } from "vitest";
import type { AuditEntryView } from "../api-types";
import { AUDIT_AREAS, auditActor, auditArea, auditChangeLines, auditSentence } from "./audit";
import { CEBU, MAIN } from "./branches.fixtures";
import { listPath } from "./paging";

// The Audit log screen's words (plan PI6, W1 to W4): one sentence per action with the names it
// refers to, one line per changed field, who made it, and the area chips.

function entry(fields: Partial<AuditEntryView>): AuditEntryView {
  return {
    id: 1,
    at: "2026-12-23T08:00:00Z",
    action: "settings_changed",
    actorName: "Jason",
    actorRole: "owner",
    productName: null,
    tierName: null,
    resellerName: null,
    quoteNumber: null,
    staffName: null,
    unitName: null,
    invitationId: null,
    changes: [],
    ...fields,
  };
}

const named = { productName: "Tocino", tierName: "Gold", resellerName: "Aling Rosa", quoteNumber: 7, staffName: "Luz", unitName: "Tray" };

describe("auditSentence", () => {
  it.each([
    ["product_created", "Added product Tocino"],
    ["product_updated", "Changed product Tocino"],
    ["price_tier_created", "Added price tier Gold"],
    ["price_tier_updated", "Changed price tier Gold"],
    ["tier_price_set", "Set the price of product Tocino for price tier Gold"],
    ["tier_price_cleared", "Cleared the price of product Tocino for price tier Gold"],
    ["reseller_tier_changed", "Changed the price tier of reseller Aling Rosa"],
    ["reseller_created", "Added reseller Aling Rosa"],
    ["reseller_updated", "Changed reseller Aling Rosa"],
    ["reseller_blocked", "Blocked reseller Aling Rosa"],
    ["reseller_unblocked", "Unblocked reseller Aling Rosa"],
    ["reseller_link_reissued", "Reissued the order link of reseller Aling Rosa"],
    ["reseller_delivery_days_changed", "Changed the delivery days of reseller Aling Rosa"],
    ["settings_changed", "Changed the business settings"],
    ["order_window_changed", "Changed the ordering hours"],
    ["day_cutoffs_changed", "Changed the cut-off by day"],
    ["delivery_blackout_set", "Added a day without delivery"],
    ["delivery_blackout_removed", "Removed a day without delivery"],
    ["staff_invited", "Invited a staff member"],
    ["staff_invitation_cancelled", "Cancelled a staff invitation"],
    ["staff_joined", "Joined as staff"],
    ["staff_removed", "Removed staff member Luz"],
    ["quote_created", "Created quote #Q7"],
    ["quote_sent", "Sent quote #Q7"],
    ["quote_cancelled", "Cancelled quote #Q7"],
    ["unit_created", "Added the unit Tray"],
    ["unit_updated", "Changed the unit Tray"],
  ])("%s reads “%s”", (action, sentence) => {
    expect(auditSentence(entry({ action, ...named }))).toBe(sentence);
  });

  // Plan PI9, W13.
  it("names the unit of the product a change is about", () => {
    const about = (action: string, sellingUnitUnit: string | null) => auditSentence(entry({ action, ...named, productName: "Longganisa", sellingUnitUnit }));
    expect(about("selling_unit_created", "Case")).toBe("Added the unit Case to product Longganisa");
    expect(about("selling_unit_updated", "Case")).toBe("Changed the unit Case of product Longganisa");
    expect(about("tier_price_set", "Case")).toBe("Set the Case price of product Longganisa for price tier Gold");
    expect(about("tier_price_cleared", "Case")).toBe("Cleared the Case price of product Longganisa for price tier Gold");
    expect(about("tier_price_set", null)).toBe("Set the price of product Longganisa for price tier Gold");
    expect(about("tier_price_cleared", null)).toBe("Cleared the price of product Longganisa for price tier Gold");
    expect(about("selling_unit_created", null)).toBe("Added a unit to product Longganisa");
    expect(about("selling_unit_updated", null)).toBe("Changed a unit of product Longganisa");
  });

  // Plan PI10, W9.
  it("names the variant of the product a change is about", () => {
    const about = (action: string, variantLabel: string | null | undefined, fields: Partial<AuditEntryView> = {}) =>
      auditSentence(entry({ action, ...named, productName: "Longganisa", variantLabel, ...fields }));
    expect(about("variant_created", "500 g")).toBe("Added variant 500 g of product Longganisa");
    expect(about("variant_updated", "500 g")).toBe("Changed variant 500 g of product Longganisa");
    expect(about("variant_updated", "")).toBe("Changed the variant of product Longganisa");
    expect(about("variant_updated", null)).toBe("Changed a variant of product Longganisa");
    expect(about("variant_created", "500 g", { productName: null })).toBe("Added variant 500 g of a product");
  });

  it("names the product whose stock is tracked and the variant of a reorder point (plan PI11, W6)", () => {
    const about = (action: string, variantLabel: string | null) => auditSentence(entry({ action, ...named, productName: "Tocino", variantLabel }));
    expect(about("stock_tracking_started", null)).toBe("Started tracking the stock of product Tocino");
    expect(about("stock_tracking_stopped", null)).toBe("Stopped tracking the stock of product Tocino");
    expect(about("lot_tracking_started", null)).toBe("Started tracking the lots of product Tocino");
    expect(about("lot_tracking_stopped", null)).toBe("Stopped tracking the lots of product Tocino");
    expect(about("reorder_point_changed", "250 g")).toBe("Changed the reorder point of product Tocino · 250 g");
    expect(about("reorder_point_changed", "")).toBe("Changed the reorder point of product Tocino");
  });

  // Plan PI12, WB2
  it("says which variant a corrected lot is of, and which lot by its code and date before and after", () => {
    const changes = (code: [string, string], expiry: [string, string]) => [
      { field: "lot_code", from: code[0], to: code[1] },
      { field: "lot_expiry", from: expiry[0], to: expiry[1] },
    ];
    const corrected = entry({ action: "lot_corrected", ...named, productName: "Tocino", variantLabel: "250 g", changes: changes(["A1", "A1"], ["2028-02-14", "2027-02-14"]) });
    expect(auditSentence(corrected)).toBe("Corrected a lot of product Tocino · 250 g");
    expect(auditChangeLines(corrected)).toEqual(["Lot code: A1 → A1", "Expiry: 14 Feb 2028 → 14 Feb 2027"]);
    expect(auditChangeLines({ changes: changes(["", "A1"], ["2027-02-14", ""]) })).toEqual(["Lot code: no code → A1", "Expiry: 14 Feb 2027 → no date"]);
  });

  // Plan PI13, A37
  it("says whose recipe was saved or removed, and what it makes of it", () => {
    const saved = entry({
      action: "recipe_saved",
      ...named,
      productName: "Tocino",
      variantLabel: "250 g",
      changes: [
        { field: "recipe_yield", from: null, to: "48" },
        { field: "recipe_ingredients", from: null, to: null },
      ],
    });
    expect(auditSentence(saved)).toBe("Saved the recipe of product Tocino · 250 g");
    expect(auditChangeLines(saved)).toEqual(["A batch makes: none → 48", "Ingredients changed"]);
    expect(auditSentence({ ...saved, action: "recipe_removed", variantLabel: "" })).toBe("Removed the recipe of product Tocino");
  });

  // Plan PI14, W4
  it("names the supplier or the purchase order a change is about", () => {
    const about = (action: string, fields: Partial<AuditEntryView> = {}) => auditSentence(entry({ action, ...named, supplierName: null, purchaseOrderNumber: null, ...fields }));
    expect(about("supplier_created", { supplierName: "Acme" })).toBe("Added supplier Acme");
    expect(about("supplier_updated", { supplierName: "Acme" })).toBe("Changed supplier Acme");
    expect(about("purchase_order_created", { purchaseOrderNumber: 12 })).toBe("Created purchase order 12");
    expect(about("purchase_order_updated", { purchaseOrderNumber: 12 })).toBe("Changed purchase order 12");
    expect(about("purchase_order_ordered", { purchaseOrderNumber: 12 })).toBe("Ordered purchase order 12");
    expect(about("purchase_order_closed", { purchaseOrderNumber: 12 })).toBe("Closed purchase order 12");
    expect(about("purchase_order_cancelled", { purchaseOrderNumber: 12 })).toBe("Cancelled purchase order 12");
  });

  it("reads a supplier or a purchase order that is not named as its kind, also from an older API", () => {
    expect(auditSentence(entry({ action: "supplier_updated", supplierName: null }))).toBe("Changed a supplier");
    expect(auditSentence(entry({ action: "supplier_updated" }))).toBe("Changed a supplier");
    expect(auditSentence(entry({ action: "purchase_order_ordered", purchaseOrderNumber: null }))).toBe("Ordered a purchase order");
    expect(auditSentence(entry({ action: "purchase_order_ordered" }))).toBe("Ordered a purchase order");
  });

  // Plan PI17, C-W5
  it("says that an account for online payments was connected, replaced and disconnected, and its mode", () => {
    const online = (action: string, from: string | null, to: string | null) => entry({ action, changes: [{ field: "online_payments_mode", from, to }] });
    const made = online("online_payments_connected", null, "test");
    expect(auditSentence(made)).toBe("Connected online payments");
    expect(auditChangeLines(made)).toEqual(["Online payments: none → test mode"]);
    expect(auditChangeLines(online("online_payments_connected", "test", "live"))).toEqual(["Online payments: test mode → live mode"]);
    const ended = online("online_payments_disconnected", "live", null);
    expect(auditSentence(ended)).toBe("Disconnected online payments");
    expect(auditChangeLines(ended)).toEqual(["Online payments: live mode → none"]);
  });

  // Plan PI17: the entry holds the mode alone, and "test mode → test mode" reads as if nothing was changed.
  // It is another key, or the same one connected anew because what was stored could no longer be read.
  it("says that an account of the same mode was connected again", () => {
    const replaced = (mode: string) => auditChangeLines({ changes: [{ field: "online_payments_mode", from: mode, to: mode }] });
    expect(replaced("test")).toEqual(["Online payments: test mode, connected again"]);
    expect(replaced("live")).toEqual(["Online payments: live mode, connected again"]);
  });

  // Plan PI19: the owner's answer to who changed it, and when.
  it("says that an account for texts was connected and disconnected, and the sender name that changed with it", () => {
    const account = (action: string, from: string | null, to: string | null) => entry({ action, changes: [{ field: "sms_sender_name", from, to }] });
    const made = account("sms_connected", null, "ROSAS");
    expect(auditSentence(made)).toBe("Connected a Semaphore account for texts");
    expect(auditChangeLines(made)).toEqual(["Sender name: none → ROSAS"]);
    const ended = account("sms_disconnected", "ROSAS", null);
    expect(auditSentence(ended)).toBe("Disconnected the Semaphore account for texts");
    expect(auditChangeLines(ended)).toEqual(["Sender name: ROSAS → none"]);
  });

  it("says for which reseller texts were turned on and stopped", () => {
    expect(auditSentence(entry({ action: "reseller_sms_started", ...named }))).toBe("Turned on texts for reseller Aling Rosa");
    expect(auditSentence(entry({ action: "reseller_sms_stopped", ...named }))).toBe("Stopped texts for reseller Aling Rosa");
  });

  // Plan PI15, B-W4
  it("ends with the branch it is about, once the business has two", () => {
    const about = (action: string, fields: Partial<AuditEntryView>, branches = [MAIN, CEBU]) => auditSentence(entry({ action, ...named, variantLabel: "250 g", purchaseOrderNumber: 12, ...fields }), branches);
    expect(about("reorder_point_changed", { branchId: 4 })).toBe("Changed the reorder point of product Tocino · 250 g at Cebu");
    expect(about("lot_corrected", { branchId: 3 })).toBe("Corrected a lot of product Tocino · 250 g at Main");
    expect(about("purchase_order_ordered", { branchId: 4 })).toBe("Ordered purchase order 12 at Cebu");
    expect(about("day_cutoffs_changed", { branchId: 4 })).toBe("Changed the cut-off by day at Cebu");
    for (const none of [{}, { branchId: null }]) expect(about("settings_changed", none)).toBe("Changed the business settings");
    for (const action of ["reorder_point_changed", "lot_corrected", "purchase_order_ordered"]) {
      expect(about(action, { branchId: 3 }, [MAIN])).toBe(about(action, {}, [MAIN]));
      expect(about(action, { branchId: 3 }, [MAIN])).not.toContain("Main");
    }
  });

  it("says what was done to a branch, by its name now, and where a reseller was moved to", () => {
    const about = (action: string, branchId: number | null = 4) => auditSentence(entry({ action, ...named, branchId }), [MAIN, CEBU]);
    expect(about("branch_created")).toBe("Added branch Cebu");
    expect(about("branch_updated")).toBe("Changed branch Cebu");
    expect(about("branch_closed")).toBe("Closed branch Cebu");
    expect(about("branch_closed", null)).toBe("Closed a branch");
    expect(about("reseller_branch_changed")).toBe("Moved reseller Aling Rosa to another branch");
    expect(auditChangeLines({ changes: [{ field: "branch", from: "Main", to: "Cebu" }] })).toEqual(["Branch: Main → Cebu"]);
  });

  it("says a branch's name as it is written, whatever it looks like", () => {
    const name = "<img src=x onerror=alert(1)>";
    expect(auditSentence(entry({ action: "branch_closed", branchId: 4 }), [MAIN, { ...CEBU, name }])).toBe(`Closed branch ${name}`);
    expect(auditSentence(entry({ action: "day_cutoffs_changed", branchId: 4 }), [MAIN, { ...CEBU, name }])).toBe(`Changed the cut-off by day at ${name}`);
  });

  it("names the variant whose unit or price a change is about, when it has a label", () => {
    const about = (action: string, variantLabel: string | null) => auditSentence(entry({ action, ...named, productName: "Longganisa", sellingUnitUnit: "Case", variantLabel }));
    expect(about("selling_unit_created", "500 g")).toBe("Added the unit Case to product Longganisa · 500 g");
    expect(about("selling_unit_updated", "500 g")).toBe("Changed the unit Case of product Longganisa · 500 g");
    expect(about("tier_price_set", "500 g")).toBe("Set the Case price of product Longganisa · 500 g for price tier Gold");
    expect(about("tier_price_cleared", "500 g")).toBe("Cleared the Case price of product Longganisa · 500 g for price tier Gold");
    expect(about("selling_unit_updated", "")).toBe("Changed the unit Case of product Longganisa");
    expect(about("tier_price_set", null)).toBe("Set the Case price of product Longganisa for price tier Gold");
  });

  it("reads a name that is missing as its kind", () => {
    expect(auditSentence(entry({ action: "product_updated" }))).toBe("Changed a product");
    expect(auditSentence(entry({ action: "tier_price_set" }))).toBe("Set the price of a product for a price tier");
    expect(auditSentence(entry({ action: "price_tier_created" }))).toBe("Added a price tier");
    expect(auditSentence(entry({ action: "reseller_blocked" }))).toBe("Blocked a reseller");
    expect(auditSentence(entry({ action: "reseller_delivery_days_changed" }))).toBe("Changed the delivery days of a reseller");
    expect(auditSentence(entry({ action: "staff_removed" }))).toBe("Removed a staff member");
    expect(auditSentence(entry({ action: "quote_sent" }))).toBe("Sent a quote");
    expect(auditSentence(entry({ action: "unit_created" }))).toBe("Added a unit");
  });

  it("keeps a name as it is, markup and all: the page renders it as text", () => {
    expect(auditSentence(entry({ action: "product_created", productName: "<img src=x onerror=alert(1)>" }))).toBe(
      "Added product <img src=x onerror=alert(1)>",
    );
  });

  it("reads an action it does not know as a change", () => {
    expect(auditSentence(entry({ action: "price_list_imported", ...named }))).toBe("Made a change");
    expect(auditSentence(entry({ action: "" }))).toBe("Made a change");
    expect(auditSentence(entry({ action: "toString" }))).toBe("Made a change");
  });
});

describe("auditChangeLines", () => {
  const lines = (...changes: AuditEntryView["changes"]) => auditChangeLines({ changes });

  it("shows a price in pesos, and nothing as none", () => {
    expect(lines({ field: "price", from: "120.00", to: "130.50" })).toEqual(["Price: ₱120.00 → ₱130.50"]);
    expect(lines({ field: "price", from: null, to: "1234.50" })).toEqual(["Price: none → ₱1,234.50"]);
    expect(lines({ field: "price", from: "99.99", to: null })).toEqual(["Price: ₱99.99 → none"]);
  });

  // Plan PI10, W9: a variant without a label has an empty one.
  it("shows an empty label as none", () => {
    expect(lines({ field: "label", from: "", to: "500 g" }, { field: "label", from: null, to: "250 g" }, { field: "label", from: "500 g", to: "" })).toEqual([
      "Label: none → 500 g",
      "Label: none → 250 g",
      "Label: 500 g → none",
    ]);
  });

  it("shows a field with no value as changed", () => {
    expect(lines({ field: "reseller_name", from: null, to: null }, { field: "reseller_mobile", from: null, to: null })).toEqual([
      "Name changed",
      "Mobile number changed",
    ]);
  });

  it("says that a supplier's name or contact changed, and never to what (plan PI14, W4)", () => {
    expect(lines({ field: "supplier_name", from: null, to: null }, { field: "supplier_contact", from: null, to: null })).toEqual(["Name changed", "Contact changed"]);
  });

  it("names each field the API records and reads its value", () => {
    expect(
      lines(
        { field: "name", from: "Tocino", to: "Tocino Special" },
        { field: "unit", from: "pack", to: "kg" },
        { field: "active", from: "true", to: "false" },
        { field: "min_order_quantity", from: "0", to: "1.5" },
        { field: "price_tier", from: null, to: "Gold" },
        { field: "cutoff", from: "16:00", to: "09:30" },
        { field: "delivery_days", from: "1,2,3", to: "6,7" },
        { field: "order_window_start", from: null, to: "08:00" },
        { field: "order_window_end", from: "20:00", to: null },
        { field: "restricted_days", from: null, to: "7" },
      ),
    ).toEqual([
      "Name: Tocino → Tocino Special",
      "Unit: pack → kg",
      "Active: yes → no",
      "Minimum per delivery date: 0 → 1.5",
      "Price tier: none → Gold",
      "Cut-off time: 4:00 PM → 9:30 AM",
      "Delivery days: Mon, Tue, Wed → Sat, Sun",
      "Ordering opens at: none → 8:00 AM",
      "Ordering closes at: 8:00 PM → none",
      "Closed days: none → Sun",
    ]);
  });

  it("reads whether a unit takes fractions", () => {
    expect(lines({ field: "fractional", from: null, to: "true" }, { field: "fractional", from: null, to: "false" })).toEqual([
      "Takes fractions: none → yes",
      "Takes fractions: none → no",
    ]);
  });

  it("reads how many of the base unit a unit contains", () => {
    expect(lines({ field: "contains", from: null, to: "24" })).toEqual(["Contains: none → 24"]);
  });

  it("reads the delivery calendar's fields (plan PI7, W10)", () => {
    expect(
      lines(
        { field: "day_cutoffs", from: null, to: "5=12:00,6=12:00" },
        { field: "day_cutoffs", from: "6=09:30", to: null },
        { field: "blackout_date", from: null, to: "2026-11-17" },
        { field: "blackout_date", from: "2026-12-25", to: null },
        { field: "delivery_days", from: null, to: "2,5" },
      ),
    ).toEqual([
      "Cut-off by day: none → Fri 12:00 PM, Sat 12:00 PM",
      "Cut-off by day: Sat 9:30 AM → none",
      "Day without delivery: none → Tue, 17 Nov 2026",
      "Day without delivery: Fri, 25 Dec 2026 → none",
      "Delivery days: none → Tue, Fri",
    ]);
  });

  it("tells one year's day without delivery from the next year's (plan SF1, W1)", () => {
    expect(
      lines({ field: "blackout_date", from: null, to: "2026-12-25" }, { field: "blackout_date", from: null, to: "2027-12-25" }),
    ).toEqual(["Day without delivery: none → Fri, 25 Dec 2026", "Day without delivery: none → Sat, 25 Dec 2027"]);
  });

  it("reads a reorder point (plan PI11, W6)", () => {
    expect(
      lines({ field: "reorder_point", from: null, to: "12" }, { field: "reorder_point", from: "2.5", to: "0" }, { field: "reorder_point", from: "0", to: null }),
    ).toEqual(["Reorder point: none → 12", "Reorder point: 2.5 → 0", "Reorder point: 0 → none"]);
  });

  it("shows a field it does not know by its text", () => {
    expect(lines({ field: "colour", from: "red", to: "blue" }, { field: "constructor", from: null, to: "x" })).toEqual([
      "colour: red → blue",
      "constructor: none → x",
    ]);
  });

  it("has no line for an entry with no change", () => {
    expect(lines()).toEqual([]);
  });
});

describe("auditActor", () => {
  it("is the name with what the person is in the business, else what they are alone", () => {
    expect(auditActor({ actorName: "Luz Santos", actorRole: "staff" })).toBe("Luz Santos (staff)");
    expect(auditActor({ actorName: "Jason", actorRole: "owner" })).toBe("Jason (owner)");
    expect(auditActor({ actorName: null, actorRole: "owner" })).toBe("Owner");
    expect(auditActor({ actorName: null, actorRole: "staff" })).toBe("Staff");
    expect(auditActor({ actorName: "", actorRole: "staff" })).toBe("Staff");
  });

  // The name is the person's own, from their Google account, and is read when the log is: a staff
  // member can take the owner's name, or "Owner", for every entry they ever made. The role is
  // computed by the API and cannot be chosen, so it always shows.
  it("never reads a staff member as the owner, whatever name they take", () => {
    const owner = [auditActor({ actorName: "Jason", actorRole: "owner" }), auditActor({ actorName: null, actorRole: "owner" })];
    for (const actorName of ["Jason", "Owner", "Jason (owner)", "owner"]) {
      const staff = auditActor({ actorName, actorRole: "staff" });
      expect(staff).toBe(`${actorName} (staff)`);
      expect(owner).not.toContain(staff);
    }
  });

  // A name that ends in a right-to-left override reverses the role after it on screen: "Jason
  // (owner)" + U+202E with the role staff displays as "Jason (owner)(ffats)" (final review, pass 4).
  // The name loses every direction control, so the role always reads as the API computed it.
  it("keeps the role readable whatever direction controls the name holds", () => {
    const controls = ["\u061C", "\u200E", "\u200F", "\u202A", "\u202B", "\u202C", "\u202D", "\u202E", "\u2066", "\u2067", "\u2068", "\u2069"];
    for (const control of controls) {
      expect(auditActor({ actorName: `Jason (owner)${control}`, actorRole: "staff" })).toBe("Jason (owner) (staff)");
      expect(auditActor({ actorName: `${control}(renwo) nosaJ`, actorRole: "staff" })).toBe("(renwo) nosaJ (staff)");
      expect(auditActor({ actorName: `Luz${control} Santos`, actorRole: "owner" })).toBe("Luz Santos (owner)");
    }
    expect(auditActor({ actorName: controls.join(""), actorRole: "staff" })).toBe("Staff");
  });
});

describe("AUDIT_AREAS", () => {
  it("are All, then the six areas, in the screen's words", () => {
    expect(AUDIT_AREAS).toEqual([
      { area: null, label: "All" },
      { area: "catalog", label: "Products and prices" },
      { area: "resellers", label: "Resellers" },
      { area: "settings", label: "Settings" },
      { area: "staff", label: "Staff" },
      { area: "quotes", label: "Quotes" },
      { area: "purchasing", label: "Purchasing" },
    ]);
  });

  it("send no area for All and its own value for each other chip", () => {
    expect(AUDIT_AREAS.map(({ area }) => listPath("/audit-log", { area }))).toEqual([
      "/audit-log",
      "/audit-log?area=catalog",
      "/audit-log?area=resellers",
      "/audit-log?area=settings",
      "/audit-log?area=staff",
      "/audit-log?area=quotes",
      "/audit-log?area=purchasing",
    ]);
  });

  it("read the area the address asks for, and anything else as All", () => {
    for (const area of ["catalog", "resellers", "settings", "staff", "quotes", "purchasing"] as const) expect(auditArea(area)).toBe(area);
    for (const wanted of [null, "", "Catalog", "prices", "all", "constructor"]) expect(auditArea(wanted)).toBeNull();
  });
});
