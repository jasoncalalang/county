import type { BranchInput, BranchView } from "../api-types";
import type { Verbs } from "./api";

// The dialogs that add, change and close a branch (plan PI15): what each reads and sends.

export type BranchErrors = Partial<Record<"name" | "cutoff" | "deliveryDays" | "form", string>>;
type Read<T> = { ok: true; input: T } | { ok: false; errors: BranchErrors };
export type BranchSave = { ok: true; branch: BranchView } | { ok: false; errors: BranchErrors };

/* eslint-disable @typescript-eslint/no-unused-vars */
const notBuilt = (): never => {
  throw new Error("Not built");
};
export const readNewBranchForm = (data: FormData): Read<Pick<BranchInput, "name">> => notBuilt();
export const readBranchForm = (data: FormData): Read<BranchInput> => notBuilt();
export const addBranch = async (api: Pick<Verbs, "post">, input: Pick<BranchInput, "name">): Promise<BranchSave> => notBuilt();
export const changeBranch = async (api: Pick<Verbs, "put">, id: number, input: BranchInput): Promise<BranchSave> => notBuilt();
export const closeBranch = async (api: Pick<Verbs, "post">, id: number): Promise<BranchSave> => notBuilt();
