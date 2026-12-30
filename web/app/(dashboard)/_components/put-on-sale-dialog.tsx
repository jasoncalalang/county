"use client";
// Asks before a selling unit gets its first price (plan PI13): that puts it on sale to every reseller.
import { useState } from "react";
import type { ProductView, SellingUnitView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { putOnSale, putOnSaleQuestion, sellingUnitFailure } from "@/lib/dashboard/selling-units";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";

export interface FirstPrice {
  product: ProductView;
  sold: SellingUnitView;
  price: number;
}

interface Props {
  onClose: () => void;
  onSaved: (productId: number, saved: SellingUnitView) => void;
}

export function PutOnSaleDialog({ asked, ...actions }: Props & { asked: FirstPrice | null }) {
  return (
    <Dialog open={asked !== null} title={asked ? `Put ${asked.product.name} on sale?` : ""} onClose={actions.onClose}>
      {asked && <Question {...asked} {...actions} />}
    </Dialog>
  );
}

function Question({ product, sold, price, onClose, onSaved }: Props & FirstPrice) {
  const api = useApi();
  const [refused, setRefused] = useState<string | undefined>();
  const [busy, setBusy] = useState(false);

  async function save() {
    setBusy(true);
    setRefused(undefined);
    try {
      onSaved(product.id, await api.put<SellingUnitView>(`/products/${product.id}/selling-units/${sold.id}`, putOnSale(price)));
      onClose();
    } catch (error) {
      const { price, form } = sellingUnitFailure(error);
      setRefused(price ?? form);
      setBusy(false);
    }
  }

  return (
    <>
      <p>{putOnSaleQuestion(product.name, sold, price)}</p>
      {refused && (
        <p className={ui.fieldError} role="alert">
          {refused}
        </p>
      )}
      <DialogActions>
        <button type="button" className={ui.secondary} onClick={onClose}>
          Cancel
        </button>
        <button type="button" className={ui.primary} disabled={busy} onClick={save}>
          Put on sale
        </button>
      </DialogActions>
    </>
  );
}
