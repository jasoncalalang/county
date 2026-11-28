import type { ResellerView } from "../api-types";

export type ResellerErrors = { name?: string; mobile?: string; form?: string };

export function readResellerForm(
  data: FormData,
): { ok: true; input: { name: string; mobile: string } } | { ok: false; errors: ResellerErrors } {
  void data;
  return { ok: false, errors: {} };
}

export function addResellerFailure(error: unknown): ResellerErrors {
  void error;
  return {};
}

export function resellerActionMessage(action: "block" | "unblock", reseller: Pick<ResellerView, "name">): string {
  void action;
  void reseller;
  return "";
}
