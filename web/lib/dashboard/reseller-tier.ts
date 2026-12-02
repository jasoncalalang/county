import type { PriceTierView, ResellerView } from "../api-types";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";
import { tierIdFromParam } from "./tier-prices";

export interface TierChoice {
  /** `""` for base prices, else the tier id as text. */
  value: string;
  label: string;
  disabled: boolean;
}

const retired = (tier: PriceTierView) => `${tier.name} (retired)`;

/** What the reseller's row says about their prices. */
export function tierLabel(reseller: Pick<ResellerView, "priceTierId">, tiers: PriceTierView[] | null): string {
  if (reseller.priceTierId === null) return "Base prices";
  const tier = tiers?.find((t) => t.id === reseller.priceTierId);
  if (!tier) return "Price tier";
  return tier.active ? tier.name : retired(tier);
}

/** The options of the tier select, in the order shown. */
export function tierChoices(reseller: Pick<ResellerView, "priceTierId">, tiers: PriceTierView[]): TierChoice[] {
  const own = tiers.find((t) => t.id === reseller.priceTierId && !t.active);
  return [
    { value: "", label: "Base prices", disabled: false },
    ...tiers.filter((t) => t.active).map((t) => ({ value: String(t.id), label: t.name, disabled: false })),
    ...(own ? [{ value: String(own.id), label: retired(own), disabled: true }] : []),
  ];
}

/** What the select's value asks for, or null when it is not something the owner was offered. */
export function readTierChoice(value: string, tiers: PriceTierView[]): { priceTierId: number | null } | null {
  if (value === "") return { priceTierId: null };
  const id = tierIdFromParam(value);
  return tiers.some((t) => t.id === id && t.active) ? { priceTierId: id } : null;
}

/** Whether the choice differs from what the reseller already has. */
export function tierChanged(reseller: Pick<ResellerView, "priceTierId">, body: { priceTierId: number | null }): boolean {
  return reseller.priceTierId !== body.priceTierId;
}

/** A refused assignment: a message for the select, or a toast, or nothing (a 401 is already on its way to sign-in). */
export function assignTierFailure(error: unknown): { field?: string; toast?: string } {
  const field = hasStatus(error, 422) ? fieldErrors(error)?.priceTierId : undefined;
  if (field) return { field };
  if (hasStatus(error, 404)) return { toast: "This reseller or price tier no longer exists." };
  const message = unexpectedFailure(error);
  return message ? { toast: message } : {};
}

/** The toast after a tier is assigned, or removed when `tierName` is null. */
export function tierAssignedMessage(reseller: Pick<ResellerView, "name">, tierName: string | null): string {
  return `${reseller.name} now pays ${tierName ?? "base"} prices`;
}

/** The line that replaces the select when it would offer nothing but base prices, else null. */
export function nothingToChoose(reseller: Pick<ResellerView, "priceTierId">, tiers: PriceTierView[]): string | null {
  if (tierChoices(reseller, tiers).length > 1) return null;
  return tiers.length === 0 ? "No price tiers yet." : "No active price tiers.";
}

/** The reseller as the list holds it, with only the tier taken from the API's answer to an assignment. */
export function withAssignedTier(reseller: ResellerView, answer: Pick<ResellerView, "priceTierId">): ResellerView {
  return { ...reseller, priceTierId: answer.priceTierId };
}
