import type { BranchView, ResellerView } from "../api-types";
import { CHOOSE_BRANCH, pickBranch } from "./branches";
import { fieldErrors, hasStatus } from "./errors";

export type ResellerErrors = { name?: string; mobile?: string; branchId?: string; form?: string };

/** Reads the add-reseller form into a request, or the messages for the fields that do not check. */
export function readResellerForm(
  data: FormData,
  branches: BranchView[] = [],
): { ok: true; input: { name: string; mobile: string; branchId?: number } } | { ok: false; errors: ResellerErrors } {
  const name = String(data.get("name") ?? "").trim();
  const mobile = String(data.get("mobile") ?? "").trim();
  const errors: ResellerErrors = {};
  if (!name) errors.name = "Enter a name.";
  else if (name.length > 80) errors.name = "Use 80 characters or fewer.";
  if (!mobile) errors.mobile = "Enter a Philippine mobile number";
  const at = pickBranch(branches, String(data.get("branchId") ?? ""));
  if (!at) errors.branchId = CHOOSE_BRANCH;
  if (!at || Object.keys(errors).length) return { ok: false, errors };
  return { ok: true, input: { name, mobile, ...at } };
}

/** The messages for a refused add-reseller request. */
export function addResellerFailure(error: unknown): ResellerErrors {
  // The API names the field at fault; a duplicate number is a 409 with no field.
  const fields = fieldErrors(error);
  if (fields) return { name: fields.name, mobile: fields.mobile, branchId: fields.branchId, form: fields.body };
  if (hasStatus(error, 409)) return { mobile: "Another reseller already has this number." };
  return { form: "Could not save, try again" };
}

export function resellerActionMessage(action: "block" | "unblock", reseller: Pick<ResellerView, "name">): string {
  return action === "block" ? `${reseller.name} is blocked` : `${reseller.name} is unblocked`;
}
