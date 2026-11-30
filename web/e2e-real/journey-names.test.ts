import { describe, expect, it } from "vitest";
import { ORDER_LINK, journeyFolder, shotFile } from "./journey-names";

describe("shotFile", () => {
  it("numbers and slugs a title", () => {
    expect(shotFile(3, "Add three products")).toBe("03-add-three-products.png");
    expect(shotFile(12, "Was order #1 paid? Yes")).toBe("12-was-order-1-paid-yes.png");
  });

  it("cannot name a file outside the folder", () => {
    const name = shotFile(1, "../../etc/passwd");
    expect(name).toBe("01-etc-passwd.png");
    expect(name).not.toMatch(/[/\\]|\.\./);
  });

  it("cuts the slug to 60 characters", () => {
    const name = shotFile(1, "a".repeat(200));
    expect(name).toBe(`01-${"a".repeat(60)}.png`);
  });

  it("refuses a title with no letters or digits and an index below 1", () => {
    expect(() => shotFile(1, "???")).toThrow(/no letters or digits/);
    expect(() => shotFile(0, "x")).toThrow(/at least 1/);
  });
});

describe("ORDER_LINK", () => {
  const token = "AbC123_-AbC123_-AbC123";

  it("matches an order link and a quote link", () => {
    expect(token).toHaveLength(22);
    expect(`http://127.0.0.1:3200/order/${token}`).toMatch(ORDER_LINK);
    expect(`http://127.0.0.1:3200/order/${token}/quotes/7`).toMatch(ORDER_LINK);
  });

  it("does not match text that is not a link", () => {
    expect(`/order/${token}`).toMatch(ORDER_LINK);
    expect("Order #1").not.toMatch(ORDER_LINK);
    expect("/orders/12").not.toMatch(ORDER_LINK);
    expect("/order/short").not.toMatch(ORDER_LINK);
  });
});

describe("journeyFolder", () => {
  it("keeps a name of lowercase letters, digits and inner hyphens", () => {
    expect(journeyFolder("owner")).toBe("owner");
    expect(journeyFolder("owner-phone")).toBe("owner-phone");
  });

  it("refuses a name that could empty another folder", () => {
    for (const name of ["", ".", "..", "../web", "owner/..", "Owner", "-owner", "owner-"]) {
      expect(() => journeyFolder(name), name).toThrow(/journey name/);
    }
  });
});
