import type { ProductEditInput, NotForSaleInput, ProductInput, ProductView, SellingUnitEditInput, SellingUnitView, UnitView } from "../api-types";
import { parseQuantity, takesFractions } from "../quantity";
import { fieldErrors, hasStatus, TRY_AGAIN, unexpectedFailure } from "./errors";
import { priceText, readPrice, unpriced } from "./price";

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

/** Empty and 0 are no minimum; a unit that takes fractions has up to three decimals, the others whole numbers. */
export function validateProductMinimum(value: string, fractional: boolean): string | null {
  const read = parseQuantity(value, fractional);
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

/** What every new product has, with the messages for what is missing. */
function readNameAndUnit(data: FormData, units: UnitView[]): { name: string; unit: UnitView | undefined; errors: ProductErrors } {
  const name = String(data.get("name") ?? "").trim();
  const unit = units.find(({ id }) => String(id) === data.get("unitId"));
  const errors: ProductErrors = {};
  const nameError = validateProductName(name);
  if (nameError) errors.name = nameError;
  if (!unit) errors.unit = "Choose a unit";
  return { name, unit, errors };
}

/** Reads the add-product form into a request, its unit one of these, or the messages for the fields that do not check. */
export function readProductForm(data: FormData, units: UnitView[]): { ok: true; input: ProductInput } | { ok: false; errors: ProductErrors } {
  const { name, unit, errors } = readNameAndUnit(data, units);
  const price = readPrice(String(data.get("price") ?? ""));
  const minimum = parseQuantity(String(data.get("minOrderQuantity") ?? ""), unit?.fractional);
  if (price === null) errors.price = PRICE_MESSAGE;
  // Without its unit a minimum cannot be judged.
  if (unit && "error" in minimum) errors.minOrderQuantity = minimum.error;
  if (Object.keys(errors).length || !unit || price === null || "error" in minimum) return { ok: false, errors };
  return { ok: true, input: { name, unitId: unit.id, price, active: true, minOrderQuantity: minimum.quantity ?? 0 } };
}

/** Reads the add-product form of a product that is not for sale: its name and unit, or the messages for those. */
export function readNotForSaleForm(data: FormData, units: UnitView[]): { ok: true; input: NotForSaleInput } | { ok: false; errors: ProductErrors } {
  const { name, unit, errors } = readNameAndUnit(data, units);
  return unit && !errors.name ? { ok: true, input: { name, unitId: unit.id } } : { ok: false, errors };
}

type EditableField = "name" | "minimum";

/** What each inline edit of the product changes. A minimum that does not read changes nothing. */
const CHANGES: Record<EditableField, (value: string, product: Pick<ProductView, "unit" | "fractional" | "minOrderQuantity">) => Partial<ProductEditInput>> = {
  name: (value) => ({ name: value.trim() }),
  minimum: (value, product) => {
    const minimum = parseQuantity(value, takesFractions(product));
    return { minOrderQuantity: "error" in minimum ? product.minOrderQuantity : (minimum.quantity ?? 0) };
  },
};

/** What an inline edit of the name or minimum changes. */
export function productChange(
  field: EditableField,
  value: string,
  product: Pick<ProductView, "unit" | "fractional" | "minOrderQuantity">,
): Partial<ProductEditInput> {
  return CHANGES[field](value, product);
}

/** The whole product with the change on top: the API replaces the product, it does not patch it. */
export function productBody(product: ProductView, change: Partial<ProductEditInput>): ProductEditInput {
  return {
    name: product.name,
    unitId: product.unitId,
    active: product.active,
    minOrderQuantity: product.minOrderQuantity,
    ...change,
  };
}

/** The base selling unit of each variant of a product. */
const basesOf = ({ sellingUnits = [] }: Pick<ProductView, "sellingUnits">) => sellingUnits.filter(({ contains }) => contains === 1);

/** The base selling unit of a product with one variant, which has its price; null when each of several has its own. */
export function basePrice(product: Pick<ProductView, "sellingUnits">): SellingUnitView | null {
  const bases = basesOf(product);
  return bases.length === 1 ? bases[0] : null;
}

/** The save of a new price typed on a product's row: on its base selling unit. Null when there is none or it does not read. */
export function basePriceEdit(product: Pick<ProductView, "id" | "sellingUnits">, text: string): { path: string; body: SellingUnitEditInput } | null {
  const base = basePrice(product);
  const price = readPrice(text);
  return base && price !== null ? { path: `/products/${product.id}/selling-units/${base.id}`, body: { price } } : null;
}

/** The first price of a product's base unit, typed on its row: it is asked about before it is saved. Null when that unit has one, or for text that does not read. */
export function firstPrice(product: Pick<ProductView, "sellingUnits">, text: string): { sold: SellingUnitView; price: number } | null {
  const sold = basePrice(product);
  const price = readPrice(text);
  return sold && unpriced(sold) && price !== null ? { sold, price } : null;
}

/** What a product's row shows as its price: that of its one variant, or how many variants have their own. */
export function priceCell(product: Pick<ProductView, "sellingUnits">): string {
  const base = basePrice(product);
  return base ? priceText(base) : `${basesOf(product).length} variants`;
}

/** Whether no active variant of the product is sold by any unit now. */
export function notForSale(product: Pick<ProductView, "variants" | "sellingUnits">): boolean {
  const { variants = [], sellingUnits } = product;
  const retired = new Set<number | undefined>(variants.filter(({ active }) => !active).map(({ id }) => id));
  // An API release that names no units says nothing of what is sold.
  return sellingUnits !== undefined && !sellingUnits.some(({ active, variantId }) => active && !retired.has(variantId));
}

/** The messages for a refused add-product request. */
export function addProductFailure(error: unknown): ProductErrors {
  if (hasStatus(error, 409)) return { name: "An active product already has this name." };
  const fields = fieldErrors(error);
  if (fields) return { name: fields.name, unit: fields.unitId ?? fields.unit, price: fields.price, minOrderQuantity: fields.minOrderQuantity, form: fields.body };
  return { form: TRY_AGAIN };
}

/** The messages for a refused add of a product that is not for sale. */
export function addNotForSaleFailure(error: unknown): ProductErrors {
  return hasStatus(error, 404, 405) ? { form: "Products that are not for sale are not available yet." } : addProductFailure(error);
}

/** The toast for a refused save, or null when there is nothing to say (a 401 is already on its way to sign-in). */
export function saveProductFailure(error: unknown, change: Partial<ProductEditInput>): string | null {
  // GUESS: the API does not say which products have orders, so the unit is editable until
  // the API refuses with 409 "Unit cannot change after ordering".
  if (hasStatus(error, 409)) return change.unitId ? "This product is in use; its unit cannot change." : "Another active product has that name.";
  const fields = fieldErrors(error);
  if (fields) return Object.values(fields)[0];
  return unexpectedFailure(error);
}
