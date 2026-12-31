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

/** What a branch is called that is none of those that were read: one was added since. */
export const OTHER_BRANCH = "another branch";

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

/** The branches once one is saved: in its place, or a new one at the end. */
export function keepBranch(branches: BranchView[], saved: BranchView): BranchView[] {
  const held = branches.some(({ id }) => id === saved.id);
  return held ? branches.map((branch) => (branch.id === saved.id ? saved : branch)) : [...branches, saved];
}

type Days = Pick<BusinessView, "cutoff" | "deliveryDays">;

/** The business once a branch is saved: its cut-off and days are its first branch's. */
export function businessAfter<B extends Days>(business: B, { first, cutoff, deliveryDays }: BranchView): B {
  return first ? { ...business, cutoff, deliveryDays } : business;
}

/** The branches once the business is saved, for the same reason. */
export function branchesAfter(branches: BranchView[], { cutoff, deliveryDays }: Days): BranchView[] {
  return branches.map((branch) => (branch.first ? { ...branch, cutoff, deliveryDays } : branch));
}

/** The days and the cut-off a screen goes by: no cut-off when it shows branches that have each their own. */
export type Calendar = Pick<BusinessView, "deliveryDays"> & { cutoff: string | null };

/** The chosen branch's calendar; with none chosen, every day that some open branch delivers. */
export function calendarOf(branches: BranchView[], chosen: BranchView | null, business: Days): Calendar {
  if (!showBranches(branches)) return { cutoff: business.cutoff, deliveryDays: business.deliveryDays };
  if (chosen) return { cutoff: chosen.cutoff, deliveryDays: chosen.deliveryDays };
  const days = new Set(openOf(branches).flatMap(({ deliveryDays }) => deliveryDays));
  return { cutoff: null, deliveryDays: [...days].sort((a, b) => a - b) };
}

/** The calendar of the branch a record is at. */
export function calendarAt(branches: BranchView[], { branchId }: AtBranch, business: Days): Calendar {
  return calendarOf(branches, branches.find(({ id }) => id === branchId) ?? null, business);
}

/** The branch a page of one place is of: the chosen one, else the first. Null while there is one, and nothing to say which. */
export function branchShown(branches: BranchView[], text: string | null): BranchView | null {
  return chosenBranch(branches, text) ?? (showBranches(branches) ? branches[0] : null);
}

/** Whether it is known to be closed: nothing moves there any more. */
export const isClosed = (branches: BranchView[], { branchId }: AtBranch): boolean => branches.some(({ id, active }) => id === branchId && !active);
