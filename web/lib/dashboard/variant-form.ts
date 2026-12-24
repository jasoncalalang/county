import type { NewVariantInput, ProductView, SellingUnitView, VariantInput, VariantView } from "../api-types";
import type { Verbs } from "./api";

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
export function unlabelled(product: Pick<ProductView, "variants">): VariantView | null {
  return product.variants ? null : null;
}

export function validateVariantLabel(text: string, optional = false): string | null {
  return optional ? text : text;
}

export function readVariantForm(data: FormData, asksFirst: boolean): { ok: true; form: VariantForm } | { ok: false; errors: VariantErrors } {
  return { ok: false, errors: { form: `not built: ${data.get("label")} ${asksFirst}` } };
}

export function variantEdit(variant: Pick<VariantView, "label" | "active">, change: Partial<VariantInput>): VariantInput {
  return { ...change, ...variant };
}

export async function addVariant(
  api: Pick<Verbs, "put" | "post">,
  product: Pick<ProductView, "id" | "variants">,
  { first }: VariantForm,
  onLabelled: (saved: VariantView) => void,
): Promise<VariantErrors | null> {
  return { form: `not built: ${typeof api} ${product.id} ${first} ${typeof onLabelled}` };
}

export function withVariant(product: ProductView, saved: VariantView): ProductView {
  return saved ? product : product;
}

export function variantFailure(error: unknown): VariantErrors {
  return { form: `not built: ${error}` };
}

export function addedNote({ label }: NewVariantInput): string {
  return label;
}

export function variantsControl(product: Pick<ProductView, "variants">, owner: boolean): string | null {
  return `not built: ${product.variants} ${owner}`;
}

export function unitsOfVariant(product: Pick<ProductView, "sellingUnits">, variantId: number | undefined): SellingUnitView[] {
  return variantId ? [] : [];
}

export function variantOffer(product: Pick<ProductView, "unit" | "sellingUnits">, variantId: number): string {
  return `${product.unit} ${variantId}`;
}
