import type { BranchView, TransferView } from "../api-types";

// What the list of transfers says (plan PI15): what went from one branch to another. The form that
// moves it is in transfer-form.ts.

/** One transfer of the list. */
export interface TransferSaid {
  /** "From Main to Cebu" */
  way: string;
  goods: string[];
  who: string;
}

export function transferSaid(transfer: TransferView, branches: BranchView[]): TransferSaid {
  void [transfer, branches];
  throw new Error("Not built");
}

/** Whether the server is of a release before transfers, which has no list of them. */
export function beforeTransfers(error: unknown): boolean {
  void error;
  throw new Error("Not built");
}
