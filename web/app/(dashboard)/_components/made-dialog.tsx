"use client";
// Records what was made of a variant and what went in (plan PI13): it starts with what is left of the
// day to make and what the recipe takes for that, and says what the save adds to the stock and takes.
import { useCallback, useId, useState } from "react";
import type { ProductView, RecipeView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import { readCorrectForm } from "@/lib/dashboard/lot-forms";
import { loadRows } from "@/lib/dashboard/paging";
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
} from "@/lib/dashboard/production";
import { choicesFor, ingredientsFor, recipePath, withChange, withoutRow, withRow, type Ingredient } from "@/lib/dashboard/recipes";
import { saveKey } from "@/lib/dashboard/stock-forms";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { LotFields, unfinishedDate } from "./lot-fields";
import { useShell } from "./shell";
import { StockFormEnd } from "./stock-dialog";

/** What was made, as the page knows it. */
export interface ToMake {
  productId: number;
  variantId: number;
  /** "Tocino · 250 g" */
  name: string;
  /** What the form starts with. */
  produced: string;
  /** The day it is made for. */
  forDate: string;
}

interface Props {
  /** What to record, or null while the dialog is closed. */
  toMake: ToMake | null;
  onClose: () => void;
  /** The dialog goes and what is behind it is read again. */
  onDone: () => void;
}

export function MadeDialog({ toMake, onClose, onDone }: Props) {
  return (
    <Dialog open={toMake !== null} title={`Made: ${toMake?.name}`} onClose={onClose}>
      {toMake && <Loaded toMake={toMake} onClose={onClose} onDone={onDone} />}
    </Dialog>
  );
}

type LoadedProps = Omit<Props, "toMake"> & { toMake: ToMake };

function Loaded({ toMake, onClose, onDone }: LoadedProps) {
  const api = useApi();
  const { productId, variantId } = toMake;
  const fetchGoods = useCallback(async () => {
    const [recipe, products] = await Promise.all([api.get<RecipeView>(recipePath(productId, variantId)), loadRows<ProductView>(api.get, "/products", {}, Infinity)]);
    return { recipe, products: products.items };
  }, [api, productId, variantId]);
  const { data, error } = useLoad(fetchGoods, { enabled: api.ready });
  if (data) return <MadeForm {...data} toMake={toMake} onClose={onClose} onDone={onDone} />;
  return (
    <>
      <p role="status">{!error ? "Loading…" : hasStatus(error, 404) ? "This product no longer exists." : "Could not load the recipe, try again"}</p>
      <DialogActions>
        <button type="button" className={ui.secondary} onClick={onClose}>
          Close
        </button>
      </DialogActions>
    </>
  );
}

function MadeForm({ recipe: opened, products, toMake, onClose, onDone }: LoadedProps & { recipe: RecipeView; products: ProductView[] }) {
  const api = useApi();
  const { toast } = useShell();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const [recipe, setRecipe] = useState(opened);
  const [draft, setDraft] = useState(() => madeDraft(opened, toMake.produced));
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
    const read = readMade(draft, recipe, { forDate: toMake.forDate, lot });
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
        toast(`Recorded ${madeLine(save.run).what}`);
        return onDone();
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
