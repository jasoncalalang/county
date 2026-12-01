import { describe, expect, it } from "vitest";
import { ApiError } from "./api";
import {
  addTierFailure,
  readTierForm,
  renameBody,
  resellerCount,
  resellersOn,
  retireBody,
  retireQuestion,
  saveTierFailure,
  validateTierName,
} from "./price-tiers";

// The price tiers screen: the name rule, the add and rename requests, and what a refusal says.

const NAME_MESSAGE = "Use 1 to 80 characters.";
const TRY_AGAIN = "Could not save, try again";

function form(fields: Record<string, string>): FormData {
  const data = new FormData();
  for (const [key, value] of Object.entries(fields)) data.set(key, value);
  return data;
}

const refused = (status: number, errors?: Record<string, string>) => new ApiError({ status, errors });

describe("validateTierName", () => {
  it("accepts 1 and 80 characters, after trimming", () => {
    expect(validateTierName("W")).toBeNull();
    expect(validateTierName("x".repeat(80))).toBeNull();
    expect(validateTierName(`  ${"x".repeat(80)}  `)).toBeNull();
    expect(validateTierName("  Wholesale  ")).toBeNull();
  });

  it("refuses empty, spaces only and 81 characters", () => {
    expect(validateTierName("")).toBe(NAME_MESSAGE);
    expect(validateTierName("   ")).toBe(NAME_MESSAGE);
    expect(validateTierName("x".repeat(81))).toBe(NAME_MESSAGE);
  });
});

describe("readTierForm", () => {
  it("gives the trimmed name and no active", () => {
    const read = readTierForm(form({ name: "  Wholesale " }));
    expect(read).toEqual({ ok: true, input: { name: "Wholesale" } });
    expect(read.ok && "active" in read.input).toBe(false);
  });

  it("gives the name message for a missing, blank or long name", () => {
    expect(readTierForm(form({}))).toEqual({ ok: false, errors: { name: NAME_MESSAGE } });
    expect(readTierForm(form({ name: "   " }))).toEqual({ ok: false, errors: { name: NAME_MESSAGE } });
    expect(readTierForm(form({ name: "x".repeat(81) }))).toEqual({ ok: false, errors: { name: NAME_MESSAGE } });
  });
});

describe("renameBody", () => {
  it("gives the trimmed name and never carries active", () => {
    expect(renameBody("  Suki ")).toEqual({ name: "Suki" });
    expect("active" in renameBody("Suki")).toBe(false);
  });
});

describe("addTierFailure", () => {
  it("puts a 409 on the name field", () => {
    expect(addTierFailure(refused(409))).toEqual({ name: "An active price tier already has this name." });
  });

  it("puts the API's name message on the name field for a 422", () => {
    expect(addTierFailure(refused(422, { name: "must not be blank" }))).toEqual({ name: "must not be blank" });
  });

  it("puts a 422 about the body on the form", () => {
    expect(addTierFailure(refused(422, { body: "Send a name" }))).toEqual({ form: "Send a name" });
  });

  it("puts anything else on the form", () => {
    expect(addTierFailure(refused(500))).toEqual({ form: TRY_AGAIN });
    expect(addTierFailure(new TypeError("fetch failed"))).toEqual({ form: TRY_AGAIN });
  });
});

describe("saveTierFailure", () => {
  it("says what each refusal means", () => {
    expect(saveTierFailure(refused(409))).toBe("Another active price tier has that name.");
    expect(saveTierFailure(refused(404))).toBe("This price tier no longer exists.");
    expect(saveTierFailure(refused(422, { name: "size must be between 0 and 80" }))).toBe("size must be between 0 and 80");
  });

  it("says nothing for a 401, which is already on its way to sign-in", () => {
    expect(saveTierFailure(refused(401))).toBeNull();
  });

  it("says to try again for anything else, a network error included", () => {
    expect(saveTierFailure(refused(500))).toBe(TRY_AGAIN);
    expect(saveTierFailure(new TypeError("fetch failed"))).toBe(TRY_AGAIN);
  });
});

describe("resellersOn", () => {
  it("counts only the resellers on that tier, and none for a null tier", () => {
    const resellers = [{ priceTierId: 7 }, { priceTierId: null }, { priceTierId: 7 }, { priceTierId: 8 }];
    expect(resellersOn(resellers, 7)).toBe(2);
    expect(resellersOn(resellers, 8)).toBe(1);
    expect(resellersOn(resellers, 9)).toBe(0);
    expect(resellersOn([{ priceTierId: null }], 7)).toBe(0);
    expect(resellersOn([], 7)).toBe(0);
  });
});

describe("resellerCount", () => {
  it("reads none, one and many", () => {
    expect(resellerCount(0)).toBe("No resellers");
    expect(resellerCount(1)).toBe("1 reseller");
    expect(resellerCount(3)).toBe("3 resellers");
  });
});

describe("retireBody", () => {
  it("carries the tier's own name and active: false, and nothing else", () => {
    const body = retireBody({ id: 7, name: "Wholesale", active: true });
    expect(body).toEqual({ name: "Wholesale", active: false });
    expect(Object.keys(body).sort()).toEqual(["active", "name"]);
  });
});

describe("retireQuestion", () => {
  const LAST = "It can no longer be given to a reseller.";

  it("puts the tier's name in the title", () => {
    expect(retireQuestion({ name: "Wholesale" }, 0).title).toBe("Retire Wholesale?");
  });

  it("says only what retiring does when no reseller is on the tier", () => {
    expect(retireQuestion({ name: "Wholesale" }, 0).body).toEqual([LAST]);
  });

  it("says first that one reseller keeps the tier's prices", () => {
    expect(retireQuestion({ name: "Wholesale" }, 1).body).toEqual(["1 reseller keeps its prices until you move them.", LAST]);
  });

  it("says first that several resellers keep the tier's prices", () => {
    expect(retireQuestion({ name: "Wholesale" }, 2).body).toEqual(["2 resellers keep its prices until you move them.", LAST]);
  });
});
