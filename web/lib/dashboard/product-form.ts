import type { ProductInput, ProductView, Unit, UnitView } from "../api-types";
import { fieldErrors, hasStatus, TRY_AGAIN, unexpectedFailure } from "./errors";
import { parseQuantity } from "../quantity";
import { readPrice } from "./price";

export type ProductErrors = { name?: string; unit?: string; price?: string; minOrderQuantity?: string; form?: string };

const NAME_MESSAGE = "Use 1 to 80 characters.";
const PRICE_MESSAGE = "Enter a price above ₱0.00.";

export function validateProductName(value: string): string | null {
  const name = value.trim();
  return name && name.length <= 80 ? null : NAME_MESSAGE;
}

export function validateProductPrice(value: string): string | null {
  return readPrice(value) === null ? PRICE_MESSAGE : null;
}

/** Empty and 0 are no minimum; kg takes up to three decimals, the other units whole numbers. */
export function validateProductMinimum(value: string, unit: string | boolean): string | null {
  const read = parseQuantity(value, unit === "kg");
  return "error" in read ? read.error : null;
}

/** What the Products screen shows for a minimum: None, or the quantity with the product's unit. */
export function minimumLabel(product: Pick<ProductView, "minOrderQuantity" | "unit">): string {
  return product.minOrderQuantity > 0 ? `${product.minOrderQuantity} ${product.unit}` : "None";
}

/** Where an inline edit of the minimum starts: empty for none, else the number as text. */
export function minimumInitial(product: Pick<ProductView, "minOrderQuantity">): string {
  return product.minOrderQuantity ? String(product.minOrderQuantity) : "";
}

/** Reads the add-product form into a request, or the messages for the fields that do not check. */
export function readProductForm(data: FormData, units?: UnitView[]): { ok: true; input: ProductInput } | { ok: false; errors: ProductErrors } {
  void units;
  const name = String(data.get("name") ?? "").trim();
  const unit = String(data.get("unit")) as Unit;
  const price = readPrice(String(data.get("price") ?? ""));
  const minimum = parseQuantity(String(data.get("minOrderQuantity") ?? ""), unit === "kg");
  const errors: ProductErrors = {};
  const nameError = validateProductName(name);
  if (nameError) errors.name = nameError;
  if (price === null) errors.price = PRICE_MESSAGE;
  if ("error" in minimum) errors.minOrderQuantity = minimum.error;
  if (Object.keys(errors).length || price === null || "error" in minimum) return { ok: false, errors };
  return { ok: true, input: { name, unit, price, active: true, minOrderQuantity: minimum.quantity ?? 0 } };
}

type EditableField = "name" | "price" | "minimum";

/** What each inline edit changes. A price or minimum that does not read changes nothing. */
const CHANGES: Record<EditableField, (value: string, product: Pick<ProductView, "price" | "unit" | "fractional" | "minOrderQuantity">) => Partial<ProductInput>> = {
  name: (value) => ({ name: value.trim() }),
  price: (value, product) => ({ price: readPrice(value) ?? product.price }),
  minimum: (value, product) => {
    const minimum = parseQuantity(value, product.unit === "kg");
    return { minOrderQuantity: "error" in minimum ? product.minOrderQuantity : (minimum.quantity ?? 0) };
  },
};

/** What an inline edit of the name, price or minimum changes. */
export function productChange(
  field: EditableField,
  value: string,
  product: Pick<ProductView, "price" | "unit" | "fractional" | "minOrderQuantity">,
): Partial<ProductInput> {
  return CHANGES[field](value, product);
}

/** The whole product with the change on top: the API replaces the product, it does not patch it. */
export function productBody(product: ProductView, change: Partial<ProductInput>): ProductInput {
  return {
    name: product.name,
    unit: product.unit as Unit,
    price: product.price,
    active: product.active,
    minOrderQuantity: product.minOrderQuantity,
    ...change,
  };
}

/** The messages for a refused add-product request. */
export function addProductFailure(error: unknown): ProductErrors {
  if (hasStatus(error, 409)) return { name: "An active product already has this name." };
  const fields = fieldErrors(error);
  if (fields) return { name: fields.name ?? fields.unit, price: fields.price, minOrderQuantity: fields.minOrderQuantity, form: fields.body };
  return { form: TRY_AGAIN };
}

/** The toast for a refused save, or null when there is nothing to say (a 401 is already on its way to sign-in). */
export function saveProductFailure(error: unknown, change: Partial<ProductInput>): string | null {
  // GUESS: the API does not say which products have orders, so the unit is editable until
  // the API refuses with 409 "Unit cannot change after ordering".
  if (hasStatus(error, 409)) return change.unit ? "This product is in use; its unit cannot change." : "Another active product has that name.";
  const fields = fieldErrors(error);
  if (fields) return Object.values(fields)[0];
  return unexpectedFailure(error);
}
