import type { LotCorrectionInput, ProductionRecordInput, ProductionRecordRowView, ProductionRecordView, ProductionRunView, ProductView, RecipeView } from "../api-types";
import { formatShortDate } from "../format";
import { lineName } from "../items";
import { auditActor } from "./audit";
import type { Verbs } from "./api";
import { hasStatus } from "./errors";
import { CHOOSE_INGREDIENT, ingredientOf, needed, quantityMessage, readQuantity, type RecipeRow } from "./recipes";
import { amountMessage, readAmount, type Read, type SaveKey } from "./stock-forms";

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
export const LOT_HINT = "A lot this product already has is found by its code and date.";

/** Whether what is made of it enters a lot. */
export function namesALot({ tracked, lotsTracked }: Pick<RecipeView, "tracked" | "lotsTracked">): boolean {
  return tracked === true && lotsTracked === true;
}

/** The line of the recipe a row is of: none for an ingredient the recipe lacks. */
const lineOf = ({ ingredient }: MadeRow, recipe: RecipeView) => recipe.lines.find(({ ingredientVariantId }) => ingredientVariantId === ingredient?.variantId);

/** The form for so much of a variant: a line for everything its recipe takes. */
export function madeDraft(recipe: RecipeView, produced: string): MadeDraft {
  const rows = recipe.lines.map((line, key): MadeRow => ({ key, ingredient: ingredientOf(line), quantity: "", follows: true }));
  return withProduced({ produced, rows }, recipe, produced);
}

/** The form for another quantity: the lines that follow it have what the recipe takes for it. */
export function withProduced(draft: MadeDraft, recipe: RecipeView, produced: string): MadeDraft {
  const made = readQuantity(produced, recipe.fractional);
  const taken = (row: MadeRow) => {
    const line = lineOf(row, recipe);
    return made && recipe.yield && line ? String(needed(line.quantity, made, recipe.yield, line.fractional)) : "";
  };
  return { produced, rows: draft.rows.map((row) => (row.follows ? { ...row, quantity: taken(row) } : row)) };
}

/** The form with what was typed as used on a line, which no longer follows what was made. */
export function withUsed(draft: MadeDraft, key: number, quantity: string): MadeDraft {
  return { ...draft, rows: draft.rows.map((row) => (row.key === key ? { key, ingredient: row.ingredient, quantity } : row)) };
}

const usedOf = ({ ingredient, quantity }: MadeRow) => ingredient && readAmount(quantity.trim(), ingredient.fractional);
const rounded = (quantity: number) => Math.round(quantity * 1000) / 1000;

/** What the kitchen should know of a line before it saves, or null: it is never a reason not to. */
export function shortage(row: MadeRow, recipe: RecipeView): string | null {
  const line = lineOf(row, recipe);
  const used = usedOf(row);
  if (!line || !used || typeof line.onHand !== "number") return null;
  const expired = line.expired ?? 0;
  const usable = rounded(line.onHand - expired);
  if (used <= usable) return null;
  const aside = expired ? ` (${expired} more ${expired === 1 ? "is expired and is" : "are expired and are"} not taken)` : "";
  return `${lineName(line.productName, line.variantLabel)}: ${usable} on hand${aside}, this takes ${used}: ${rounded(used - usable)} short`;
}

/** What a save will add to the stock and take from it, of what is tracked. */
export function stockChanges(draft: MadeDraft, recipe: RecipeView, products: ProductView[]): string[] {
  const made = readQuantity(draft.produced, recipe.fractional);
  const isTracked = (row: MadeRow) =>
    lineOf(row, recipe)?.tracked ?? products.some(({ stockTracked, variants }) => stockTracked && variants?.some(({ id }) => id === row.ingredient?.variantId));
  const taken = draft.rows.flatMap((row) => {
    const used = usedOf(row);
    return used && isTracked(row) ? [`-${used} ${row.ingredient?.unit} ${row.ingredient?.name}`] : [];
  });
  return made && recipe.tracked ? [`+${made} ${recipe.unitName} ${lineName(recipe.productName, recipe.variantLabel)}`, ...taken] : taken;
}

/** What a run is besides what the form holds: the day it is for, and what names its lot when it has one. */
export interface MadeOf {
  forDate?: string;
  lot?: Read<LotCorrectionInput>;
}

/** Reads the form into a request, or the messages for the fields that do not check. */
export function readMade(draft: MadeDraft, recipe: RecipeView, { forDate, lot }: MadeOf = {}): { ok: true; input: Unkeyed<ProductionRecordInput> } | { ok: false; errors: MadeErrors } {
  const errors: MadeErrors = lot && !lot.ok ? { ...lot.errors } : {};
  const produced = readQuantity(draft.produced, recipe.fractional);
  if (!produced) errors.produced = quantityMessage(recipe.fractional);
  const lines = draft.rows.flatMap((row) => {
    const { key, ingredient } = row;
    const used = usedOf(row);
    if (ingredient && used !== null) return [{ ingredientVariantId: ingredient.variantId, used }];
    // What follows a quantity that does not read is not wrong itself.
    if (row.follows && !produced) return [];
    const error = ingredient ? { used: amountMessage(ingredient.fractional, "0") } : { ingredient: CHOOSE_INGREDIENT };
    errors.rows = { ...errors.rows, [key]: error };
    return [];
  });
  if (!produced || Object.keys(errors).length > 0) return { ok: false, errors };
  const { code: lotCode, expiresOn } = lot?.ok ? lot.input : {};
  return { ok: true, input: { variantId: recipe.variantId, produced, forDate, lotCode, expiresOn, lines } };
}

/** What a press of Save came to: after a conflict the recipe as it is now, whose figures are then shown. */
export type RunSave = { kind: "saved"; run: ProductionRecordView } | { kind: "changed"; recipe: RecipeView; message: string } | { kind: "refused"; errors: MadeErrors };

/** Records what was made under the dialog's key, which ends once it is known what it saved. */
export async function saveRun(_api: Pick<Verbs, "get" | "post">, _key: SaveKey, _shown: RecipeView, _draft: MadeDraft, _input: Unkeyed<ProductionRecordInput>): Promise<RunSave> {
  return { kind: "refused", errors: {} };
}
