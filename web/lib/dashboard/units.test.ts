import { describe, expect, it } from "vitest";
import type { UnitView } from "../api-types";
import { ApiError } from "./api";
import { sortUnits, unitChoices, unitEdit, unitFailure, unitInput, validateUnitName } from "./units";

// Plan PI9, W1: the Units screen's name rule and requests, what a product's unit select offers,
// and what a refusal says.

const NAME_MESSAGE = "Use 1 to 20 characters.";

function form(fields: Record<string, string>): FormData {
  const data = new FormData();
  for (const [key, value] of Object.entries(fields)) data.set(key, value);
  return data;
}

const unit = (id: number, name: string, active = true, fractional = false): UnitView => ({ id, name, fractional, active });

describe("validateUnitName", () => {
  it("accepts 1 and 20 characters, after trimming", () => {
    for (const name of ["g", "x".repeat(20), `  ${"x".repeat(20)}  `, " Tray "]) expect(validateUnitName(name), name).toBeNull();
  });

  it("refuses empty, spaces only and 21 characters", () => {
    for (const name of ["", "   ", "x".repeat(21)]) expect(validateUnitName(name), name).toBe(NAME_MESSAGE);
  });
});

describe("unitInput", () => {
  it("gives the trimmed name, and whole numbers unless the box is ticked", () => {
    expect(unitInput(form({ name: " Tray " }))).toEqual({ ok: true, input: { name: "Tray", fractional: false } });
    expect(unitInput(form({ name: "g", fractional: "on" }))).toEqual({ ok: true, input: { name: "g", fractional: true } });
  });

  it("gives the name message for a missing, blank or long name", () => {
    for (const fields of [{}, { name: "  " }, { name: "x".repeat(21) }] as Record<string, string>[]) {
      expect(unitInput(form(fields))).toEqual({ ok: false, errors: { name: NAME_MESSAGE } });
    }
  });
});

describe("unitEdit", () => {
  it("renames without saying anything of active, so that a rename never restores", () => {
    expect(unitEdit({ name: "Tray" }, { name: " Crate " })).toEqual({ name: "Crate" });
  });

  it("retires and restores under the unit's own name", () => {
    expect(unitEdit({ name: "Tray" }, { active: false })).toEqual({ name: "Tray", active: false });
    expect(unitEdit({ name: "Tray" }, { active: true })).toEqual({ name: "Tray", active: true });
  });
});

describe("sortUnits", () => {
  it("puts the active ones first, each group by name in any case, and leaves its argument alone", () => {
    const units = [unit(1, "pc"), unit(2, "box", false), unit(3, "Tray"), unit(4, "Bag", false), unit(5, "kg")];
    const before = [...units];
    expect(sortUnits(units).map((u) => u.name)).toEqual(["kg", "pc", "Tray", "Bag", "box"]);
    expect(units).toEqual(before);
  });
});

describe("unitChoices", () => {
  const units = [unit(1, "pack"), unit(2, "Tray", false), unit(3, "Tray"), unit(4, "box", false)];

  it("offers the active units", () => {
    expect(unitChoices(units)).toEqual([
      { id: 1, label: "pack" },
      { id: 3, label: "Tray" },
    ]);
    expect(unitChoices(units, 3)).toEqual(unitChoices(units));
  });

  it("keeps the product's own unit when it is retired, told apart from an active one of its name", () => {
    expect(unitChoices(units, 2)).toEqual([
      { id: 1, label: "pack" },
      { id: 3, label: "Tray" },
      { id: 2, label: "Tray (retired)" },
    ]);
  });
});

describe("unitFailure", () => {
  const refused = (status: number, more: { detail?: string; errors?: Record<string, string> } = {}) => new ApiError({ status, ...more });

  it("tells the two conflicts apart: a name in use, and no room for another unit", () => {
    expect(unitFailure(refused(409, { detail: "A record with those details already exists" }))).toBe("Another active unit has that name.");
    expect(unitFailure(refused(409, { detail: "A business has at most 50 units" }))).toBe("A business has at most 50 units, retired ones included. Rename or restore one you have.");
  });

  it("passes on a field's message and says when the unit is gone", () => {
    expect(unitFailure(refused(422, { errors: { name: "must not be blank" } }))).toBe("must not be blank");
    expect(unitFailure(refused(404))).toBe("This unit no longer exists.");
  });

  it("says who may on a 403, nothing on a 401, and try again for the rest", () => {
    expect(unitFailure(refused(403))).toBe("Only the owner can do this");
    expect(unitFailure(refused(401))).toBeNull();
    expect(unitFailure(refused(500))).toBe("Could not save, try again");
    expect(unitFailure(new TypeError("Failed to fetch"))).toBe("Could not save, try again");
  });
});
