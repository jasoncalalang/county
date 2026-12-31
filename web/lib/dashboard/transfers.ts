import type { BranchView, TransferView } from "../api-types";
import { auditActor } from "./audit";
import { branchLabel, OTHER_BRANCH } from "./branches";
import { hasStatus } from "./errors";
import { movedLot } from "./lots";
import { stockName } from "./stock";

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
  const called = (branchId: number) => branchLabel(branches, { branchId }) ?? OTHER_BRANCH;
  return {
    way: `From ${called(transfer.fromBranchId)} to ${called(transfer.toBranchId)}`,
    goods: transfer.lines.map((line) => {
      const lot = movedLot({ lotId: line.lotId, lotCode: line.lotCode, lotExpiresOn: line.expiresOn });
      return `${line.quantity} ${line.unitName} ${stockName(line)}${lot ? `: ${lot}` : ""}`;
    }),
    who: auditActor(transfer),
  };
}

/** Whether the server is of a release before transfers, which has no list of them. */
export const beforeTransfers = (error: unknown): boolean => hasStatus(error, 404);
