import type { TierPricesView } from "../api-types";
import { itemKey, itemName, unitText } from "../items";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";
import { readPrice, unpriced } from "./price";

const PRICE_MESSAGE = "Enter a price above ₱0.00, or use Clear.";

/** The tier id in the address: a positive whole number of up to fifteen digits, else null. */
export function tierIdFromParam(text: string): number | null {
  return /^[1-9]\d{0,14}$/.test(text) ? Number(text) : null;
}

function positive(id: number): number {
  if (!Number.isSafeInteger(id) || id <= 0) throw new RangeError("Expected a positive whole number");
  return id;
}

/** `/price-tiers/{id}/prices`, built from a number only. */
export function tierPricesPath(tierId: number): string {
  return `/price-tiers/${positive(tierId)}/prices`;
}

/** `/products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}`, built from numbers only. */
function tierPricePath(productId: number, sellingUnitId: number, tierId: number): string {
  return `/products/${positive(productId)}/selling-units/${positive(sellingUnitId)}/tier-prices/${positive(tierId)}`;
}

/** One price of a product on a tier: that of a unit it is sold by. */
export interface TierRow {
  key: string;
  productName: string;
  /** The unit, and what it contains when it is a bigger one: "Case of 24 Pack". */
  unit: string;
  /** Its variant's label; empty or absent for a variant without one. */
  variantLabel?: string;
  /** What a label calls it: "Longganisa · 500 g, Case". */
  name: string;
  productId: number;
  sellingUnitId: number;
  basePrice: number;
  tierPrice: number | null;
  /** Where its tier price is set and cleared. */
  path: string;
}

/** A row for each unit a variant is sold by, its base unit first; none for one without a price, nor where an older API names no unit. */
export function tierRows({ id, products }: TierPricesView): TierRow[] {
  return products.flatMap((product) =>
    [{ ...product, contains: 1 }, ...(product.sellingUnits ?? [])].flatMap(({ sellingUnitId, unit, contains, basePrice, tierPrice }) => {
      if (sellingUnitId === undefined || unpriced({ price: basePrice })) return [];
      const item = { productId: product.productId, productName: product.productName, variantLabel: product.variantLabel, sellingUnitId };
      return {
        ...item,
        key: itemKey(item),
        name: itemName({ ...item, unit }),
        unit: unitText({ unit, contains }, product.unit),
        basePrice,
        tierPrice,
        path: tierPricePath(item.productId, sellingUnitId, id),
      };
    }),
  );
}

/** A product's rows on a tier. */
export interface TierGroup {
  key: number;
  /** The product's name when its rows are of labelled variants, else null: each row then has the name. */
  heading: string | null;
  /** `title` is what the row is called in its group. */
  rows: (TierRow & { title: string })[];
}

/** The rows, by product: a product of labelled variants is named once, above them. */
export function tierGroups(view: TierPricesView): TierGroup[] {
  const groups = new Map<number, TierGroup>();
  for (const row of tierRows(view)) {
    const { productId: key, productName, variantLabel } = row;
    const group = groups.get(key) ?? { key, heading: variantLabel ? productName : null, rows: [] };
    group.rows.push({ ...row, title: variantLabel || productName });
    groups.set(key, group);
  }
  return [...groups.values()];
}

export function validateTierPrice(text: string): string | null {
  return tierPriceBody(text) === null ? PRICE_MESSAGE : null;
}

/** The request body for a typed price, or null when it does not read. */
export function tierPriceBody(text: string): { price: number } | null {
  const price = readPrice(text);
  return price === null ? null : { price };
}

/** The view with the tier price of one selling unit cleared: the API answers a clear with no body. */
export function withoutTierPrice(view: TierPricesView, sellingUnitId: number): TierPricesView {
  const cleared = <Unit extends { sellingUnitId?: number; tierPrice: number | null }>(unit: Unit): Unit =>
    unit.sellingUnitId === sellingUnitId ? { ...unit, tierPrice: null } : unit;
  return { ...view, products: view.products.map((p) => ({ ...cleared(p), sellingUnits: p.sellingUnits?.map(cleared) })) };
}

/** Whether a failed load means the tier is not there, or only that the owner should try again. */
export function tierLoadFailure(error: unknown): "missing" | "retry" {
  return hasStatus(error, 404) ? "missing" : "retry";
}

/** A refused tier price: a message for the field, or a toast, or nothing (a 401 is already on its way to sign-in). */
export function tierPriceFailure(error: unknown): { field?: string; toast?: string } {
  const field = hasStatus(error, 422) ? fieldErrors(error)?.price : undefined;
  if (field) return { field };
  if (hasStatus(error, 404)) return { toast: "This product or price tier no longer exists." };
  const message = unexpectedFailure(error);
  return message ? { toast: message } : {};
}
