import type { PriceTierInput, ResellerView } from "../api-types";

export type TierErrors = { name?: string; form?: string };

export function validateTierName(text: string): string | null {
  void text;
  throw new Error("not implemented");
}

/** Reads the add-tier form into a request, or the messages for the fields that do not check. */
export function readTierForm(data: FormData): { ok: true; input: PriceTierInput } | { ok: false; errors: TierErrors } {
  void data;
  throw new Error("not implemented");
}

/** The body of a rename: the trimmed name, never `active`. */
export function renameBody(text: string): PriceTierInput {
  void text;
  throw new Error("not implemented");
}

/** The messages for a refused add-tier request. */
export function addTierFailure(error: unknown): TierErrors {
  void error;
  throw new Error("not implemented");
}

/** The toast for a refused rename, or null when there is nothing to say (a 401 is already on its way to sign-in). */
export function saveTierFailure(error: unknown): string | null {
  void error;
  throw new Error("not implemented");
}

/** How many of the resellers are on this tier. */
export function resellersOn(resellers: Pick<ResellerView, "priceTierId">[], tierId: number): number {
  void resellers;
  void tierId;
  throw new Error("not implemented");
}

export function resellerCount(count: number): string {
  void count;
  throw new Error("not implemented");
}
