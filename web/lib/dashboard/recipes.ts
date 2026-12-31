import type { BranchView, ProductionIngredientView, ProductionRunView, ProductView, RecipeInput, RecipeLineView, RecipeView } from "../api-types";
import { lineName } from "../items";
import { takesFractions } from "../quantity";
import { branchChoices } from "./branches";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";
import { listPath, type Get } from "./paging";
import { amountMessage, readAmount } from "./stock-forms";

// What a variant is made of (plan PI13): the recipe form, what a refusal of it says, and what the
// day takes of each ingredient.

/** The most ingredients a recipe has, and what was made is sent with. */
const MAX_ROWS = 30;

/** A variant that a recipe can take. */
export interface Ingredient {
  variantId: number;
  /** "Flour · Brown" */
  name: string;
  unit: string;
  fractional: boolean;
  active: boolean;
}

/** One line of the form; its key stays its own while others come and go. */
export interface RecipeRow {
  key: number;
  /** Null until one is chosen. */
  ingredient: Ingredient | null;
  quantity: string;
}

export interface RecipeDraft {
  yield: string;
  rows: RecipeRow[];
}

/** A form with lines of ingredients: a recipe, or what was made. */
interface WithRows {
  rows: RecipeRow[];
}

/** Messages by the field they are under: those of a row by its key, and `form` for the rest. */
export interface RecipeErrors {
  yield?: string;
  lines?: string;
  rows?: Record<number, { ingredient?: string; quantity?: string }>;
  form?: string;
}

/** Where the recipe of a variant is read, saved and removed. */
export function recipePath(productId: number, variantId: number): string {
  if (![productId, variantId].every((id) => Number.isSafeInteger(id) && id > 0)) throw new RangeError("Expected positive whole numbers");
  return `/products/${productId}/variants/${variantId}/recipe`;
}

/** The recipe with what is on hand at a branch; with none named the API gives those figures only while one is open. */
export const recipeAt = (get: Get, productId: number, variantId: number, branchId?: number): Promise<RecipeView> => get<RecipeView>(listPath(recipePath(productId, variantId), { branchId }));

/** What the variant can be made of: every variant in use but itself. */
export function ingredientsFor(products: ProductView[], madeVariantId: number): Ingredient[] {
  return products
    .filter(({ active }) => active)
    .flatMap((product) =>
      (product.variants ?? [])
        .filter(({ id, active }) => active && id !== madeVariantId)
        .map(({ id, label, active }) => ({ variantId: id, name: lineName(product.name, label), unit: product.unit, fractional: takesFractions(product), active })),
    );
}

/** What a line of a recipe takes, as a form holds it. */
export const ingredientOf = (line: RecipeLineView): Ingredient => ({
  variantId: line.ingredientVariantId,
  name: lineName(line.productName, line.variantLabel),
  unit: line.unitName,
  fractional: line.fractional,
  active: line.active,
});

/** The form of a recipe as it is stored, with a first line to fill in when there is none. */
export function recipeDraft(recipe: RecipeView): RecipeDraft {
  const stored = {
    yield: recipe.yield === null ? "" : String(recipe.yield),
    rows: recipe.lines.map((line, key) => ({ key, ingredient: ingredientOf(line), quantity: String(line.quantity) })),
  };
  return stored.rows.length ? stored : withRow(stored);
}

/** The form with one more line; the same when it has as many as one may. */
export function withRow<D extends WithRows>(draft: D): D {
  if (draft.rows.length >= MAX_ROWS) return draft;
  const key = Math.max(-1, ...draft.rows.map((row) => row.key)) + 1;
  return { ...draft, rows: [...draft.rows, { key, ingredient: null, quantity: "" }] };
}

export function withoutRow<D extends WithRows>(draft: D, key: number): D {
  return { ...draft, rows: draft.rows.filter((row) => row.key !== key) };
}

export function withChange<D extends WithRows>(draft: D, key: number, change: Partial<Omit<RecipeRow, "key">>): D {
  return { ...draft, rows: draft.rows.map((row) => (row.key === key ? { ...row, ...change } : row)) };
}

/** What a line offers: what no other line has taken, and its own although that is no longer in use. */
export function choicesFor(draft: WithRows, key: number, ingredients: Ingredient[]): Ingredient[] {
  const taken = new Set(draft.rows.filter((row) => row.key !== key).map((row) => row.ingredient?.variantId));
  const own = draft.rows.find((row) => row.key === key)?.ingredient;
  const free = ingredients.filter(({ variantId }) => !taken.has(variantId));
  return own && !free.some(({ variantId }) => variantId === own.variantId) ? [...free, own] : free;
}

export const CHOOSE_INGREDIENT = "Choose an ingredient.";

/** Null for what does not read, and 0 is no quantity either. */
export const readQuantity = (text: string, fractional: boolean) => readAmount(text.trim(), fractional);
export const quantityMessage = (fractional: boolean) => amountMessage(fractional, fractional ? "0.001" : "1");

/** Reads the form into a request, or the messages for the fields that do not check. */
export function readRecipe(draft: RecipeDraft, made: Pick<RecipeView, "fractional">): { ok: true; input: RecipeInput } | { ok: false; errors: RecipeErrors } {
  const errors: RecipeErrors = {};
  const makes = readQuantity(draft.yield, made.fractional);
  if (!makes) errors.yield = quantityMessage(made.fractional);
  if (draft.rows.length === 0) errors.lines = `Use 1 to ${MAX_ROWS} ingredients.`;
  const lines = draft.rows.flatMap(({ key, ingredient, quantity }) => {
    const taken = ingredient && readQuantity(quantity, ingredient.fractional);
    if (ingredient && taken) return [{ ingredientVariantId: ingredient.variantId, quantity: taken }];
    // Without its ingredient a quantity cannot be judged.
    const error = ingredient ? { quantity: quantityMessage(ingredient.fractional) } : { ingredient: CHOOSE_INGREDIENT };
    errors.rows = { ...errors.rows, [key]: error };
    return [];
  });
  return makes && Object.keys(errors).length === 0 ? { ok: true, input: { yield: makes, lines } } : { ok: false, errors };
}

/** `lines[2].quantity`: the lines of the request are the rows of the form, in their order. */
const LINE_FIELD = /^lines\[(\d+)\]\.(quantity|ingredientVariantId)$/;

export const GOODS_GONE = "This product or an ingredient no longer exists.";

/** What a refused save or removal shows. */
export function recipeFailure(error: unknown, draft: RecipeDraft): RecipeErrors {
  if (hasStatus(error, 404)) return { form: GOODS_GONE };
  const fields = fieldErrors(error);
  if (!fields) {
    const form = unexpectedFailure(error);
    return form ? { form } : {};
  }
  const errors: RecipeErrors = {};
  for (const [field, message] of Object.entries(fields)) {
    const [, index, of] = LINE_FIELD.exec(field) ?? [];
    const row = draft.rows[Number(index)];
    if (row) errors.rows = { ...errors.rows, [row.key]: { ...errors.rows?.[row.key], [of === "quantity" ? "quantity" : "ingredient"]: message } };
    else if (field === "yield" || field === "lines") errors[field] = message;
    else errors.form ??= message;
  }
  return errors;
}

/** Why a recipe could not be read: an API release before recipes, which has no such path, or anything else. */
export function recipeLoadFailure(error: unknown): "unavailable" | "retry" {
  return hasStatus(error, 404) ? "unavailable" : "retry";
}

const thousandths = (quantity: number) => BigInt(Math.round(quantity * 1000));

/**
 * What making this much takes of an ingredient of which a batch of the yield takes so much, as the API
 * works it out: once, half up to three decimals, or up to the next whole number for a unit that is whole.
 */
export function needed(quantity: number, made: number, makes: number, fractional: boolean): number {
  const taken = thousandths(quantity) * thousandths(made);
  const batch = thousandths(makes);
  const [two, thousand] = [BigInt(2), BigInt(1000)];
  if (fractional) return Number((two * taken + batch) / (two * batch)) / 1000;
  const unit = batch * thousand;
  return Number((taken + unit - BigInt(1)) / unit);
}

/** "15 on hand, 4 expired", or null for what is not tracked. */
export function stockText({ onHand, expired }: { onHand?: number | null; expired?: number | null }): string | null {
  if (onHand === null || onHand === undefined) return null;
  return expired ? `${onHand} on hand, ${expired} expired` : `${onHand} on hand`;
}

/** "needs 20 kg, 15 on hand, short by 5"; only what is needed when the day is of every branch, and so of no stock. */
export function ingredientText(ingredient: ProductionIngredientView, everyBranch = false): string {
  const { unit, needed, shortBy } = ingredient;
  const stock = stockText(ingredient) ?? (everyBranch ? null : "not tracked");
  return [`needs ${needed} ${unit}`, stock, shortBy ? `short by ${shortBy}` : null].filter(Boolean).join(", ");
}

/** What the day takes, with the rows still to make that it leaves out for want of a recipe; null when there is nothing to show. */
export function ingredientsOfDay({ ingredients, lines }: ProductionRunView): { needs: ProductionIngredientView[]; without: string[] } | null {
  if (!ingredients?.length) return null;
  const uncounted = lines.filter(({ recipe, left }) => !recipe && left !== 0);
  return { needs: ingredients, without: uncounted.map(({ productName, variantLabel }) => lineName(productName, variantLabel)) };
}

/** What the day says in place of its stock while it is of every branch; null when its figures are of one. */
export function chooseFirst(branches: BranchView[], at: BranchView | null): string | null {
  return at === null && branchChoices(branches).length > 1 ? "Choose a branch to see what is on hand and what is short." : null;
}
