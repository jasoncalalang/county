import type { PriceTierView, ResellerView } from "../api-types";

export interface TierChoice {
  /** `""` for base prices, else the tier id as text. */
  value: string;
  label: string;
  disabled: boolean;
}

/** What the reseller's row says about their prices. */
export function tierLabel(reseller: Pick<ResellerView, "priceTierId">, tiers: PriceTierView[] | null): string {
  void reseller;
  void tiers;
  throw new Error("not implemented");
}

/** The options of the tier select, in the order shown. */
export function tierChoices(reseller: Pick<ResellerView, "priceTierId">, tiers: PriceTierView[]): TierChoice[] {
  void reseller;
  void tiers;
  throw new Error("not implemented");
}

/** What the select's value asks for, or null when it is not something the owner was offered. */
export function readTierChoice(value: string, tiers: PriceTierView[]): { priceTierId: number | null } | null {
  void value;
  void tiers;
  throw new Error("not implemented");
}

/** Whether the choice differs from what the reseller already has. */
export function tierChanged(reseller: Pick<ResellerView, "priceTierId">, body: { priceTierId: number | null }): boolean {
  void reseller;
  void body;
  throw new Error("not implemented");
}

/** A refused assignment: a message for the select, or a toast, or nothing (a 401 is already on its way to sign-in). */
export function assignTierFailure(error: unknown): { field?: string; toast?: string } {
  void error;
  throw new Error("not implemented");
}

/** The toast after a tier is assigned, or removed when `tierName` is null. */
export function tierAssignedMessage(reseller: Pick<ResellerView, "name">, tierName: string | null): string {
  void reseller;
  void tierName;
  throw new Error("not implemented");
}
