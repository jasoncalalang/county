"use client";
// The form of what was made of a variant (plan PI13): how much, what went in and the lot it enters, with what
// is short and what the save adds to the stock and takes from it.
import { useId, useState } from "react";
import type { ProductView, RecipeView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { readCorrectForm } from "@/lib/dashboard/lot-forms";
import {
  LOT_HINT,
  madeDraft,
  madeLine,
  namesALot,
  readMade,
  saveRun,
  shortage,
  stockChanges,
  withProduced,
  withUsed,
  type MadeErrors,
  type MadeRow,
  type StartsWith,
} from "@/lib/dashboard/production";
import { choicesFor, ingredientsFor, withChange, withoutRow, withRow, type Ingredient } from "@/lib/dashboard/recipes";
import { saveKey } from "@/lib/dashboard/stock-forms";
import ui from "../../ui.module.css";
import { LotFields, unfinishedDate } from "./lot-fields";
import { useShell } from "./shell";
import { StockFormEnd } from "./stock-dialog";

interface Props {
  recipe: RecipeView;
  /** What an ingredient the recipe lacks is chosen from. */
  products: ProductView[];
  start: StartsWith;
  /** The day it is made for, if any. */
  forDate?: string;
  /** Where it is made. */
  branchId?: number;
  onClose: () => void;
}

export function MadeForm({ recipe: opened, products, start, forDate, branchId, onClose }: Props) {
  const api = useApi();
  const { branches, toast } = useShell();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const [recipe, setRecipe] = useState(opened);
  const [draft, setDraft] = useState(() => madeDraft(opened, start.produced));
  const [errors, setErrors] = useState<MadeErrors>({});
  const [changed, setChanged] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const madeId = useId();
  const ingredients = ingredientsFor(products, recipe.variantId);
  const changes = stockChanges(draft, recipe, products);
  const wider = withRow(draft);
  const byLot = namesALot(recipe);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const lot = byLot ? readCorrectForm(new FormData(form), new Date(), unfinishedDate(form)) : undefined;
    const read = readMade(draft, recipe, { forDate, branchId, lot });
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    const save = await saveRun(api, key, recipe, draft, read.input);
    setBusy(false);
    setChanged(save.kind === "changed" ? save.message : null);
    switch (save.kind) {
      case "refused":
        return setErrors(save.errors);
      case "changed":
        return setRecipe(save.recipe);
      case "saved":
        toast(`Recorded ${madeLine(save.run, branches).what}`);
        return onClose();
    }
  }

  return (
    <form onSubmit={submit} noValidate>
      <div className={ui.field}>
        <label htmlFor={madeId} className={ui.label}>
          Made in {recipe.unitName}
        </label>
        <input
          id={madeId}
          inputMode={recipe.fractional ? "decimal" : "numeric"}
          autoComplete="off"
          value={draft.produced}
          aria-invalid={Boolean(errors.produced)}
          onChange={(event) => setDraft(withProduced(draft, recipe, event.target.value))}
        />
        {errors.produced && <span className={ui.fieldError}>{errors.produced}</span>}
        {start.made && <span className={ui.small}>{start.made}</span>}
      </div>
      <h3 className={ui.label}>What went in</h3>
      <ul className={ui.recipeRows} aria-label="Ingredients">
        {draft.rows.map((row) => (
          <Used
            key={row.key}
            row={row}
            choices={choicesFor(draft, row.key, ingredients)}
            errors={errors.rows?.[row.key]}
            short={shortage(row, recipe)}
            onIngredient={(ingredient) => setDraft(withChange(draft, row.key, { ingredient }))}
            onUsed={(quantity) => setDraft(withUsed(draft, row.key, quantity))}
            onRemove={() => setDraft(withoutRow(draft, row.key))}
          />
        ))}
      </ul>
      <button type="button" className={ui.textButton} disabled={wider === draft} onClick={() => setDraft(wider)}>
        Add ingredient
      </button>
      {byLot && (
        <>
          <LotFields errors={{ code: errors.code, expiresOn: errors.expiresOn }} />
          <p className={ui.small}>{LOT_HINT}</p>
        </>
      )}
      {changes.length > 0 && (
        <>
          <h3 className={ui.label}>What this changes in the stock</h3>
          <ul aria-label="What this changes in the stock" className={ui.note}>
            {changes.map((change) => (
              <li key={change}>{change}</li>
            ))}
          </ul>
        </>
      )}
      <StockFormEnd message={errors.form ?? changed} busy={busy} action="Save" onClose={onClose} />
    </form>
  );
}

interface UsedProps {
  row: MadeRow;
  choices: Ingredient[];
  errors?: { ingredient?: string; used?: string };
  short: string | null;
  onIngredient: (ingredient: Ingredient | null) => void;
  onUsed: (quantity: string) => void;
  onRemove: () => void;
}

/** What went in of one ingredient: one of the recipe, or one that is chosen because the recipe lacks it. */
function Used({ row: { ingredient, quantity }, choices, errors, short, onIngredient, onUsed, onRemove }: UsedProps) {
  const [chosen] = useState(ingredient === null);
  return (
    <li>
      <span className={ui.field}>
        {chosen ? (
          <select
            aria-label="Ingredient"
            value={ingredient?.variantId ?? ""}
            aria-invalid={Boolean(errors?.ingredient)}
            onChange={(event) => onIngredient(choices.find(({ variantId }) => String(variantId) === event.target.value) ?? null)}
          >
            <option value="">Choose an ingredient</option>
            {choices.map(({ variantId, name }) => (
              <option key={variantId} value={variantId}>
                {name}
              </option>
            ))}
          </select>
        ) : (
          <span className={ui.note}>{ingredient?.name}</span>
        )}
        {errors?.ingredient && <span className={ui.fieldError}>{errors.ingredient}</span>}
      </span>
      <span className={ui.field}>
        <span className={ui.recipeAmount}>
          <input
            aria-label={ingredient ? `${ingredient.name} used in ${ingredient.unit}` : "Used"}
            inputMode={ingredient?.fractional ? "decimal" : "numeric"}
            autoComplete="off"
            value={quantity}
            aria-invalid={Boolean(errors?.used)}
            onChange={(event) => onUsed(event.target.value)}
          />
          {ingredient && <span>{ingredient.unit}</span>}
        </span>
        {errors?.used && <span className={ui.fieldError}>{errors.used}</span>}
      </span>
      <button type="button" className={ui.textButton} aria-label={`Remove ${ingredient?.name ?? "this line"}`} onClick={onRemove}>
        Remove
      </button>
      {short && <span className={`${ui.small} ${ui.warnText} ${ui.note}`}>{short}</span>}
    </li>
  );
}
