import type { BranchView, LotCorrectionInput, ProductionRecordInput, ProductionRecordRowView, ProductionRecordView, ProductionRunView, ProductView, RecipeView } from "../api-types";
import { formatShortDate } from "../format";
import { lineName } from "../items";
import { auditActor } from "./audit";
import type { Verbs } from "./api";
import { atBranchText } from "./branches";
import { sendSave } from "./conflicts";
import { fieldErrors, hasStatus, isUnanswered, unexpectedFailure } from "./errors";
import { underRow } from "./form-rows";
import { lotName } from "./lots";
import { listPath, type Get } from "./paging";
import { CHOOSE_INGREDIENT, GOODS_GONE, ingredientOf, needed, quantityMessage, readQuantity, recipeAt, type RecipeRow } from "./recipes";
import { amountMessage, overtaken, readAmount, type Read, type SaveKey } from "./stock-forms";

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

/** What the form starts with, and what it says was made already. */
export interface StartsWith {
  produced: string;
  made: string | null;
}

const NOTHING_LEFT: StartsWith = { produced: "", made: null };

/** What is left to make of a variant at the branch it is made at, as the day has it now, whatever the page behind the form still shows. */
export async function startOf(get: Get, variantId: number, forDate?: string, branchId?: number): Promise<StartsWith> {
  if (!forDate) return NOTHING_LEFT;
  const { lines } = await get<ProductionRunView>(listPath("/production-run", { date: forDate, branchId }));
  const row = lines.find((line) => line.variantId === variantId && canBeMade(line));
  return row ? { produced: leftToMake(row), made: madeText(row) } : NOTHING_LEFT;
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
export function madeLine(run: ProductionRecordRowView, branches: BranchView[] = []): { what: string; forDay: string | null; who: string } {
  return {
    what: atBranchText(`${run.produced} ${run.unitName} ${lineName(run.productName, run.variantLabel)}`, branches, run),
    forDay: run.forDate && `for ${formatShortDate(run.forDate)}`,
    who: auditActor(run),
  };
}

/** What went in of an ingredient, beside what the recipe took for as much: "planned 20 kg, used 18 kg". */
export function usedText({ planned, used, unitName }: ProductionRecordView["lines"][number], run: Pick<ProductionRecordView, "yield">): string {
  const went = `used ${used} ${unitName}`;
  return run.yield === null ? went : `planned ${planned} ${unitName}, ${went}`;
}

/** The lot what was made entered, by its name then; null for goods without lots. */
export function madeLot({ lotCode, expiresOn }: Pick<ProductionRecordView, "lotCode" | "expiresOn">): string | null {
  return lotCode || expiresOn ? lotName({ code: lotCode, expiresOn }) : null;
}

/** Everything that can be made: each variant in use, with its product, which its recipe is read by. */
export function madeChoices(products: ProductView[]): { productId: number; variantId: number; name: string }[] {
  return products
    .filter(({ active }) => active)
    .flatMap(({ id: productId, name, variants = [] }) => variants.filter(({ active }) => active).map(({ id, label }) => ({ productId, variantId: id, name: lineName(name, label) })));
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

/** What a run is besides what the form holds: the day it is for, where it is made, and what names its lot when it has one. */
export interface MadeOf {
  forDate?: string;
  /** Where it is made: none for an API release before branches. */
  branchId?: number;
  lot?: Read<LotCorrectionInput>;
}

/** Reads the form into a request, or the messages for the fields that do not check. */
export function readMade(draft: MadeDraft, recipe: RecipeView, { forDate, branchId, lot }: MadeOf = {}): { ok: true; input: Unkeyed<ProductionRecordInput> } | { ok: false; errors: MadeErrors } {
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
  return { ok: true, input: { variantId: recipe.variantId, branchId, produced, forDate, lotCode, expiresOn, lines } };
}

/** What a press of Save came to: after a conflict the recipe as it is now, whose figures are then shown. */
export type RunSave = { kind: "saved"; run: ProductionRecordView } | { kind: "changed"; recipe: RecipeView; message: string } | { kind: "refused"; errors: MadeErrors };

const MAY_BE_KEPT = "An earlier save may have gone through: close this and see what was made before saving again.";

/** Records what was made under the dialog's key, which ends once it is known what it saved. */
export async function saveRun(api: Pick<Verbs, "get" | "post">, key: SaveKey, shown: RecipeView, draft: MadeDraft, input: Unkeyed<ProductionRecordInput>): Promise<RunSave> {
  const outcome = await sendSave(() => sendRun(api, key, input), {
    again: () => recipeAt(api.get, shown.productId, shown.variantId, input.branchId),
    over: () => null,
    moved: (now) => movedSince(shown, now),
    rule: (sentence) => (key.mayBeSaved() ? `${sentence}. ${MAY_BE_KEPT}` : sentence),
  });
  if (outcome.kind === "failed") return { kind: "refused", errors: runFailure(outcome.error, shown, draft) };
  key.settled();
  return outcome.kind === "saved" ? { kind: "saved", run: outcome.result } : { kind: "changed", recipe: outcome.now, message: outcome.message };
}

async function sendRun(api: Pick<Verbs, "post">, key: SaveKey, input: Unkeyed<ProductionRecordInput>): Promise<ProductionRecordView> {
  try {
    const run = await api.post<ProductionRecordView>("/production-runs", { ...input, idempotencyKey: key.current() });
    // A body that was cut off is read as {}. The next press gets the whole answer, under the same key.
    if (!run.id) throw new Error("The answer does not hold the run");
    return run;
  } catch (error) {
    if (isUnanswered(error)) key.unanswered();
    throw error;
  }
}

/** What there is now of the ingredients of which the form showed another figure. */
function movedSince(shown: RecipeView, now: RecipeView): string | null {
  const figures = now.lines.flatMap((line) => {
    const before = shown.lines.find(({ ingredientVariantId }) => ingredientVariantId === line.ingredientVariantId);
    if (!before || (before.onHand === line.onHand && before.expired === line.expired)) return [];
    return [`${lineName(line.productName, line.variantLabel)} ${line.onHand ?? "not tracked"}${line.expired ? ` (${line.expired} expired)` : ""}`];
  });
  return figures.length ? overtaken(`On hand is now ${figures.join(", ")}`) : null;
}

/** `lines[2].used`: the lines of the request are the rows of the form, in their order. */
const LINE_FIELD = /^lines\[(\d+)\]\.(used|ingredientVariantId)$/;

/** What a refused save shows. */
function runFailure(error: unknown, shown: RecipeView, { rows }: MadeDraft): MadeErrors {
  if (hasStatus(error, 404)) return { form: GOODS_GONE };
  const fields = fieldErrors(error);
  if (!fields) {
    const form = unexpectedFailure(error);
    return form ? { form } : {};
  }
  const errors: MadeErrors = {};
  for (const [name, message] of Object.entries(fields)) {
    const [, index, of] = LINE_FIELD.exec(name) ?? [];
    const row = rows[Number(index)];
    if (row) errors.rows = underRow(errors.rows, row.key, of === "used" ? "used" : "ingredient", message);
    else if (name === "produced") errors.produced = message;
    else if (name === "lotCode" && namesALot(shown)) errors.code = message;
    else if (name === "expiresOn" && namesALot(shown)) errors.expiresOn = message;
    else errors.form ??= message;
  }
  return errors;
}

/** What the day's page is of on paper: the business, the date, and the branch it is of when it is of one. */
export function printedDay(business: string, day: string | null, at: BranchView | null): string {
  return [business, at?.name, "Production run", day].filter(Boolean).join(" · ");
}
