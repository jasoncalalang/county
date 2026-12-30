"use client";
// What one variant is made of (plan PI13): the owner writes how much a batch makes and what goes in.
import { useState } from "react";
import type { RecipeView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import {
  choicesFor,
  readRecipe,
  recipeDraft,
  recipeFailure,
  recipePath,
  withChange,
  withoutRow,
  withRow,
  type Ingredient,
  type RecipeErrors,
  type RecipeRow,
} from "@/lib/dashboard/recipes";
import { lineName } from "@/lib/items";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { useShell } from "./shell";

interface Props {
  recipe: RecipeView;
  /** What it can be made of. */
  ingredients: Ingredient[];
  /** The recipe as it is stored by now. */
  onSaved: (recipe: RecipeView) => void;
}

export function RecipeForm({ recipe, ingredients, onSaved }: Props) {
  const api = useApi();
  const { toast } = useShell();
  const [draft, setDraft] = useState(() => recipeDraft(recipe));
  const [errors, setErrors] = useState<RecipeErrors>({});
  const [busy, setBusy] = useState(false);
  const [removing, setRemoving] = useState(false);
  const path = recipePath(recipe.productId, recipe.variantId);
  const stored = recipe.yield !== null;
  const wider = withRow(draft);

  /** Shows what is stored after a save or a removal, or what a refusal says. */
  async function send(request: () => Promise<RecipeView>, done: string) {
    setBusy(true);
    setErrors({});
    try {
      const now = await request();
      onSaved(now);
      setDraft(recipeDraft(now));
      toast(done);
    } catch (error) {
      setErrors(recipeFailure(error, draft));
    } finally {
      setBusy(false);
    }
  }

  function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readRecipe(draft, recipe);
    if (read.ok) send(() => api.put<RecipeView>(path, read.input), "Recipe saved");
    else setErrors(read.errors);
  }

  function remove() {
    setRemoving(false);
    send(async () => {
      await api.delete(path);
      return { ...recipe, yield: null, lines: [] };
    }, "Recipe removed");
  }

  return (
    <form onSubmit={submit} noValidate style={{ marginTop: 16 }}>
      <div className={ui.field}>
        <label htmlFor="recipe-yield" className={ui.label}>
          A batch makes
        </label>
        <span className={ui.recipeAmount}>
          <input
            id="recipe-yield"
            inputMode={recipe.fractional ? "decimal" : "numeric"}
            autoComplete="off"
            value={draft.yield}
            aria-invalid={Boolean(errors.yield)}
            onChange={(e) => setDraft({ ...draft, yield: e.target.value })}
          />
          <span>{recipe.unitName}</span>
        </span>
        {errors.yield && <span className={ui.fieldError}>{errors.yield}</span>}
      </div>
      <h2 className={ui.heading}>Ingredients</h2>
      <p className={ui.small}>Enter what you use, trimmings included.</p>
      <ul className={ui.recipeRows} aria-label="Ingredients">
        {draft.rows.map((row) => (
          <Row
            key={row.key}
            row={row}
            choices={choicesFor(draft, row.key, ingredients)}
            errors={errors.rows?.[row.key]}
            onChange={(change) => setDraft(withChange(draft, row.key, change))}
            onRemove={() => setDraft(withoutRow(draft, row.key))}
          />
        ))}
      </ul>
      {errors.lines && <p className={ui.fieldError}>{errors.lines}</p>}
      <button type="button" className={ui.textButton} disabled={wider === draft} onClick={() => setDraft(wider)}>
        Add ingredient
      </button>
      {errors.form && (
        <p className={ui.fieldError} role="alert">
          {errors.form}
        </p>
      )}
      <DialogActions>
        {stored && (
          <button type="button" className={ui.secondary} disabled={busy} onClick={() => setRemoving(true)}>
            Remove recipe
          </button>
        )}
        <button type="submit" className={ui.primary} disabled={busy}>
          Save recipe
        </button>
      </DialogActions>
      <Dialog open={removing} title={`Remove the recipe of ${lineName(recipe.productName, recipe.variantLabel)}?`} onClose={() => setRemoving(false)}>
        <p>The production run no longer counts what it takes.</p>
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={() => setRemoving(false)}>
            Cancel
          </button>
          <button type="button" className={ui.dangerButton} onClick={remove}>
            Remove
          </button>
        </DialogActions>
      </Dialog>
    </form>
  );
}

interface RowProps {
  row: RecipeRow;
  choices: Ingredient[];
  errors?: { ingredient?: string; quantity?: string };
  onChange: (change: Partial<RecipeRow>) => void;
  onRemove: () => void;
}

function Row({ row: { ingredient, quantity }, choices, errors, onChange, onRemove }: RowProps) {
  return (
    <li>
      <span className={ui.field}>
        <select
          aria-label="Ingredient"
          value={ingredient?.variantId ?? ""}
          aria-invalid={Boolean(errors?.ingredient)}
          onChange={(e) => onChange({ ingredient: choices.find(({ variantId }) => String(variantId) === e.target.value) ?? null })}
        >
          <option value="">Choose an ingredient</option>
          {choices.map(({ variantId, name, active }) => (
            <option key={variantId} value={variantId}>
              {active ? name : `${name} (no longer in use)`}
            </option>
          ))}
        </select>
        {errors?.ingredient && <span className={ui.fieldError}>{errors.ingredient}</span>}
      </span>
      <span className={ui.field}>
        <span className={ui.recipeAmount}>
          <input
            aria-label={ingredient ? `Quantity in ${ingredient.unit}` : "Quantity"}
            inputMode={ingredient?.fractional ? "decimal" : "numeric"}
            autoComplete="off"
            value={quantity}
            aria-invalid={Boolean(errors?.quantity)}
            onChange={(e) => onChange({ quantity: e.target.value })}
          />
          {ingredient && <span>{ingredient.unit}</span>}
        </span>
        {errors?.quantity && <span className={ui.fieldError}>{errors.quantity}</span>}
      </span>
      <button type="button" className={ui.textButton} aria-label={`Remove ${ingredient?.name ?? "this line"}`} onClick={onRemove}>
        Remove
      </button>
    </li>
  );
}
