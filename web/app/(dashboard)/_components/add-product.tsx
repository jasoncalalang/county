"use client";
// Add a product: its name, unit, price and minimum per delivery date.
import { useState } from "react";
import type { ProductView, UnitView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { addProductFailure, readProductForm, type ProductErrors } from "@/lib/dashboard/product-form";
import { unitChoices } from "@/lib/dashboard/units";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";

export function AddProduct({
  open,
  units,
  onClose,
  onAdded,
}: {
  open: boolean;
  units: UnitView[];
  onClose: () => void;
  onAdded: (product: ProductView) => void;
}) {
  const api = useApi();
  const [errors, setErrors] = useState<ProductErrors>({});
  const [busy, setBusy] = useState(false);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const read = readProductForm(new FormData(form), units);
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    try {
      onAdded(await api.post<ProductView>("/products", read.input));
      form.reset();
    } catch (error) {
      setErrors(addProductFailure(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog open={open} title="Add product" onClose={onClose}>
      <form onSubmit={submit} noValidate style={{ marginTop: 16 }}>
        <div className={ui.field}>
          <label htmlFor="product-name" className={ui.label}>
            Name
          </label>
          <input id="product-name" name="name" maxLength={80} autoComplete="off" aria-invalid={Boolean(errors.name)} />
          {errors.name && <span className={ui.fieldError}>{errors.name}</span>}
        </div>
        <div className={ui.field}>
          <label htmlFor="product-unit" className={ui.label}>
            Unit
          </label>
          <select id="product-unit" name="unitId" defaultValue="" aria-invalid={Boolean(errors.unit)}>
            <option value="">Choose a unit</option>
            {unitChoices(units).map((u) => (
              <option key={u.id} value={u.id}>
                {u.label}
              </option>
            ))}
          </select>
          {errors.unit && <span className={ui.fieldError}>{errors.unit}</span>}
        </div>
        <div className={ui.field}>
          <label htmlFor="product-price" className={ui.label}>
            Price
          </label>
          <span className={ui.prefix}>
            ₱
            <input id="product-price" name="price" inputMode="decimal" autoComplete="off" aria-invalid={Boolean(errors.price)} />
          </span>
          {errors.price && <span className={ui.fieldError}>{errors.price}</span>}
        </div>
        <div className={ui.field}>
          <label htmlFor="product-minimum" className={ui.label}>
            Minimum per delivery date
          </label>
          <input
            id="product-minimum"
            name="minOrderQuantity"
            inputMode="decimal"
            autoComplete="off"
            placeholder="None"
            aria-invalid={Boolean(errors.minOrderQuantity)}
          />
          {errors.minOrderQuantity && <span className={ui.fieldError}>{errors.minOrderQuantity}</span>}
        </div>
        {errors.form && <p className={ui.fieldError}>{errors.form}</p>}
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={onClose}>
            Cancel
          </button>
          <button type="submit" className={ui.primary} disabled={busy}>
            Add
          </button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
