"use client";
// Records what was made of a variant (plan PI13): its recipe, what else can go in and what is left of it to make are read when it opens.
import { useCallback, useState } from "react";
import type { ProductView, RecipeView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import { loadRows, type Get } from "@/lib/dashboard/paging";
import { madeChoices, startOf } from "@/lib/dashboard/production";
import { recipePath } from "@/lib/dashboard/recipes";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { MadeForm } from "./made-form";
import { StockField } from "./stock-dialog";

/** What was made, as the page knows it. */
export interface ToMake {
  productId: number;
  variantId: number;
  /** "Tocino · 250 g" */
  name: string;
  /** The day it is made for, if any. */
  forDate?: string;
}

interface FormProps {
  onClose: () => void;
  /** The dialog goes and what is behind it is read again. */
  onDone: () => void;
}

/** Records a row of the day, or is closed for null. */
export function MadeDialog({ toMake, onClose, onDone }: FormProps & { toMake: ToMake | null }) {
  return (
    <Dialog open={toMake !== null} title={`Made: ${toMake?.name}`} onClose={onClose}>
      {toMake && <Loaded toMake={toMake} onClose={onClose} onDone={onDone} />}
    </Dialog>
  );
}

/** Records what the day does not list, a sauce or stock for later: it is for no day. */
export function MadeOtherDialog({ open, onClose, onDone }: FormProps & { open: boolean }) {
  return (
    <Dialog open={open} title="Make something else" onClose={onClose}>
      {open && <Other onClose={onClose} onDone={onDone} />}
    </Dialog>
  );
}

const productsOf = async (get: Get): Promise<ProductView[]> => (await loadRows<ProductView>(get, "/products", {}, Infinity)).items;

function Other({ onClose, onDone }: FormProps) {
  const api = useApi();
  const [chosen, setChosen] = useState("");
  const fetchProducts = useCallback(() => productsOf(api.get), [api]);
  const { data: products, error } = useLoad(fetchProducts, { enabled: api.ready });
  if (!products) return <NotRead why={error ? "Could not load products, try again" : null} onClose={onClose} />;
  const choices = madeChoices(products);
  const choice = choices.find(({ variantId }) => String(variantId) === chosen);
  return (
    <>
      <StockField name="made" label="What was made">
        {(input) => (
          <select {...input} value={chosen} onChange={(event) => setChosen(event.target.value)}>
            <option value="">Choose a product</option>
            {choices.map(({ variantId, name }) => (
              <option key={variantId} value={variantId}>
                {name}
              </option>
            ))}
          </select>
        )}
      </StockField>
      {choice ? (
        <Loaded key={choice.variantId} toMake={choice} onClose={onClose} onDone={onDone} />
      ) : (
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={onClose}>
            Cancel
          </button>
        </DialogActions>
      )}
    </>
  );
}

function Loaded({ toMake, onClose, onDone }: FormProps & { toMake: ToMake }) {
  const api = useApi();
  const { productId, variantId, forDate } = toMake;
  const fetchGoods = useCallback(async () => {
    const [recipe, products, start] = await Promise.all([api.get<RecipeView>(recipePath(productId, variantId)), productsOf(api.get), startOf(api.get, variantId, forDate)]);
    return { recipe, products, start };
  }, [api, productId, variantId, forDate]);
  const { data, error } = useLoad(fetchGoods, { enabled: api.ready });
  if (data) return <MadeForm {...data} forDate={forDate} onClose={onClose} onDone={onDone} />;
  const why = hasStatus(error, 404) ? "This product no longer exists." : "Could not load this, try again";
  return <NotRead why={error ? why : null} onClose={onClose} />;
}

/** Until what a form needs is read, or in its place when that failed. */
function NotRead({ why, onClose }: { why: string | null; onClose: () => void }) {
  return (
    <>
      <p role="status">{why ?? "Loading…"}</p>
      <DialogActions>
        <button type="button" className={ui.secondary} onClick={onClose}>
          Close
        </button>
      </DialogActions>
    </>
  );
}
