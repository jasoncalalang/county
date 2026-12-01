import type { PriceTierInput, PriceTierView, ResellerView } from "../api-types";
import { fieldErrors, hasStatus } from "./errors";

export type TierErrors = { name?: string; form?: string };

const NAME_MESSAGE = "Use 1 to 80 characters.";
const TRY_AGAIN = "Could not save, try again";

export function validateTierName(text: string): string | null {
  const name = text.trim();
  return name && name.length <= 80 ? null : NAME_MESSAGE;
}

/** Reads the add-tier form into a request, or the messages for the fields that do not check. */
export function readTierForm(data: FormData): { ok: true; input: PriceTierInput } | { ok: false; errors: TierErrors } {
  const name = String(data.get("name") ?? "").trim();
  const nameError = validateTierName(name);
  return nameError ? { ok: false, errors: { name: nameError } } : { ok: true, input: { name } };
}

/** The body of a rename: the trimmed name, never `active`. */
export function renameBody(text: string): PriceTierInput {
  return { name: text.trim() };
}

/** The messages for a refused add-tier request. */
export function addTierFailure(error: unknown): TierErrors {
  if (hasStatus(error, 409)) return { name: "An active price tier already has this name." };
  const fields = fieldErrors(error);
  if (fields) return { name: fields.name, form: fields.body };
  return { form: TRY_AGAIN };
}

/** The toast for a refused rename, or null when there is nothing to say (a 401 is already on its way to sign-in). */
export function saveTierFailure(error: unknown): string | null {
  if (hasStatus(error, 409)) return "Another active price tier has that name.";
  if (hasStatus(error, 404)) return "This price tier no longer exists.";
  const fields = fieldErrors(error);
  if (fields) return Object.values(fields)[0];
  return hasStatus(error, 401) ? null : TRY_AGAIN;
}

/** How many of the resellers are on this tier. */
export function resellersOn(resellers: Pick<ResellerView, "priceTierId">[], tierId: number): number {
  return resellers.filter((reseller) => reseller.priceTierId === tierId).length;
}

export function resellerCount(count: number): string {
  if (count === 0) return "No resellers";
  return count === 1 ? "1 reseller" : `${count} resellers`;
}

/** The request that retires a tier: its own name and `active: false`, nothing else. */
export function retireBody(tier: PriceTierView): PriceTierInput {
  return { name: tier.name, active: false };
}

/** The retire dialog: a title and one paragraph each, the resellers who keep the tier's prices first. */
export function retireQuestion(tier: Pick<PriceTierView, "name">, resellers: number): { title: string; body: string[] } {
  const keep = resellers === 1 ? "keeps" : "keep";
  return {
    title: `Retire ${tier.name}?`,
    body: [
      ...(resellers > 0 ? [`${resellerCount(resellers)} ${keep} its prices until you move them.`] : []),
      "It can no longer be given to a reseller.",
    ],
  };
}
