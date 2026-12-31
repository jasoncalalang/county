import type { BranchView, ResellerView } from "../api-types";
import type { BranchChoice } from "./branches";

// The owner moves a reseller to another branch (plan PI15).

/** The open branches they are not at; none while there is no other to move to. */
export function moveChoices(branches: BranchView[], reseller: Pick<ResellerView, "branchId">): BranchChoice[] {
  void [branches, reseller];
  throw new Error("Not built");
}

/** The reseller as the list holds it, with only the branch taken from the API's answer. */
export function withBranch(reseller: ResellerView, answer: Pick<ResellerView, "branchId">): ResellerView {
  void [reseller, answer];
  throw new Error("Not built");
}

/** The toast after the move. */
export function movedMessage(reseller: Pick<ResellerView, "name" | "branchId">, branches: BranchView[]): string {
  void [reseller, branches];
  throw new Error("Not built");
}

/** A refused move: a message for the branch, or a toast, or nothing (a 401 is already on its way to sign-in). */
export function moveFailure(error: unknown): { field?: string; toast?: string } {
  void error;
  throw new Error("Not built");
}
