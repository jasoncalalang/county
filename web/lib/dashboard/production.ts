import type { ProductionRecordRowView, ProductionRunView } from "../api-types";

// What was made (plan PI13): what the day says of it, the form that records it and the list of it.

type DayLine = ProductionRunView["lines"][number];

/** "made 60 of 96", or null for a row nothing was made for, and for one that does not say. */
export function madeText(_line: Pick<DayLine, "made" | "quantity">): string | null {
  return "";
}

/** What the form starts with: what is left of a row to make, nothing when that is nothing. */
export function leftToMake(_line: Pick<DayLine, "left">): string {
  return "";
}

/** Whether what was made of a row can be recorded: not in a unit its product no longer has. */
export function canBeMade(_line: Pick<DayLine, "made" | "variantId">): boolean {
  return false;
}

/** What the ingredients of the day are for: an API release before runs counts what is made too. */
export function neededFor(_run: Pick<ProductionRunView, "lines">): string {
  return "";
}

/** Whether the server is of a release before runs, which has no list of them. */
export function beforeRuns(_error: unknown): boolean {
  return false;
}

/** A line of the list: what was made, for which day and by whom. */
export function madeLine(_run: ProductionRecordRowView): { what: string; forDay: string | null; who: string } {
  return { what: "", forDay: null, who: "" };
}
