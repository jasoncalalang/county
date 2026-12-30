import type { SupplierEditInput, SupplierInput, SupplierView } from "../api-types";

// The Suppliers screen (plan PI14): what its form reads and sends, and what a refusal says.

/** Messages by the field they are under, and `form` for the rest. */
export type SupplierErrors = Partial<Record<"name" | "contactName" | "mobile" | "email" | "address" | "note" | "form", string>>;

/** Reads the form of a supplier into a request, or the messages for the fields that do not check. */
export function readSupplier(data: FormData): { ok: true; input: SupplierInput } | { ok: false; errors: SupplierErrors } {
  void data;
  return { ok: false, errors: {} };
}

/** The body that keeps all of a supplier and retires or restores it. */
export function supplierEdit(supplier: SupplierView, active: boolean): SupplierEditInput {
  void active;
  return { name: supplier.name };
}

/** Those in use first, each group by name, as the API lists them. */
export function sortSuppliers(suppliers: SupplierView[]): SupplierView[] {
  return suppliers;
}

/** What a refused save says, by its field. */
export function supplierFailure(error: unknown): SupplierErrors {
  void error;
  return {};
}
