import type { LotCorrectionInput, ProductionRecordInput, ProductionRecordRowView, ProductionRunView, ProductView, RecipeView } from "../api-types";
import { formatShortDate } from "../format";
import { lineName } from "../items";
import { auditActor } from "./audit";
import { hasStatus } from "./errors";
import type { RecipeRow } from "./recipes";
import type { Read } from "./stock-forms";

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

/** A line of the form. While it follows, what was used is what the recipe takes for what was made. */
export interface MadeRow extends RecipeRow {
  follows?: true;
}

export interface MadeDraft {
  produced: string;
  rows: MadeRow[];
}

/** Messages by the field they are under: those of a row by its key, and `form` for the rest. */
export interface MadeErrors {
  produced?: string;
  code?: string;
  expiresOn?: string;
  rows?: Record<number, { ingredient?: string; used?: string }>;
  form?: string;
}

type Unkeyed<T> = Omit<T, "idempotencyKey">;

/** What is always said under the fields of the lot: with 50 lots in stock no other may be made. */
export const LOT_HINT = "";

/** Whether what is made of it enters a lot. */
export function namesALot(_recipe: Pick<RecipeView, "tracked" | "lotsTracked">): boolean {
  return false;
}

/** The form for so much of a variant: a line for everything its recipe takes. */
export function madeDraft(_recipe: RecipeView, produced: string): MadeDraft {
  return { produced, rows: [] };
}

/** The form for another quantity: the lines that follow it have what the recipe takes for it. */
export function withProduced(draft: MadeDraft, _recipe: RecipeView, _produced: string): MadeDraft {
  return draft;
}

/** The form with what was typed as used on a line, which no longer follows what was made. */
export function withUsed(draft: MadeDraft, _key: number, _quantity: string): MadeDraft {
  return draft;
}

/** What the kitchen should know of a line before it saves, or null: it is never a reason not to. */
export function shortage(_row: MadeRow, _recipe: RecipeView): string | null {
  return null;
}

/** What a save will add to the stock and take from it, of what is tracked. */
export function stockChanges(_draft: MadeDraft, _recipe: RecipeView, _products: ProductView[]): string[] {
  return [];
}

/** What a run is besides what the form holds: the day it is for, and what names its lot when it has one. */
export interface MadeOf {
  forDate?: string;
  lot?: Read<LotCorrectionInput>;
}

/** Reads the form into a request, or the messages for the fields that do not check. */
export function readMade(_draft: MadeDraft, _recipe: RecipeView, _of: MadeOf = {}): { ok: true; input: Unkeyed<ProductionRecordInput> } | { ok: false; errors: MadeErrors } {
  return { ok: false, errors: {} };
}
