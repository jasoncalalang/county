import type { ProductView, RecipeInput, RecipeView } from "../api-types";

// What a variant is made of (plan PI13): the recipe form, what a refusal of it says, and what the
// day takes of each ingredient.

/** The most ingredients a recipe has. */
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

/** Messages by the field they are under: those of a row by its key, and `form` for the rest. */
export interface RecipeErrors {
  yield?: string;
  lines?: string;
  rows?: Record<number, { ingredient?: string; quantity?: string }>;
  form?: string;
}

/** Where the recipe of a variant is read, saved and removed. */
export function recipePath(productId: number, variantId: number): string {
  void [productId, variantId];
  return "";
}

/** What the variant can be made of: every variant in use but itself. */
export function ingredientsFor(products: ProductView[], madeVariantId: number): Ingredient[] {
  void [products, madeVariantId];
  return [];
}

/** The form of a recipe as it is stored, with a first line to fill in when there is none. */
export function recipeDraft(recipe: RecipeView): RecipeDraft {
  void recipe;
  return { yield: "", rows: [] };
}

/** The form with one more line; the same when it has as many as a recipe may. */
export function withRow(draft: RecipeDraft): RecipeDraft {
  return draft;
}

export function withoutRow(draft: RecipeDraft, key: number): RecipeDraft {
  void key;
  return draft;
}

export function withChange(draft: RecipeDraft, key: number, change: Partial<Omit<RecipeRow, "key">>): RecipeDraft {
  void [key, change];
  return draft;
}

/** What a line offers: what no other line has taken, and its own although that is no longer in use. */
export function choicesFor(draft: RecipeDraft, key: number, ingredients: Ingredient[]): Ingredient[] {
  void [draft, key];
  return ingredients;
}

/** Reads the form into a request, or the messages for the fields that do not check. */
export function readRecipe(draft: RecipeDraft, made: Pick<RecipeView, "fractional">): { ok: true; input: RecipeInput } | { ok: false; errors: RecipeErrors } {
  void [draft, made, MAX_ROWS];
  return { ok: false, errors: {} };
}

/** What a refused save or removal shows. */
export function recipeFailure(error: unknown, draft: RecipeDraft): RecipeErrors {
  void [error, draft];
  return {};
}
