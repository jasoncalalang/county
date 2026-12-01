import type { TierPricesView } from "../api-types";

export function tierIdFromParam(text: string): number | null {
  void text;
  throw new Error("not implemented");
}

/** `/price-tiers/{id}/prices`, built from a number only. */
export function tierPricesPath(tierId: number): string {
  void tierId;
  throw new Error("not implemented");
}

/** `/products/{id}/tier-prices/{tierId}`, built from numbers only. */
export function tierPricePath(productId: number, tierId: number): string {
  void productId;
  void tierId;
  throw new Error("not implemented");
}

export function validateTierPrice(text: string): string | null {
  void text;
  throw new Error("not implemented");
}

/** The request body for a typed price, or null when it does not read. */
export function tierPriceBody(text: string): { price: number } | null {
  void text;
  throw new Error("not implemented");
}

/** The view with that product's tier price cleared: the API answers a clear with no body. */
export function withoutTierPrice(view: TierPricesView, productId: number): TierPricesView {
  void view;
  void productId;
  throw new Error("not implemented");
}

/** Whether a failed load means the tier is not there, or only that the owner should try again. */
export function tierLoadFailure(error: unknown): "missing" | "retry" {
  void error;
  throw new Error("not implemented");
}

/** The toast for a refused tier price, or null when there is nothing to say (a 401 is already on its way to sign-in). */
export function tierPriceFailure(error: unknown): string | null {
  void error;
  throw new Error("not implemented");
}
