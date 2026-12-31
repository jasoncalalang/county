import { describe, expect, it } from "vitest";
import { ApiError } from "./api";
import { CEBU, CLOSED, MAIN } from "./branches.fixtures";
import { addResellerFailure, readResellerForm, resellerActionMessage } from "./reseller-form";

// The resellers page's add form: what the owner typed into a request, the messages under the
// fields, and what a refusal from the API says. These pin what the page did before it moved.

function form(fields: { name?: string; mobile?: string; branchId?: string }): FormData {
  const data = new FormData();
  for (const [key, value] of Object.entries(fields)) data.set(key, value as string);
  return data;
}

describe("readResellerForm", () => {
  it("builds a request from the trimmed name and mobile number", () => {
    expect(readResellerForm(form({ name: "  Mila Santos ", mobile: " 0917 123 4567 " }))).toEqual({
      ok: true,
      input: { name: "Mila Santos", mobile: "0917 123 4567" },
    });
  });

  it("accepts a name of exactly 80 characters", () => {
    const name = "a".repeat(80);
    expect(readResellerForm(form({ name, mobile: "09171234567" }))).toEqual({ ok: true, input: { name, mobile: "09171234567" } });
  });

  it("asks for a name when it is missing or blank", () => {
    for (const fields of [{ name: "", mobile: "09171234567" }, { name: "   ", mobile: "09171234567" }, { mobile: "09171234567" }]) {
      expect(readResellerForm(form(fields))).toEqual({ ok: false, errors: { name: "Enter a name." } });
    }
  });

  it("asks for 80 characters or fewer when the name is longer", () => {
    expect(readResellerForm(form({ name: "a".repeat(81), mobile: "09171234567" }))).toEqual({
      ok: false,
      errors: { name: "Use 80 characters or fewer." },
    });
  });

  it("asks for a mobile number when it is missing or blank", () => {
    for (const fields of [{ name: "Mila", mobile: "" }, { name: "Mila", mobile: "   " }, { name: "Mila" }]) {
      expect(readResellerForm(form(fields))).toEqual({ ok: false, errors: { mobile: "Enter a Philippine mobile number" } });
    }
  });

  it("reports the name and the mobile number together", () => {
    expect(readResellerForm(form({ name: "", mobile: "" }))).toEqual({
      ok: false,
      errors: { name: "Enter a name.", mobile: "Enter a Philippine mobile number" },
    });
  });

  // Today's behaviour, pinned: the page only checks that a number was typed; the API says
  // whether it is a Philippine mobile number.
  it("leaves the shape of the mobile number to the API", () => {
    expect(readResellerForm(form({ name: "Mila", mobile: "not a number" }))).toEqual({
      ok: true,
      input: { name: "Mila", mobile: "not a number" },
    });
  });
});

// Plan PI15, B-W3
describe("the branch of a new reseller", () => {
  const rosa = { name: "Aling Rosa", mobile: "09171234567" };

  it("is the one there is", () => {
    expect(readResellerForm(form(rosa), [MAIN])).toEqual({ ok: true, input: { ...rosa, branchId: 3 } });
  });

  it("is chosen once there are two", () => {
    const branches = [MAIN, CEBU, CLOSED];
    expect(readResellerForm(form({ ...rosa, branchId: "4" }), branches)).toEqual({ ok: true, input: { ...rosa, branchId: 4 } });
    expect(readResellerForm(form({ ...rosa, branchId: "" }), branches)).toEqual({ ok: false, errors: { branchId: "Choose a branch." } });
    expect(readResellerForm(form({ branchId: "5" }), branches)).toMatchObject({ ok: false, errors: { name: "Enter a name.", branchId: "Choose a branch." } });
  });

  it("is refused under its own field", () => {
    expect(addResellerFailure(new ApiError({ status: 422, errors: { branchId: "This branch is closed" } }))).toEqual({ branchId: "This branch is closed" });
  });
});

describe("addResellerFailure", () => {
  it("puts the API's messages under their fields, and a body message in the form", () => {
    const error = new ApiError({ status: 422, errors: { name: "Too long", mobile: "Enter a Philippine mobile number", body: "Malformed" } });
    expect(addResellerFailure(error)).toEqual({ name: "Too long", mobile: "Enter a Philippine mobile number", form: "Malformed" });
  });

  it("names only the field the API named", () => {
    expect(addResellerFailure(new ApiError({ status: 422, errors: { mobile: "Not a mobile number" } }))).toEqual({
      mobile: "Not a mobile number",
    });
  });

  it("says the number is taken on a 409 with no field", () => {
    expect(addResellerFailure(new ApiError({ status: 409 }))).toEqual({ mobile: "Another reseller already has this number." });
  });

  it("reads field messages before a 409", () => {
    expect(addResellerFailure(new ApiError({ status: 409, errors: { name: "Taken" } }))).toEqual({ name: "Taken" });
  });

  it("asks to try again for anything else", () => {
    expect(addResellerFailure(new ApiError({ status: 500 }))).toEqual({ form: "Could not save, try again" });
    expect(addResellerFailure(new ApiError({ status: 401 }))).toEqual({ form: "Could not save, try again" });
    expect(addResellerFailure(new TypeError("fetch failed"))).toEqual({ form: "Could not save, try again" });
  });
});

describe("resellerActionMessage", () => {
  it("says who was blocked or unblocked", () => {
    expect(resellerActionMessage("block", { name: "Mila" })).toBe("Mila is blocked");
    expect(resellerActionMessage("unblock", { name: "Mila" })).toBe("Mila is unblocked");
  });
});
