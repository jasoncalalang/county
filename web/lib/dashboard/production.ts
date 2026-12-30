import type { ProductionRecordRowView, ProductionRunView } from "../api-types";
import { formatShortDate } from "../format";
import { lineName } from "../items";
import { auditActor } from "./audit";
import { hasStatus } from "./errors";

// What was made (plan PI13): what the day says of it, the form that records it and the list of it.

type DayLine = ProductionRunView["lines"][number];

/** "made 60 of 96", or null for a row nothing was made for, and for one that does not say. */
export function madeText({ made, quantity }: Pick<DayLine, "made" | "quantity">): string | null {
  return made ? `made ${made} of ${quantity}` : null;
}

/** What the form starts with: what is left of a row to make, nothing when that is nothing. */
export function leftToMake({ left }: Pick<DayLine, "left">): string {
  return left ? String(left) : "";
}

/** Whether what was made of a row can be recorded: not in a unit its product no longer has. */
export function canBeMade({ made, variantId }: Pick<DayLine, "made" | "variantId">): boolean {
  return typeof made === "number" && variantId !== undefined;
}

/** What the ingredients of the day are for: an API release before runs counts what is made too. */
export function neededFor({ lines }: Pick<ProductionRunView, "lines">): string {
  return lines.some(({ made }) => made !== undefined) ? "Ingredients for what is left to make" : "Ingredients for everything above";
}

/** Whether the server is of a release before runs, which has no list of them. */
export const beforeRuns = (error: unknown): boolean => hasStatus(error, 404);

/** A line of the list: what was made, for which day and by whom. */
export function madeLine(run: ProductionRecordRowView): { what: string; forDay: string | null; who: string } {
  return {
    what: `${run.produced} ${run.unitName} ${lineName(run.productName, run.variantLabel)}`,
    forDay: run.forDate && `for ${formatShortDate(run.forDate)}`,
    who: auditActor(run),
  };
}
