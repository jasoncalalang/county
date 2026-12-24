import type { NewVariantInput, ProductView, SellingUnitView, VariantInput, VariantView } from "../api-types";
import { formatMoney } from "../format";
import { unitText } from "../items";
import type { Verbs } from "./api";
import { fieldErrors, hasStatus, TRY_AGAIN, unexpectedFailure } from "./errors";
import { readPrice } from "./price";
import { validateProductPrice } from "./product-form";

// What the Products screen does with a product's variants (plan PI10): the labels and prices it
// takes, the requests it sends, and what a refusal says.

/** The messages of the add form, by its fields: `first` is the label the product's one variant still needs. */
export type VariantErrors = { first?: string; label?: string; price?: string; form?: string };

/** The add form as read: `first` is null when the product's variant has a label. */
export interface VariantForm {
  first: string | null;
  variant: NewVariantInput;
}

/** The product's one variant while it has no label, which it needs before there can be a second. */
export function unlabelled({ variants = [] }: Pick<ProductView, "variants">): VariantView | null {
  return variants.length === 1 && !variants[0].label ? variants[0] : null;
}

/** A label is optional only on a product's one variant. */
export function validateVariantLabel(text: string, optional = false): string | null {
  const { length } = text.trim();
  if (optional) return length <= 40 ? null : "Use 40 characters or fewer.";
  return length >= 1 && length <= 40 ? null : "Use 1 to 40 characters.";
}

/** Reads the add-variant form into what it sends, or the messages for the fields that do not check. */
export function readVariantForm(data: FormData, asksFirst: boolean): { ok: true; form: VariantForm } | { ok: false; errors: VariantErrors } {
  const field = (name: string) => String(data.get(name) ?? "").trim();
  const price = readPrice(field("price"));
  const errors: VariantErrors = {};
  const first = asksFirst ? validateVariantLabel(field("first")) : null;
  const label = validateVariantLabel(field("label"));
  if (first) errors.first = first;
  if (label) errors.label = label;
  if (price === null) errors.price = validateProductPrice(field("price")) ?? undefined;
  if (price === null || first || label) return { ok: false, errors };
  return { ok: true, form: { first: asksFirst ? field("first") : null, variant: { label: field("label"), price } } };
}

/** The body of a rename, a retire or a restore: the API replaces both fields. */
export function variantEdit({ label, active }: Pick<VariantView, "label" | "active">, change: Partial<VariantInput>): VariantInput {
  return { label, active, ...change };
}

/**
 * Adds a variant, after labelling the one the product has when that has no label. Each request is
 * followed on its own: `onLabelled` gets the first label as soon as it is saved, whatever the
 * second request then answers, so a retry has only that one left to send. Resolves with the
 * messages of a refusal, or null.
 */
export async function addVariant(
  api: Pick<Verbs, "put" | "post">,
  product: Pick<ProductView, "id" | "variants">,
  { first, variant }: VariantForm,
  onLabelled: (saved: VariantView) => void,
): Promise<VariantErrors | null> {
  const path = `/products/${product.id}/variants`;
  const sole = unlabelled(product);
  if (sole && first !== null) {
    try {
      onLabelled(await api.put<VariantView>(`${path}/${sole.id}`, variantEdit(sole, { label: first })));
    } catch (error) {
      const { label, ...others } = variantFailure(error);
      return { first: label, ...others };
    }
  }
  try {
    await api.post<VariantView>(path, variant);
    return null;
  } catch (error) {
    return variantFailure(error);
  }
}

/** The product with a variant that was saved: its label is on what it is sold by too. */
export function withVariant(product: ProductView, saved: VariantView): ProductView {
  return {
    ...product,
    variants: product.variants?.map((v) => (v.id === saved.id ? saved : v)),
    sellingUnits: product.sellingUnits?.map((s) => (s.variantId === saved.id ? { ...s, variantLabel: saved.label } : s)),
  };
}

/** What a refused add or save shows: on its field, or on the form; nothing for a 401, already on its way to sign-in. */
export function variantFailure(error: unknown): VariantErrors {
  // Each conflict asks something else of the owner, and the API's sentence says what.
  if (hasStatus(error, 409)) return { form: error.problem.detail ?? TRY_AGAIN };
  if (hasStatus(error, 404)) return { form: "This product or variant no longer exists." };
  const fields = fieldErrors(error);
  if (!fields) {
    const form = unexpectedFailure(error);
    return form ? { form } : {};
  }
  const { label, price, ...others } = fields;
  return { label, price, form: Object.values(others)[0] };
}

/** What the screen says after an add: a new variant is on sale as soon as its product is, at its own price for everyone. */
export function addedNote(product: Pick<ProductView, "name" | "active">, { label, price }: NewVariantInput): string {
  const sold = product.active ? `is on sale at ${formatMoney(price)}` : `goes on sale at ${formatMoney(price)} when you make ${product.name} active`;
  return `${label} ${sold}. Resellers on a price tier pay this price until you set a tier price.`;
}

/**
 * What opens a product's variants: how many it has, or "Variants" for one. None for staff when
 * that one has no label and is on sale, which the row says already, and none for an API release
 * before variants.
 */
export function variantsControl({ variants = [] }: Pick<ProductView, "variants">, owner: boolean): string | null {
  if (variants.length > 1) return `${variants.length} variants`;
  return variants.length === 1 && (owner || variants[0].label || !variants[0].active) ? "Variants" : null;
}

/** What a variant is sold by, retired ones too. An API release before variants names none: all of the product's. */
export function unitsOfVariant({ sellingUnits = [] }: Pick<ProductView, "sellingUnits">, variantId: number | undefined): SellingUnitView[] {
  return sellingUnits.filter((s) => s.variantId === variantId);
}

/** "pack ₱120.00, Case of 24 pack ₱2,700.00": the units a variant is sold by now. */
export function variantOffer(product: Pick<ProductView, "unit" | "sellingUnits">, variantId: number): string {
  const offered = unitsOfVariant(product, variantId).filter(({ active }) => active);
  return offered.map((s) => `${unitText(s, product.unit)} ${formatMoney(s.price)}`).join(", ") || "Not sold by any unit";
}
