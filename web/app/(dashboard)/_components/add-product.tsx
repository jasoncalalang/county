"use client";
// Add a product: its name and unit, and the price and minimum per delivery date of one that is for sale.
import { useState } from "react";
import type { ProductView, UnitView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { addNotForSaleFailure, addProductFailure, readNotForSaleForm, readProductForm, type ProductErrors } from "@/lib/dashboard/product-form";
import { unitChoices } from "@/lib/dashboard/units";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";

interface FormProps {
  units: UnitView[];
  onClose: () => void;
  onAdded: (product: ProductView) => void;
}

export function AddProduct({ open, ...form }: FormProps & { open: boolean }) {
  return (
    <Dialog open={open} title="Add product" onClose={form.onClose}>
      <AddForm {...form} />
    </Dialog>
  );
}

const FOR_SALE = { path: "/products", read: readProductForm, failure: addProductFailure };
const NOT_FOR_SALE = { path: "/products/not-for-sale", read: readNotForSaleForm, failure: addNotForSaleFailure };

function AddForm({ units, onClose, onAdded }: FormProps) {
  const api = useApi();
  const [notForSale, setNotForSale] = useState(false);
  const [errors, setErrors] = useState<ProductErrors>({});
  const [busy, setBusy] = useState(false);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const { path, read: readForm, failure } = notForSale ? NOT_FOR_SALE : FOR_SALE;
    const read = readForm(new FormData(event.currentTarget), units);
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    try {
      onAdded(await api.post<ProductView>(path, read.input));
    } catch (error) {
      setErrors(failure(error));
    } finally {
      setBusy(false);
    }
  }

  return (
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
      <label className={ui.toggle}>
        <input type="checkbox" role="switch" checked={notForSale} onChange={(e) => setNotForSale(e.target.checked)} />
        Not for sale
      </label>
      <p className={ui.small}>An ingredient or packaging: on no price list, and it can go into a recipe.</p>
      {!notForSale && <Offer errors={errors} />}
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
  );
}

/** What only a product for sale has. */
function Offer({ errors }: { errors: ProductErrors }) {
  return (
    <>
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
    </>
  );
}
