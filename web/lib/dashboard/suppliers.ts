import type { SupplierEditInput, SupplierInput, SupplierView } from "../api-types";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";
import { INVITE_ADDRESS_MESSAGE, isAddress } from "./staff";
import { field } from "./stock-forms";

// The Suppliers screen (plan PI14): what its form reads and sends, and what a refusal says.

type Field = keyof SupplierInput;

/** Messages by the field they are under, and `form` for the rest. */
export type SupplierErrors = Partial<Record<Field | "form", string>>;

const MOST: Partial<Record<Field, number>> = { name: 80, contactName: 80, address: 200, note: 200 };
const FIELDS: Field[] = ["name", "contactName", "mobile", "email", "address", "note"];

/** A Philippine mobile number, with or without its country code; the API stores one form of it. */
const isMobile = (text: string): boolean => /^(0|\+?63)?9\d{9}$/.test(text.replace(/[ -]/g, ""));
/** The API's refusal of one past the most a business has; its other conflict is the name. */
const FULL = "A business has at most 200 suppliers";

/** What is wrong with what was typed, or undefined. No message repeats it. */
function wrong(name: Field, typed: string | undefined): string | undefined {
  if (!typed) return name === "name" ? "Enter a name." : undefined;
  const most = MOST[name];
  if (most && typed.length > most) return `Use ${most} characters or fewer.`;
  if (name === "mobile" && !isMobile(typed)) return "Enter a Philippine mobile number";
  if (name === "email" && !isAddress(typed)) return INVITE_ADDRESS_MESSAGE;
  return undefined;
}

/** Reads the form of a supplier into a request, or the messages for the fields that do not check. */
export function readSupplier(data: FormData): { ok: true; input: SupplierInput } | { ok: false; errors: SupplierErrors } {
  const input: SupplierInput = { name: field(data, "name") };
  const errors: SupplierErrors = {};
  for (const name of FIELDS) {
    const typed = field(data, name);
    if (typed) input[name] = typed;
    const message = wrong(name, typed);
    if (message) errors[name] = message;
  }
  return Object.keys(errors).length ? { ok: false, errors } : { ok: true, input };
}

/** The body that keeps all of a supplier and retires or restores it. */
export function supplierEdit({ name, contactName, mobile, email, address, note }: SupplierView, active: boolean): SupplierEditInput {
  return {
    name,
    contactName: contactName || undefined,
    mobile: mobile ?? undefined,
    email: email ?? undefined,
    address: address || undefined,
    note: note || undefined,
    active,
  };
}

/** Those in use first, each group by name. The API lists them by name alone. */
export function sortSuppliers(suppliers: SupplierView[]): SupplierView[] {
  return [...suppliers].sort((a, b) => Number(b.active) - Number(a.active) || a.name.localeCompare(b.name, "en", { sensitivity: "base" }) || a.id - b.id);
}

/** What a refused save says, by its field; nothing for a 401, already on its way to sign-in. */
export function supplierFailure(error: unknown): SupplierErrors {
  if (hasStatus(error, 409)) {
    return error.message === FULL ? { form: `${FULL}, retired ones included. Rename or restore one you have.` } : { name: error.message };
  }
  if (hasStatus(error, 404)) return { form: "This supplier no longer exists." };
  const fields = fieldErrors(error);
  if (!fields) {
    const form = unexpectedFailure(error);
    return form ? { form } : {};
  }
  const errors: SupplierErrors = {};
  for (const [name, message] of Object.entries(fields)) {
    if ((FIELDS as string[]).includes(name)) errors[name as Field] = message;
    else errors.form ??= message;
  }
  return errors;
}
