"use client";
// 6.7 Products: the price list resellers see (functional spec 3.2).
import Link from "next/link";
import { useCallback, useState } from "react";
import type { ProductInput, ProductView, UnitView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import {
  addProductFailure,
  minimumInitial,
  minimumLabel,
  productBody,
  productChange,
  readProductForm,
  saveProductFailure,
  validateProductMinimum,
  validateProductName,
  validateProductPrice,
  type ProductErrors,
} from "@/lib/dashboard/product-form";
import { isOwner } from "@/lib/dashboard/roles";
import { unitChoices } from "@/lib/dashboard/units";
import { useLoad } from "@/lib/dashboard/use-load";
import { useRows } from "@/lib/dashboard/use-rows";
import { formatMoney } from "@/lib/format";
import { takesFractions } from "@/lib/quantity";
import { Dialog, DialogActions } from "../_components/dialog";
import { InlineEdit } from "../_components/inline-edit";
import { LoadMore } from "../_components/load-more";
import { SearchBox } from "../_components/search-box";
import { Placeholder, useShell } from "../_components/shell";
import ui from "../../ui.module.css";

type EditableField = "name" | "price" | "minimum";
type Editing = { id: number; field: EditableField | "unit" } | null;

/** What each text cell edits inline: its label, where the editor starts and how it checks. */
const FIELDS: Record<EditableField, { label: string; initial: (p: ProductView) => string; validate: (p: ProductView) => (value: string) => string | null }> = {
  name: { label: "Name", initial: (p) => p.name, validate: () => validateProductName },
  price: { label: "Price", initial: (p) => p.price.toFixed(2), validate: () => validateProductPrice },
  minimum: {
    label: "Minimum",
    initial: minimumInitial,
    validate: (p) => (value) => validateProductMinimum(value, takesFractions(p)),
  },
};

export default function ProductsPage() {
  const api = useApi();
  const { toast, role } = useShell();
  const owner = isOwner(role);
  const [editing, setEditing] = useState<Editing>(null);
  const [adding, setAdding] = useState(false);

  const {
    rows: products,
    more,
    searchable,
    q,
    search,
    loading,
    edit: editProducts,
    reload,
    loadMore,
  } = useRows<ProductView>(api.get, "/products", {}, {
    enabled: api.ready,
    onError: () => toast("Could not load products, try again", "error"),
  });
  // The API answers staff 403, and they change no unit.
  const fetchUnits = useCallback(() => api.get<UnitView[]>("/units"), [api]);
  const { data: units } = useLoad(fetchUnits, {
    enabled: api.ready && owner,
    onError: () => toast("Could not load units, try again", "error"),
  });

  async function save(product: ProductView, change: Partial<ProductInput>): Promise<boolean> {
    try {
      const updated = await api.put<ProductView>(`/products/${product.id}`, productBody(product, change));
      editProducts((all) => all.map((p) => (p.id === updated.id ? updated : p)));
      // Reload, so the order is the API's: a product switched off moves below the active ones.
      reload();
      return true;
    } catch (error) {
      const message = saveProductFailure(error, change);
      if (message) toast(message, "error");
      return false;
    }
  }

  const cell = (p: ProductView, field: EditableField, shown: React.ReactNode) =>
    !owner ? (
      shown
    ) : editing?.id === p.id && editing.field === field ? (
      <InlineEdit
        label={`${FIELDS[field].label} of ${p.name}`}
        initial={FIELDS[field].initial(p)}
        decimal={field === "price" || (field === "minimum" && takesFractions(p))}
        validate={FIELDS[field].validate(p)}
        onCancel={() => setEditing(null)}
        onSave={async (v) => {
          const ok = await save(p, productChange(field, v, p));
          if (ok) setEditing(null);
        }}
      />
    ) : (
      <button type="button" className={ui.cellButton} onClick={() => setEditing({ id: p.id, field })}>
        {shown}
      </button>
    );

  const unitCell = (p: ProductView) =>
    !owner ? (
      p.unit
    ) : units && editing?.id === p.id && editing.field === "unit" ? (
      <select
        aria-label={`Unit of ${p.name}`}
        defaultValue={p.unitId}
        autoFocus
        onBlur={() => setEditing(null)}
        onChange={async (e) => {
          const chosen = units.find((u) => String(u.id) === e.target.value);
          if (chosen) await save(p, { unitId: chosen.id });
          setEditing(null);
        }}
      >
        {unitChoices(units, p.unitId).map((u) => (
          <option key={u.id} value={u.id}>
            {u.label}
          </option>
        ))}
      </select>
    ) : (
      <button type="button" className={ui.cellButton} disabled={!units} onClick={() => setEditing({ id: p.id, field: "unit" })}>
        {p.unit}
      </button>
    );

  const toggle = (p: ProductView) =>
    !owner ? (
      <span>{p.active ? "Active" : "Inactive"}</span>
    ) : (
      <label className={ui.toggle}>
        <input type="checkbox" role="switch" checked={p.active} onChange={() => save(p, { active: !p.active })} />
        {p.active ? "Active" : "Inactive"}
      </label>
    );

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Products</h1>
        {owner && (
          <div className={ui.actions}>
            <Link href="/import" className={ui.secondary}>
              Import
            </Link>
            <Link href="/products/units" className={ui.secondary}>
              Units
            </Link>
            <button type="button" className={ui.primary} onClick={() => setAdding(true)}>
              Add product
            </button>
          </div>
        )}
      </div>

      {searchable && (
        <SearchBox label="Search products" onSearch={search} />
      )}

      {products === null ? (
        <Placeholder />
      ) : products.length === 0 && q !== null ? (
        <div className={ui.empty}>
          <p>No products match “{q}”.</p>
        </div>
      ) : products.length === 0 ? (
        <div className={ui.empty}>
          <h2 className={ui.heading}>No products yet</h2>
          <p>{owner ? "Add what you sell and its price." : "The owner adds what is sold and its price."}</p>
          {owner && (
            <button type="button" className={ui.primary} onClick={() => setAdding(true)}>
              Add product
            </button>
          )}
        </div>
      ) : (
        <>
          <div className={ui.tableWrap}>
            <table className={ui.table}>
              <thead>
                <tr>
                  <th scope="col">Product</th>
                  <th scope="col">Unit</th>
                  <th scope="col" className={ui.right}>
                    Price
                  </th>
                  <th scope="col">Minimum per delivery date</th>
                  <th scope="col">Active</th>
                </tr>
              </thead>
              <tbody>
                {products.map((p) => (
                  <tr key={p.id} className={p.active ? undefined : ui.inactiveRow}>
                    <td>{cell(p, "name", p.name)}</td>
                    <td>{unitCell(p)}</td>
                    <td className={ui.right}>{cell(p, "price", formatMoney(p.price))}</td>
                    <td>{cell(p, "minimum", minimumLabel(p))}</td>
                    <td>{toggle(p)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <ul className={ui.cards}>
            {products.map((p) => (
              <li key={p.id}>
                <div className={ui.cardLine}>
                  <strong className={p.active ? undefined : ui.inactiveName}>{cell(p, "name", p.name)}</strong>
                  <strong className={ui.num}>{cell(p, "price", formatMoney(p.price))}</strong>
                </div>
                <div className={ui.small}>per {unitCell(p)}</div>
                <div className={ui.small}>Minimum per delivery date: {cell(p, "minimum", minimumLabel(p))}</div>
                <div className={ui.cardLine}>{toggle(p)}</div>
              </li>
            ))}
          </ul>
          <LoadMore more={more} loading={loading} onClick={loadMore} />
        </>
      )}

      {owner && (
        <AddProduct
          open={adding}
          units={units ?? []}
          onClose={() => setAdding(false)}
          onAdded={(p) => {
            reload();
            setAdding(false);
            toast(`${p.name} added`);
          }}
        />
      )}
    </>
  );
}

function AddProduct({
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
