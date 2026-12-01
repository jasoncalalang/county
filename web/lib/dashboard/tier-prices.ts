import type { TierPricesView } from "../api-types";
import { fieldErrors, hasStatus } from "./errors";
import { readPrice } from "./price";

const PRICE_MESSAGE = "Enter a price above ₱0.00, or use Clear.";
const TRY_AGAIN = "Could not save, try again";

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

export function validateTierPrice(text: string): string | null {
  return tierPriceBody(text) === null ? PRICE_MESSAGE : null;
}

/** The request body for a typed price, or null when it does not read. */
export function tierPriceBody(text: string): { price: number } | null {
  const price = readPrice(text);
  return price === null ? null : { price };
}

/** The view with that product's tier price cleared: the API answers a clear with no body. */
export function withoutTierPrice(view: TierPricesView, productId: number): TierPricesView {
  return { ...view, products: view.products.map((p) => (p.productId === productId ? { ...p, tierPrice: null } : p)) };
}

/** Whether a failed load means the tier is not there, or only that the owner should try again. */
export function tierLoadFailure(error: unknown): "missing" | "retry" {
  return hasStatus(error, 404) ? "missing" : "retry";
}

/** The toast for a refused tier price, or null when there is nothing to say (a 401 is already on its way to sign-in). */
export function tierPriceFailure(error: unknown): string | null {
  if (hasStatus(error, 404)) return "This product or price tier no longer exists.";
  if (hasStatus(error, 422)) return fieldErrors(error)?.price ?? TRY_AGAIN;
  return hasStatus(error, 401) ? null : TRY_AGAIN;
}
