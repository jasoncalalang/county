import { describe, expect, it } from "vitest";
import type { PriceTierView, ResellerView } from "../api-types";
import { ApiError } from "./api";
import { assignTierFailure, nothingToChoose, readTierChoice, tierAssignedMessage, tierChanged, tierChoices, tierLabel, withAssignedTier } from "./reseller-tier";

// Which price tier a reseller is on, and the choices the owner is offered when moving them.

const TRY_AGAIN = "Could not save, try again";

const tier = (id: number, name: string, active = true): PriceTierView => ({ id, name, active });
const TIERS = [tier(7, "Wholesale"), tier(8, "Suki"), tier(9, "Old prices", false)];
const refused = (status: number, errors?: Record<string, string>) => new ApiError({ status, errors });

describe("tierLabel", () => {
  it("reads Base prices for a reseller on no tier", () => {
    expect(tierLabel({ priceTierId: null }, TIERS)).toBe("Base prices");
  });

  it("reads the name of an active tier", () => {
    expect(tierLabel({ priceTierId: 8 }, TIERS)).toBe("Suki");
  });

  it("marks a retired tier, which the reseller keeps until moved", () => {
    expect(tierLabel({ priceTierId: 9 }, TIERS)).toBe("Old prices (retired)");
  });

  it("reads Price tier while the tiers are not loaded", () => {
    expect(tierLabel({ priceTierId: 8 }, null)).toBe("Price tier");
  });
});

describe("tierChoices", () => {
  it("offers base prices first, then the active tiers in the order given, and no retired tier", () => {
    expect(tierChoices({ priceTierId: null }, TIERS)).toEqual([
      { value: "", label: "Base prices", disabled: false },
      { value: "7", label: "Wholesale", disabled: false },
      { value: "8", label: "Suki", disabled: false },
    ]);
  });

  it("adds the reseller's own retired tier, disabled", () => {
    expect(tierChoices({ priceTierId: 9 }, TIERS)).toEqual([
      { value: "", label: "Base prices", disabled: false },
      { value: "7", label: "Wholesale", disabled: false },
      { value: "8", label: "Suki", disabled: false },
      { value: "9", label: "Old prices (retired)", disabled: true },
    ]);
  });

  it("offers only base prices when there is no tier", () => {
    expect(tierChoices({ priceTierId: null }, [])).toEqual([{ value: "", label: "Base prices", disabled: false }]);
  });
});

describe("readTierChoice", () => {
  it("reads the empty value as base prices", () => {
    expect(readTierChoice("", TIERS)).toEqual({ priceTierId: null });
  });

  it("reads the id of an active tier in the list", () => {
    expect(readTierChoice("7", TIERS)).toEqual({ priceTierId: 7 });
    expect(readTierChoice("8", TIERS)).toEqual({ priceTierId: 8 });
  });

  it.each(["9", "10", "abc", "1.5", "-1", "7 ", " 7", "07", "0", "7e0"])("is null for %j", (value) => {
    expect(readTierChoice(value, TIERS)).toBeNull();
  });

  it("is null for every id when no tiers are loaded", () => {
    expect(readTierChoice("7", [])).toBeNull();
  });
});

describe("tierChanged", () => {
  it("is false for the tier the reseller has, and for base prices when they have none", () => {
    expect(tierChanged({ priceTierId: 7 }, { priceTierId: 7 })).toBe(false);
    expect(tierChanged({ priceTierId: null }, { priceTierId: null })).toBe(false);
  });

  it("is true otherwise", () => {
    expect(tierChanged({ priceTierId: 7 }, { priceTierId: 8 })).toBe(true);
    expect(tierChanged({ priceTierId: 7 }, { priceTierId: null })).toBe(true);
    expect(tierChanged({ priceTierId: null }, { priceTierId: 7 })).toBe(true);
  });
});

describe("assignTierFailure", () => {
  it("puts the API's priceTierId message on the select for a 422", () => {
    expect(assignTierFailure(refused(422, { priceTierId: "Price tier is not active" }))).toEqual({ field: "Price tier is not active" });
  });

  it("toasts that the reseller or tier is gone for a 404", () => {
    expect(assignTierFailure(refused(404))).toEqual({ toast: "This reseller or price tier no longer exists." });
  });

  it("says nothing for a 401", () => {
    expect(assignTierFailure(refused(401))).toEqual({});
  });

  it("toasts to try again for anything else", () => {
    expect(assignTierFailure(refused(500))).toEqual({ toast: TRY_AGAIN });
    expect(assignTierFailure(new TypeError("fetch failed"))).toEqual({ toast: TRY_AGAIN });
  });
});

describe("tierAssignedMessage", () => {
  it("names the tier, or base prices", () => {
    expect(tierAssignedMessage({ name: "Aling Rosa" }, "Wholesale")).toBe("Aling Rosa now pays Wholesale prices");
    expect(tierAssignedMessage({ name: "Aling Rosa" }, null)).toBe("Aling Rosa now pays base prices");
  });
});

describe("nothingToChoose", () => {
  it("says there are no price tiers when the business has none", () => {
    expect(nothingToChoose({ priceTierId: null }, [])).toBe("No price tiers yet.");
  });

  it("says there are no active price tiers when every tier is retired", () => {
    expect(nothingToChoose({ priceTierId: null }, [tier(9, "Old prices", false)])).toBe("No active price tiers.");
  });

  it("is null when an active tier can be chosen", () => {
    expect(nothingToChoose({ priceTierId: null }, TIERS)).toBeNull();
    expect(nothingToChoose({ priceTierId: 7 }, [tier(7, "Wholesale")])).toBeNull();
  });

  it("is null for a reseller on a retired tier, who can still be moved to base prices", () => {
    expect(nothingToChoose({ priceTierId: 9 }, [tier(9, "Old prices", false)])).toBeNull();
  });
});

describe("withAssignedTier", () => {
  const rosa: ResellerView = {
    id: 3,
    name: "Aling Rosa",
    mobile: "+639171234567",
    status: "active",
    token: "fake-token",
    orderLink: "https://orders.example.test/3",
    linkExpiresAt: "2027-06-01T00:00:00Z",
    lastOrderAt: "2026-11-30T02:00:00Z",
    priceTierId: null,
  };

  // The API answers a tier change with lastOrderAt: null, whatever the reseller has ordered.
  const answer = { ...rosa, status: "invited" as const, lastOrderAt: null, priceTierId: 7 };

  it("takes the tier from the answer and keeps everything else the list had", () => {
    expect(withAssignedTier(rosa, answer)).toEqual({ ...rosa, priceTierId: 7 });
  });

  it("takes a cleared tier too, and returns a new reseller", () => {
    const onTier = { ...rosa, priceTierId: 7 };
    const cleared = withAssignedTier(onTier, { priceTierId: null });
    expect(cleared).toEqual({ ...rosa, priceTierId: null });
    expect(cleared).not.toBe(onTier);
    expect(onTier.priceTierId).toBe(7);
  });
});
