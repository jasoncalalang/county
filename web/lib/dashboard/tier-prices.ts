import type { TierPricesView, TierProductPriceView } from "../api-types";
import { itemKey, itemName, unitText } from "../items";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";
import { readPrice } from "./price";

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

/** `/products/{id}/tier-prices/{tierId}`, built from numbers only. */
export function tierPricePath(productId: number, tierId: number): string {
  return `/products/${positive(productId)}/tier-prices/${positive(tierId)}`;
}

function sellingUnitTierPricePath(productId: number, sellingUnitId: number, tierId: number): string {
  return `/products/${positive(productId)}/selling-units/${positive(sellingUnitId)}/tier-prices/${positive(tierId)}`;
}

/** One price of a product on a tier: that of a unit it is sold by. */
export interface TierRow {
  key: string;
  productName: string;
  /** The unit, and what it contains when it is a bigger one: "Case of 24 Pack". */
  unit: string;
  /** What a label calls it: "Longganisa, Case". */
  name: string;
  productId: number;
  sellingUnitId?: number;
  basePrice: number;
  tierPrice: number | null;
  /** Where its tier price is set and cleared. */
  path: string;
}

/** A row for each unit a product is sold by, its base unit first; one for the product from an older API. */
export function tierRows({ id, products }: TierPricesView): TierRow[] {
  return products.flatMap((product) =>
    [{ ...product, contains: 1 }, ...(product.sellingUnits ?? [])].map(({ sellingUnitId, unit, contains, basePrice, tierPrice }) => {
      const item = { productId: product.productId, productName: product.productName, sellingUnitId };
      return {
        ...item,
        key: itemKey(item),
        name: itemName({ ...item, unit }),
        unit: unitText({ unit, contains }, product.unit),
        basePrice,
        tierPrice,
        path: sellingUnitId === undefined ? tierPricePath(item.productId, id) : sellingUnitTierPricePath(item.productId, sellingUnitId, id),
      };
    }),
  );
}

export function validateTierPrice(text: string): string | null {
  return tierPriceBody(text) === null ? PRICE_MESSAGE : null;
}

/** The request body for a typed price, or null when it does not read. */
export function tierPriceBody(text: string): { price: number } | null {
  const price = readPrice(text);
  return price === null ? null : { price };
}

/** The view with one tier price cleared, that of the product's own unit or of a bigger one: the API answers a clear with no body. */
export function withoutTierPrice(view: TierPricesView, productId: number, sellingUnitId?: number): TierPricesView {
  const cleared = (product: TierProductPriceView): TierProductPriceView =>
    product.sellingUnits?.some((s) => s.sellingUnitId === sellingUnitId)
      ? { ...product, sellingUnits: product.sellingUnits.map((s) => (s.sellingUnitId === sellingUnitId ? { ...s, tierPrice: null } : s)) }
      : { ...product, tierPrice: null };
  return { ...view, products: view.products.map((p) => (p.productId === productId ? cleared(p) : p)) };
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
