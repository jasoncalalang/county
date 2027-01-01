import { describe, expect, it, test } from "vitest";
import { pageTitle } from "./page-title";

const NAME = "Nena's Longganisa";

describe("pageTitle", () => {
  test.each([
    ["/orders", "Orders"],
    ["/quotes", "Quotes"],
    ["/discrepancies", "Delivery reports"],
    ["/production-run", "Production run"],
    ["/resellers", "Resellers"],
    ["/products", "Products"],
    ["/stock", "Stock"],
    ["/settings", "Settings"],
    ["/staff", "Staff"],
    ["/audit-log", "Audit log"],
    ["/reports", "Reports"],
    ["/price-tiers", "Price tiers"],
    ["/import", "Import"],
  ])("names the screen of %s and the business, and so for a page under it", (path, label) => {
    expect(pageTitle(path, NAME)).toBe(`${label}, ${NAME}`);
    expect(pageTitle(`${path}/12/more`, NAME)).toBe(`${label}, ${NAME}`);
  });

  it("is county's on a path that is no screen of the dashboard", () => {
    for (const path of ["/", "/setup", "/ordersheet", "/nothing/orders"]) expect(pageTitle(path, NAME), path).toBe("county");
  });

  it("is county's until the business is known", () => {
    expect(pageTitle("/orders", null)).toBe("county");
  });

  it("has the business's name as it is, markup too", () => {
    expect(pageTitle("/orders", "<img src=x onerror=alert(1)>")).toBe("Orders, <img src=x onerror=alert(1)>");
  });

  it("has nothing else of the address: no id, no token, no query", () => {
    expect(pageTitle("/orders/4711", NAME)).toBe(`Orders, ${NAME}`);
    expect(pageTitle("/stock/lots/4711", NAME)).toBe(`Stock, ${NAME}`);
    expect(pageTitle("/order/AbCdEfGhIjKlMnOpQrStUv", NAME)).toBe("county");
    expect(pageTitle("/orders?date=2099-06-13", NAME)).not.toContain("2099");
  });
});
