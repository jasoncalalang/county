"use client";
// Records what was made of a variant (plan PI13): its recipe and what else can go in are read when it opens.
import { useCallback } from "react";
import type { ProductView, RecipeView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import { loadRows } from "@/lib/dashboard/paging";
import { recipePath } from "@/lib/dashboard/recipes";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { MadeForm } from "./made-form";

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
