import { describe, expect, it } from "vitest";
import type { SupplierView } from "../api-types";
import { ApiError } from "./api";
import { readSupplier, sortSuppliers, supplierEdit, supplierFailure } from "./suppliers";

// Plan PI14, W1: the form of a supplier, its rules those of the API.

const form = (values: Record<string, string>) => {
  const data = new FormData();
  for (const [name, value] of Object.entries(values)) data.set(name, value);
  return data;
};
const supplier = (more: Partial<SupplierView> = {}): SupplierView => ({
  id: 3,
  name: "Acme",
  contactName: "Ana",
  mobile: "+639171234567",
  email: "ana@acme.ph",
  address: "12 Rizal St",
  note: "Closed on Sundays",
  active: true,
  ...more,
});
const errorsOf = (values: Record<string, string>) => {
  const read = readSupplier(form({ name: "Acme", ...values }));
  return read.ok ? null : read.errors;
};

describe("the form of a supplier", () => {
  it("reads every field, trimmed", () => {
    expect(
      readSupplier(
        form({ name: " Acme ", contactName: " Ana ", mobile: " 0917 123 4567 ", email: " ana@acme.ph ", address: " 12 Rizal St ", note: " Closed on Sundays " }),
      ),
    ).toEqual({
      ok: true,
      input: { name: "Acme", contactName: "Ana", mobile: "0917 123 4567", email: "ana@acme.ph", address: "12 Rizal St", note: "Closed on Sundays" },
    });
  });

  it("leaves out what was left empty, and never sends an empty text", () => {
    const read = readSupplier(form({ name: "Acme", contactName: "", mobile: " ", email: "", address: "", note: "  " }));
    expect(read).toEqual({ ok: true, input: { name: "Acme" } });
    expect(read.ok && Object.keys(read.input)).toEqual(["name"]);
  });

  it("needs a name of at most 80 characters", () => {
    expect(errorsOf({ name: "  " })).toEqual({ name: "Enter a name." });
    expect(errorsOf({ name: "A".repeat(81) })).toEqual({ name: "Use 80 characters or fewer." });
    expect(errorsOf({ name: "A".repeat(80) })).toBeNull();
  });

  it("bounds the contact, the address and the note", () => {
    expect(errorsOf({ contactName: "A".repeat(81), address: "A".repeat(201), note: "A".repeat(201) })).toEqual({
      contactName: "Use 80 characters or fewer.",
      address: "Use 200 characters or fewer.",
      note: "Use 200 characters or fewer.",
    });
    expect(errorsOf({ contactName: "A".repeat(80), address: "A".repeat(200), note: "A".repeat(200) })).toBeNull();
  });

  it.each(["0917 123 4567", "0917-123-4567", "9171234567", "639171234567", "+639171234567"])("takes the mobile number %s", (mobile) => {
    expect(errorsOf({ mobile })).toBeNull();
  });

  it.each(["12345", "(02) 8123 4567", "0817 123 4567", "+1 917 123 4567", "0917 123 456x"])("refuses the mobile number %s and does not repeat it", (mobile) => {
    expect(errorsOf({ mobile })).toEqual({ mobile: "Enter a Philippine mobile number" });
  });

  it.each(["ana", "ana@acme", "ana acme@acme.ph", "ana@@acme.ph", `${"a".repeat(65)}@acme.ph`, `ana@${"a.".repeat(130)}ph`])(
    "refuses the address %s and does not repeat it",
    (email) => {
      expect(errorsOf({ email })).toEqual({ email: "Enter an email address such as maria@gmail.com" });
    },
  );
});

describe("retiring and restoring a supplier", () => {
  it("sends all of it again, since what is left out is cleared", () => {
    expect(supplierEdit(supplier(), false)).toEqual({
      name: "Acme",
      contactName: "Ana",
      mobile: "+639171234567",
      email: "ana@acme.ph",
      address: "12 Rizal St",
      note: "Closed on Sundays",
      active: false,
    });
  });

  it("leaves out what the supplier has none of", () => {
    const bare = supplier({ contactName: "", mobile: null, email: null, address: "", note: "", active: false });
    expect(JSON.parse(JSON.stringify(supplierEdit(bare, true)))).toEqual({ name: "Acme", active: true });
  });
});

it("lists those in use first, each group by name", () => {
  const names = sortSuppliers([
    supplier({ id: 1, name: "bayan" }),
    supplier({ id: 2, name: "Acme", active: false }),
    supplier({ id: 3, name: "Zamora" }),
    supplier({ id: 4, name: "Acme" }),
  ]).map(({ id }) => id);
  expect(names).toEqual([4, 1, 3, 2]);
});

describe("what a refused save says", () => {
  const failure = (status: number, detail?: string, errors?: Record<string, string>) => supplierFailure(new ApiError({ status, detail, errors }));

  it("puts the API's messages under their fields, and any other on the form", () => {
    expect(failure(422, "Check the submitted fields", { mobile: "Enter a Philippine mobile number", email: "Enter an email address", body: "Unknown" })).toEqual({
      mobile: "Enter a Philippine mobile number",
      email: "Enter an email address",
      form: "Unknown",
    });
  });

  it("says why a conflict was one: the name, or the most a business has", () => {
    expect(failure(409, "An active supplier already has this name")).toEqual({ name: "An active supplier already has this name" });
    expect(failure(409, "A business has at most 200 suppliers")).toEqual({
      form: "A business has at most 200 suppliers, retired ones included. Rename or restore one you have.",
    });
  });

  it("says that it is gone, that only the owner may, or to try again; nothing for a sign-in", () => {
    expect(failure(404, "Not found")).toEqual({ form: "This supplier no longer exists." });
    expect(failure(403)).toEqual({ form: "Only the owner can do this" });
    expect(failure(502)).toEqual({ form: "Could not save, try again" });
    expect(supplierFailure(new TypeError("Failed to fetch"))).toEqual({ form: "Could not save, try again" });
    expect(failure(401)).toEqual({});
  });
});
