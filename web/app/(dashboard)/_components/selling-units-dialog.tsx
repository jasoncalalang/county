"use client";
// The units one variant of a product is sold by (plans PI9 and PI10): the product's base unit and
// bigger ones, each with its own price. The owner adds, reprices, retires and restores them.
import Link from "next/link";
import { useState } from "react";
import type { ProductView, SellingUnitEditInput, SellingUnitView, UnitView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { validateProductPrice } from "@/lib/dashboard/product-form";
import { readPrice } from "@/lib/dashboard/price";
import {
  containsText,
  sellingUnitEdit,
  sellingUnitFailure,
  sellingUnitInput,
  unitsFor,
  type SellingUnitErrors,
} from "@/lib/dashboard/selling-units";
import { unitsOfVariant } from "@/lib/dashboard/variant-form";
import { formatMoney } from "@/lib/format";
import { lineName } from "@/lib/items";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { InlineEdit } from "./inline-edit";
import { useShell } from "./shell";

interface Props {
  product: ProductView | null;
  /** The variant of the product; an API release before variants has none. */
  variantId: number | undefined;
  /** The business's units, or null until they are loaded. */
  units: UnitView[] | null;
  onClose: () => void;
  /** One selling unit of the product was added or saved; the others may have changed meanwhile. */
  onSaved: (productId: number, saved: SellingUnitView) => void;
}

export function SellingUnitsDialog({ product, variantId, units, onClose, onSaved }: Props) {
  const sold = product ? unitsOfVariant(product, variantId) : [];
  return (
    <Dialog
      open={product !== null}
      title={product ? `Selling units of ${lineName(product.name, sold[0]?.variantLabel)}` : ""}
      onClose={onClose}
    >
      {product && (
        <>
          <ul className={ui.sellingUnits}>
            {sold.map((one) => (
              <SellingUnitRow key={one.id} product={product} sold={one} onSaved={onSaved} />
            ))}
          </ul>
          {units && <AddSellingUnit product={product} variantId={variantId} units={unitsFor(sold, units)} onSaved={onSaved} />}
          <DialogActions>
            <button type="button" className={ui.secondary} onClick={onClose}>
              Done
            </button>
          </DialogActions>
        </>
      )}
    </Dialog>
  );
}

function SellingUnitRow({ product, sold, onSaved }: { product: ProductView; sold: SellingUnitView; onSaved: Props["onSaved"] }) {
  const api = useApi();
  const { toast } = useShell();
  const [editing, setEditing] = useState(false);
  const [busy, setBusy] = useState(false);

  /** Resolves with the API's message when it refused the price itself. */
  async function save(change: Partial<SellingUnitEditInput>): Promise<string | void> {
    setBusy(true);
    try {
      onSaved(product.id, await api.put<SellingUnitView>(`/products/${product.id}/selling-units/${sold.id}`, sellingUnitEdit(sold, change)));
      setEditing(false);
    } catch (error) {
      const { price, form } = sellingUnitFailure(error);
      if (form) toast(form, "error");
      return price;
    } finally {
      setBusy(false);
    }
  }

  return (
    <li>
      <span>
        <strong className={sold.active ? undefined : ui.inactiveName}>{sold.unit}</strong>
        <br />
        <span className={ui.small}>{containsText(product, sold)}</span>
      </span>
      {editing ? (
        <InlineEdit
          label={`Price by the ${sold.unit}`}
          initial={sold.price.toFixed(2)}
          decimal
          validate={validateProductPrice}
          onCancel={() => setEditing(false)}
          onSave={(text) => save({ price: readPrice(text) ?? sold.price })}
        />
      ) : (
        <button type="button" className={`${ui.cellButton} ${ui.num}`} disabled={busy} onClick={() => setEditing(true)}>
          {formatMoney(sold.price)}
        </button>
      )}
      <label className={ui.toggle}>
        <input
          type="checkbox"
          role="switch"
          aria-label={`Sell by the ${sold.unit}`}
          checked={sold.active}
          disabled={busy || editing}
          onChange={() => save({ active: !sold.active })}
        />
        {sold.active ? "Active" : "Retired"}
      </label>
    </li>
  );
}

interface AddProps {
  product: ProductView;
  variantId: number | undefined;
  units: UnitView[];
  onSaved: Props["onSaved"];
}

function AddSellingUnit({ product, variantId, units, onSaved }: AddProps) {
  const api = useApi();
  const [errors, setErrors] = useState<SellingUnitErrors>({});
  const [busy, setBusy] = useState(false);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const read = sellingUnitInput(variantId, new FormData(form));
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    try {
      onSaved(product.id, await api.post<SellingUnitView>(`/products/${product.id}/selling-units`, read.input));
      form.reset();
    } catch (error) {
      setErrors(sellingUnitFailure(error));
    } finally {
      setBusy(false);
    }
  }

  if (units.length === 0) {
    return (
      <p className={ui.small}>
        No other unit to sell it by. Add one on <Link href="/products/units">Units</Link>.
      </p>
    );
  }
  return (
    <form onSubmit={submit} noValidate>
      <h3 className={ui.label}>Sell it by a bigger unit</h3>
      <div className={ui.field} style={{ marginTop: 12 }}>
        <label htmlFor="selling-unit" className={ui.label}>
          Unit
        </label>
        <select id="selling-unit" name="unitId" defaultValue="" aria-invalid={Boolean(errors.unitId)}>
          <option value="">Choose a unit</option>
          {units.map(({ id, name }) => (
            <option key={id} value={id}>
              {name}
            </option>
          ))}
        </select>
        {errors.unitId && <span className={ui.fieldError}>{errors.unitId}</span>}
      </div>
      <div className={ui.field}>
        <label htmlFor="selling-unit-contains" className={ui.label}>
          How many {product.unit} it contains
        </label>
        <input id="selling-unit-contains" name="quantity" inputMode="numeric" autoComplete="off" aria-invalid={Boolean(errors.contains)} />
        {errors.contains && <span className={ui.fieldError}>{errors.contains}</span>}
      </div>
      <div className={ui.field}>
        <label htmlFor="selling-unit-price" className={ui.label}>
          Price
        </label>
        <span className={ui.prefix}>
          ₱
          <input id="selling-unit-price" name="price" inputMode="decimal" autoComplete="off" aria-invalid={Boolean(errors.price)} />
        </span>
        {errors.price && <span className={ui.fieldError}>{errors.price}</span>}
      </div>
      {errors.form && <p className={ui.fieldError}>{errors.form}</p>}
      <button type="submit" className={ui.primary} disabled={busy}>
        Add
      </button>
    </form>
  );
}
