import { describe, expect, it } from "vitest";
import { navCount } from "./nav-counts";

describe("navCount", () => {
  it("counts the orders to confirm beside Orders", () => {
    expect(navCount("/orders", { placed: 3, unread: 5 })).toEqual({ shown: "3", spoken: "Orders, 3 to confirm" });
    expect(navCount("/orders", { placed: 0, unread: 5 })).toBeNull();
  });

  it("counts what is unread beside Notifications, and says the link's name first", () => {
    expect(navCount("/notifications", { placed: 3, unread: 1 })).toEqual({ shown: "1", spoken: "Notifications, 1 unread" });
    expect(navCount("/notifications", { placed: 0, unread: 99 })).toEqual({ shown: "99", spoken: "Notifications, 99 unread" });
  });

  it("says of 100, which is the most the API counts, that there are more than 99", () => {
    expect(navCount("/notifications", { placed: 0, unread: 100 })).toEqual({ shown: "99+", spoken: "Notifications, more than 99 unread" });
  });

  it("has nothing for what is all read, for a count that could not be read, and for any other link", () => {
    expect(navCount("/notifications", { placed: 3, unread: 0 })).toBeNull();
    expect(navCount("/notifications", { placed: 3, unread: null })).toBeNull();
    expect(navCount("/quotes", { placed: 3, unread: 5 })).toBeNull();
  });
});
