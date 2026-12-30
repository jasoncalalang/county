import type { ProductView, SellingUnitEditInput, SellingUnitInput, SellingUnitView, UnitView } from "../api-types";
import { formatMoney } from "../format";
import { lineName } from "../items";
import { fieldErrors, hasStatus, TRY_AGAIN, unexpectedFailure } from "./errors";
import { readPrice, unpriced } from "./price";
import { validateProductPrice } from "./product-form";

export type SellingUnitErrors = { unitId?: string; contains?: string; price?: string; form?: string };

const CONTAINS_MESSAGE = "Use a whole number from 2 to 1000.";
/** The API's refusal of a selling unit past the most a variant has. */
const FULL = "A variant has at most 5 selling units";

/** "24" to a number from 2 to 1000, else null. */
function readContains(text: string): number | null {
  const contains = /^\d{1,4}$/.test(text.trim()) ? Number(text) : 0;
  return contains >= 2 && contains <= 1000 ? contains : null;
}

export function validateContains(text: string): string | null {
  return readContains(text) === null ? CONTAINS_MESSAGE : null;
}

/** Reads the add-selling-unit form of a variant into a request, or the messages for the fields that do not check. */
export function sellingUnitInput(
  variantId: number | undefined,
  data: FormData,
): { ok: true; input: SellingUnitInput } | { ok: false; errors: SellingUnitErrors } {
  const field = (name: string) => String(data.get(name) ?? "");
  const unitId = /^[1-9]\d{0,14}$/.test(field("unitId")) ? Number(field("unitId")) : null;
  // The field is not named "contains": as an input's name that would shadow the form's own method.
  const contains = readContains(field("quantity"));
  const price = readPrice(field("price"));
  if (unitId !== null && contains !== null && price !== null) return { ok: true, input: { variantId, unitId, contains, price } };
  const errors: SellingUnitErrors = {};
  if (unitId === null) errors.unitId = "Choose a unit";
  if (contains === null) errors.contains = CONTAINS_MESSAGE;
  const priceError = validateProductPrice(field("price"));
  if (priceError) errors.price = priceError;
  return { ok: false, errors };
}

/** The body of a new price, a retire or a restore; a new price leaves `active` to what is stored. */
export function sellingUnitEdit(sellingUnit: Pick<SellingUnitView, "price">, change: Partial<SellingUnitEditInput>): SellingUnitEditInput {
  return { price: sellingUnit.price, ...change };
}

/** The body that gives a selling unit its first price, which puts it on sale. */
export function putOnSale(price: number): SellingUnitEditInput {
  return { price, active: true };
}

/** What the owner is asked before that. No reseller sees an inactive product or a retired variant. */
export function putOnSaleQuestion(
  product: Pick<ProductView, "name" | "active" | "variants">,
  sellingUnit: Pick<SellingUnitView, "variantId" | "variantLabel" | "unit">,
  price: number,
): string {
  const { variantId, variantLabel, unit } = sellingUnit;
  const name = lineName(product.name, variantLabel);
  const retired = product.variants?.some(({ id, active }) => id === variantId && !active);
  // A set: a variant without a label is called what its product is.
  const inactive = [...new Set([...(product.active ? [] : [product.name]), ...(retired ? [name] : [])])];
  const listed = inactive.length > 0 ? `It goes on every reseller's price list when you make ${inactive.join(" and ")} active.` : "It will be on every reseller's price list.";
  return `Sell ${name} at ${formatMoney(price)} per ${unit}? ${listed}`;
}

/** What the switch of a selling unit says; null for one that has none. */
export function saleSwitch(sellingUnit: Pick<SellingUnitView, "price" | "active">): "Active" | "Retired" | null {
  if (unpriced(sellingUnit)) return null;
  return sellingUnit.active ? "Active" : "Retired";
}

/** "1 Case = 24 Pack", or that it is the unit the others are counted in. */
export function containsText(product: Pick<ProductView, "unit">, { unit, contains }: Pick<SellingUnitView, "unit" | "contains">): string {
  return contains === 1 ? "Base unit" : `1 ${unit} = ${contains} ${product.unit}`;
}

/** The units a variant sold by these can also be sold by: active, not its base unit, not one it is sold by now. */
export function unitsFor(sold: SellingUnitView[], units: UnitView[]): UnitView[] {
  const taken = new Set(sold.filter(({ active, contains }) => active || contains === 1).map(({ unitId }) => unitId));
  return units.filter(({ id, active }) => active && !taken.has(id));
}

/** The product with a selling unit that was added or saved: the API answers with that alone. */
export function withSellingUnit(product: ProductView, saved: SellingUnitView): ProductView {
  const sold = product.sellingUnits ?? [];
  const known = sold.some(({ id }) => id === saved.id);
  return {
    ...product,
    sellingUnits: known ? sold.map((s) => (s.id === saved.id ? saved : s)) : [...sold, saved],
  };
}

/** What a refused add or save shows: on its field, or on the form; nothing for a 401, already on its way to sign-in. */
export function sellingUnitFailure(error: unknown): SellingUnitErrors {
  if (hasStatus(error, 409)) {
    return { form: error.message === FULL ? `${FULL}, retired ones included. Restore one you have.` : TRY_AGAIN };
  }
  if (hasStatus(error, 404)) return { form: "This product or unit no longer exists." };
  const fields = fieldErrors(error);
  if (!fields) {
    const form = unexpectedFailure(error);
    return form ? { form } : {};
  }
  const { unitId, contains, price, ...others } = fields;
  return { unitId, contains, price, form: Object.values(others)[0] };
}
