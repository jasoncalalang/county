import { describe, expect, it } from "vitest";
import type { BusinessView } from "../api-types";
import { isOwner, navFor, navGroups, roleOf } from "./roles";

const tenant: BusinessView = {
  id: 7,
  name: "Nena's",
  cutoff: "16:00",
  deliveryDays: [1, 2, 3],
  orderWindowStart: null,
  orderWindowEnd: null,
  restrictedDays: [],
};

const OWNER_ONLY = ["/price-tiers", "/settings", "/staff", "/audit-log", "/reports"];

describe("roleOf", () => {
  it("is the role the API named", () => {
    expect(roleOf({ tenant, role: "owner" })).toBe("owner");
    expect(roleOf({ tenant, role: "staff" })).toBe("staff");
  });

  it("is owner for a business with no role: an older API serves only owners", () => {
    expect(roleOf({ tenant })).toBe("owner");
    expect(roleOf({ tenant, role: null })).toBe("owner");
  });

  it("is null with no business, whatever else is there", () => {
    expect(roleOf({ tenant: null, role: null })).toBeNull();
    expect(roleOf({ tenant: null })).toBeNull();
    expect(roleOf({ tenant: null, role: "owner" })).toBeNull();
  });
});

describe("isOwner", () => {
  it("is true for the owner only", () => {
    expect(isOwner("owner")).toBe(true);
    expect(isOwner("staff")).toBe(false);
    expect(isOwner(null)).toBe(false);
  });
});

describe("navFor", () => {
  const hrefs = (me: Parameters<typeof navFor>[0]) => navFor(me).map((item) => item.href);

  it("gives an owner every link, in the dashboard's order", () => {
    expect(hrefs({ tenant, role: "owner" })).toEqual([
      "/orders",
      "/notifications",
      "/quotes",
      "/discrepancies",
      "/production-run",
      "/resellers",
      "/products",
      "/stock",
      "/settings",
      "/staff",
      "/audit-log",
      "/reports",
    ]);
  });

  it("gives staff the daily links, Stock among them", () => {
    const staff = hrefs({ tenant, role: "staff" });
    expect(staff).toEqual(["/orders", "/notifications", "/quotes", "/discrepancies", "/production-run", "/resellers", "/products", "/stock"]);
    for (const href of OWNER_ONLY) expect(staff).not.toContain(href);
  });

  it("gives an owner of an API with no roles every link but Staff, Audit log and Reports: it has none of them", () => {
    expect(hrefs({ tenant })).toEqual(
      hrefs({ tenant, role: "owner" }).filter((href) => href !== "/staff" && href !== "/audit-log" && href !== "/reports"),
    );
    expect(hrefs({ tenant, role: null })).not.toContain("/staff");
  });

  // Plan PI19, D-W2: second, because on a phone only the first few links are in view.
  it("has Notifications second, for the owner, for staff and for an API that names no role", () => {
    for (const role of ["owner", "staff", null, undefined] as const) expect(hrefs({ tenant, role })[1]).toBe("/notifications");
  });

  it("shows Staff only when the API said the caller is the owner", () => {
    expect(hrefs({ tenant, role: "owner" })).toContain("/staff");
    expect(hrefs({ tenant, role: "staff" })).not.toContain("/staff");
    expect(hrefs({ tenant })).not.toContain("/staff");
    expect(hrefs({ tenant: null, role: "owner" })).not.toContain("/staff");
  });

  it("shows Audit log only when the API said the caller is the owner", () => {
    expect(hrefs({ tenant, role: "owner" })).toContain("/audit-log");
    expect(hrefs({ tenant, role: "staff" })).not.toContain("/audit-log");
    expect(hrefs({ tenant })).not.toContain("/audit-log");
    expect(hrefs({ tenant, role: null })).not.toContain("/audit-log");
    expect(hrefs({ tenant: null, role: "owner" })).not.toContain("/audit-log");
  });

  it("shows Reports only when the API said the caller is the owner", () => {
    expect(hrefs({ tenant, role: "owner" })).toContain("/reports");
    expect(hrefs({ tenant, role: "staff" })).not.toContain("/reports");
    expect(hrefs({ tenant })).not.toContain("/reports");
    expect(hrefs({ tenant, role: null })).not.toContain("/reports");
    expect(hrefs({ tenant: null, role: "owner" })).not.toContain("/reports");
  });

  it("shows nothing owner-only to a caller with no business", () => {
    for (const href of OWNER_ONLY) expect(hrefs({ tenant: null })).not.toContain(href);
  });

  it("leaves Price tiers out of the bar: an owner opens it from Products", () => {
    expect(hrefs({ tenant, role: "owner" })).not.toContain("/price-tiers");
  });

  it("names each link", () => {
    const labels = Object.fromEntries(navFor({ tenant, role: "owner" }).map((item) => [item.href, item.label]));
    expect(labels["/stock"]).toBe("Stock");
    expect(labels["/notifications"]).toBe("Notifications");
    expect(labels["/settings"]).toBe("Settings");
    expect(labels["/staff"]).toBe("Staff");
    expect(labels["/audit-log"]).toBe("Audit log");
    expect(labels["/reports"]).toBe("Reports");
    expect(labels["/discrepancies"]).toBe("Delivery reports");
  });
});

describe("navGroups", () => {
  const groups = (me: Parameters<typeof navGroups>[0]) => navGroups(me).map((group) => group.map((item) => item.label));
  const WORK = ["Orders", "Notifications", "Quotes", "Delivery reports", "Production run", "Resellers", "Products", "Stock"];

  it("gives an owner the day's work, then what runs the business", () => {
    expect(groups({ tenant, role: "owner" })).toEqual([WORK, ["Settings", "Staff", "Audit log", "Reports"]]);
  });

  it("gives staff the day's work alone, and no empty group after it", () => {
    expect(groups({ tenant, role: "staff" })).toEqual([WORK]);
  });

  it("gives an owner of an API with no roles Settings alone in the second group", () => {
    expect(groups({ tenant })).toEqual([WORK, ["Settings"]]);
    expect(groups({ tenant, role: null })).toEqual([WORK, ["Settings"]]);
  });
});
