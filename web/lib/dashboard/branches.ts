import type { BranchView, BusinessView } from "../api-types";
import { hasStatus } from "./errors";
import type { Get } from "./paging";

// The branches of the business (plan PI15): when a screen names them, and which. While there is one
// no screen says the word, and an API release before branches has none to name.

/** A record that is at a branch: none from an older API release, null for one of the whole business. */
interface AtBranch {
  branchId?: number | null;
}

/** One choice of a select of branches. */
export interface BranchChoice {
  id: number;
  label: string;
}

/** Every branch, closed ones too, by id; nothing on a 404, from an API release before branches. */
export async function readBranches(get: Get): Promise<BranchView[]> {
  try {
    return await get<BranchView[]>("/branches");
  } catch (error) {
    if (hasStatus(error, 404)) return [];
    throw error;
  }
}

/** Whether a screen names branches at all: two in all, since a closed one still has its history. */
export const showBranches = (branches: BranchView[]): boolean => branches.length > 1;

/** The branch a screen is filtered by, from its address; null for every one, and for an id that is not the business's. */
export function chosenBranch(branches: BranchView[], text: string | null): BranchView | null {
  return (showBranches(branches) && branches.find(({ id }) => String(id) === text)) || null;
}

/** The name of the branch a record is at, or null while there is nothing to tell apart. */
export function branchLabel(branches: BranchView[], { branchId }: AtBranch): string | null {
  return (showBranches(branches) && branches.find(({ id }) => id === branchId)?.name) || null;
}

/** "Tocino at Cebu", or the text alone. */
export function atBranchText(text: string, branches: BranchView[], of: AtBranch): string {
  const label = branchLabel(branches, of);
  return label ? `${text} at ${label}` : text;
}

const choicesOf = (branches: BranchView[], offered: BranchView[]): BranchChoice[] =>
  showBranches(branches) ? offered.map(({ id, name, active }) => ({ id, label: active ? name : `${name} (closed)` })) : [];

/** What a list can be filtered by: a closed branch's history is read there. Nothing while there is one. */
export const branchFilters = (branches: BranchView[]): BranchChoice[] => choicesOf(branches, branches);

const openOf = (branches: BranchView[]): BranchView[] => branches.filter(({ active }) => active);

/** Where something new can be put. Nothing while there is one branch, and no choice. */
export const branchChoices = (branches: BranchView[]): BranchChoice[] => choicesOf(branches, openOf(branches));

/** What a select of a branch starts as: the one the screen is on, or the only open one, else nothing. */
export function startingBranch(branches: BranchView[], on?: BranchView | null): string {
  const open = openOf(branches);
  const start = open.find(({ id }) => id === on?.id) ?? (open.length === 1 ? open[0] : null);
  return start ? String(start.id) : "";
}

export const CHOOSE_BRANCH = "Choose a branch.";

/**
 * The branch in the body of something new: the one there is, or the open one that was chosen, and
 * null until one is. An API release before branches is told none.
 */
export function pickBranch(branches: BranchView[], text?: string | null): { branchId?: number } | null {
  if (branches.length === 0) return {};
  const branch = showBranches(branches) ? openOf(branches).find(({ id }) => String(id) === text) : branches[0];
  return branch ? { branchId: branch.id } : null;
}

/** The days and the cut-off a screen goes by. */
export type Calendar = Pick<BusinessView, "deliveryDays"> & { cutoff: string | null };

/* eslint-disable @typescript-eslint/no-unused-vars */
const notBuilt = (): never => {
  throw new Error("Not built");
};
export const keepBranch = (branches: BranchView[], saved: BranchView): BranchView[] => notBuilt();
export const businessAfter = (business: BusinessView, saved: BranchView): BusinessView => notBuilt();
export const branchesAfter = (branches: BranchView[], business: Pick<BusinessView, "cutoff" | "deliveryDays">): BranchView[] => notBuilt();
export const calendarOf = (branches: BranchView[], chosen: BranchView | null, business: Pick<BusinessView, "cutoff" | "deliveryDays">): Calendar => notBuilt();
export const calendarAt = (branches: BranchView[], of: AtBranch, business: Pick<BusinessView, "cutoff" | "deliveryDays">): Calendar => notBuilt();
