import type { BranchView, ResellerView } from "../api-types";
import { atBranchText, branchChoices, type BranchChoice } from "./branches";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";

// The owner moves a reseller to another branch (plan PI15).

/** The open branches they are not at; none while there is no other to move to. */
export function moveChoices(branches: BranchView[], reseller: Pick<ResellerView, "branchId">): BranchChoice[] {
  return branchChoices(branches).filter(({ id }) => id !== reseller.branchId);
}

/** The reseller as the list holds it, with only the branch taken from the API's answer. */
export function withBranch(reseller: ResellerView, answer: Pick<ResellerView, "branchId">): ResellerView {
  return { ...reseller, branchId: answer.branchId };
}

/** The toast after the move. */
export function movedMessage(reseller: Pick<ResellerView, "name" | "branchId">, branches: BranchView[]): string {
  return atBranchText(`${reseller.name} is now`, branches, reseller);
}

/** A refused move: a message for the branch, or a toast, or nothing (a 401 is already on its way to sign-in). */
export function moveFailure(error: unknown): { field?: string; toast?: string } {
  const field = fieldErrors(error)?.branchId;
  if (field) return { field };
  if (hasStatus(error, 404)) return { toast: "This reseller or branch no longer exists. Reload and try again." };
  const message = unexpectedFailure(error);
  return message ? { toast: message } : {};
}
