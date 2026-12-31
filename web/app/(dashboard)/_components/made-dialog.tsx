"use client";
// Records what was made of a variant (plan PI13): its recipe, what else can go in and what is left of it to make are read when it opens.
import { useCallback, useState } from "react";
import type { BranchView, ProductView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { pickBranch, startingBranch } from "@/lib/dashboard/branches";
import { hasStatus } from "@/lib/dashboard/errors";
import { loadRows, type Get } from "@/lib/dashboard/paging";
import { madeChoices, startOf } from "@/lib/dashboard/production";
import { recipeAt } from "@/lib/dashboard/recipes";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";
import { BranchField } from "./branch-field";
import { Dialog, DialogActions, DialogNotice } from "./dialog";
import { MadeForm } from "./made-form";
import { useShell } from "./shell";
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
  /** The branch the page is of, which the form starts on. */
  on?: BranchView | null;
  /** Saved or not: the dialog goes and what is behind it is read again, for a run may be kept whose answer was lost. */
  onClose: () => void;
}

/** Records a row of the day, or is closed for null. */
export function MadeDialog({ toMake, on, onClose }: FormProps & { toMake: ToMake | null }) {
  return (
    <Dialog open={toMake !== null} title={`Made: ${toMake?.name}`} onClose={onClose}>
      {toMake && <AtBranch on={on} onClose={onClose}>{(branchId) => <Loaded key={branchId} toMake={toMake} branchId={branchId} onClose={onClose} />}</AtBranch>}
    </Dialog>
  );
}

/** Records what the day does not list, a sauce or stock for later: it is for no day. */
export function MadeOtherDialog({ open, on, onClose }: FormProps & { open: boolean }) {
  return (
    <Dialog open={open} title="Make something else" onClose={onClose}>
      {open && <AtBranch on={on} onClose={onClose}>{(branchId) => <Other branchId={branchId} onClose={onClose} />}</AtBranch>}
    </Dialog>
  );
}

/** Where it is made comes first, once there is a choice: what is left to make and what is on hand are of that branch. */
function AtBranch({ on, onClose, children }: FormProps & { children: (branchId?: number) => React.ReactNode }) {
  const { branches } = useShell();
  const [picked, setPicked] = useState(() => startingBranch(branches, on));
  const at = pickBranch(branches, picked);
  return (
    <>
      <BranchField value={picked} onChange={(event) => setPicked(event.target.value)} />
      {at ? children(at.branchId) : <Cancel onClose={onClose} />}
    </>
  );
}

function Cancel({ onClose }: FormProps) {
  return (
    <DialogActions>
      <button type="button" className={ui.secondary} onClick={onClose}>
        Cancel
      </button>
    </DialogActions>
  );
}

const productsOf = async (get: Get): Promise<ProductView[]> => (await loadRows<ProductView>(get, "/products", {}, Infinity)).items;

function Other({ branchId, onClose }: FormProps & { branchId?: number }) {
  const api = useApi();
  const [chosen, setChosen] = useState("");
  const fetchProducts = useCallback(() => productsOf(api.get), [api]);
  const { data: products, error } = useLoad(fetchProducts, { enabled: api.ready });
  if (!products) return <DialogNotice text={error ? "Could not load products, try again" : "Loading…"} onClose={onClose} />;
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
        <Loaded key={`${choice.variantId} ${branchId}`} toMake={choice} branchId={branchId} onClose={onClose} />
      ) : (
        <Cancel onClose={onClose} />
      )}
    </>
  );
}

function Loaded({ toMake, branchId, onClose }: FormProps & { toMake: ToMake; branchId?: number }) {
  const api = useApi();
  const { productId, variantId, forDate } = toMake;
  const fetchGoods = useCallback(async () => {
    const [recipe, products, start] = await Promise.all([recipeAt(api.get, productId, variantId, branchId), productsOf(api.get), startOf(api.get, variantId, forDate, branchId)]);
    return { recipe, products, start };
  }, [api, productId, variantId, forDate, branchId]);
  const { data, error } = useLoad(fetchGoods, { enabled: api.ready });
  if (data) return <MadeForm {...data} forDate={forDate} branchId={branchId} onClose={onClose} />;
  const why = hasStatus(error, 404) ? "This product no longer exists." : "Could not load this, try again";
  return <DialogNotice text={error ? why : "Loading…"} onClose={onClose} />;
}
