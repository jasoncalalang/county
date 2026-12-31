import type { BranchView } from "../api-types";
import type { Get } from "./paging";

// The branches of the business (plan PI15): when a screen names them, and which.

export interface BranchChoice {
  id: number;
  label: string;
}

/* eslint-disable @typescript-eslint/no-unused-vars */
const notBuilt = (): never => {
  throw new Error("Not built");
};
export const readBranches = async (get: Get): Promise<BranchView[]> => notBuilt();
export const showBranches = (branches: BranchView[]): boolean => notBuilt();
export const chosenBranch = (branches: BranchView[], text: string | null): BranchView | null => notBuilt();
export const branchLabel = (branches: BranchView[], of: { branchId?: number | null }): string | null => notBuilt();
export const branchFilters = (branches: BranchView[]): BranchChoice[] => notBuilt();
export const branchChoices = (branches: BranchView[]): BranchChoice[] => notBuilt();
export const startingBranch = (branches: BranchView[], on?: BranchView | null): string => notBuilt();
export const pickBranch = (branches: BranchView[], text?: string | null): { branchId?: number } | null => notBuilt();
