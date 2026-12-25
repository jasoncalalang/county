"use client";
// The variants of one product (plan PI10): the sizes or kinds it comes in, each with what it is
// sold by. The owner labels, adds, retires and restores them; staff read them.
import Link from "next/link";
import { useState } from "react";
import type { ProductView, VariantInput, VariantView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { newVariantNote } from "@/lib/dashboard/stock";
import {
  addedNote,
  addVariant,
  readVariantForm,
  unlabelled,
  validateVariantLabel,
  variantEdit,
  variantFailure,
  variantOffer,
  type VariantErrors,
} from "@/lib/dashboard/variant-form";
import { lineName } from "@/lib/items";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { InlineEdit } from "./inline-edit";

interface Actions {
  /** One variant of the product was saved. */
  onSaved: (productId: number, saved: VariantView) => void;
  /** The product has one more: only a reload brings what it is sold by. */
  onAdded: () => void;
  /** Opens what one variant is sold by. */
  onSellingUnits: (product: ProductView, variantId: number) => void;
}

interface Props extends Actions {
  product: ProductView | null;
  owner: boolean;
  onClose: () => void;
}

export function VariantsDialog({ product, owner, onClose, ...actions }: Props) {
  return (
    <Dialog open={product !== null} title={product ? `Variants of ${product.name}` : ""} onClose={onClose}>
      {product && (
        <>
          <ul className={ui.sellingUnits}>
            {product.variants?.map((variant) =>
              owner ? (
                <OwnerRow key={variant.id} product={product} variant={variant} {...actions} />
              ) : (
                <StaffRow key={variant.id} product={product} variant={variant} />
              ),
            )}
          </ul>
          {owner && <AddVariant product={product} {...actions} />}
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

interface RowProps {
  product: ProductView;
  variant: VariantView;
}

const labelText = ({ label }: VariantView) => label || "No label";
const status = ({ active }: VariantView) => (active ? "Active" : "Retired");
const Offer = ({ product, variant }: RowProps) => <span className={`${ui.small} ${ui.num}`}>{variantOffer(product, variant.id)}</span>;

function StaffRow({ product, variant }: RowProps) {
  return (
    <li>
      <span>
        <strong className={variant.active ? undefined : ui.inactiveName}>{labelText(variant)}</strong>
        <br />
        <Offer product={product} variant={variant} />
      </span>
      <span>{status(variant)}</span>
    </li>
  );
}

function OwnerRow({ product, variant, onSaved, onSellingUnits }: RowProps & Actions) {
  const api = useApi();
  const [editing, setEditing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [refused, setRefused] = useState<string | null>(null);
  const name = lineName(product.name, variant.label);

  /** Resolves with what a refusal says. An earlier refusal of the switch goes: this save may be its remedy. */
  async function save(change: Partial<VariantInput>): Promise<string | undefined> {
    setBusy(true);
    setRefused(null);
    try {
      onSaved(product.id, await api.put<VariantView>(`/products/${product.id}/variants/${variant.id}`, variantEdit(variant, change)));
      setEditing(false);
    } catch (error) {
      const { label, form } = variantFailure(error);
      return label ?? form;
    } finally {
      setBusy(false);
    }
  }

  return (
    <li>
      <span>
        {editing ? (
          <InlineEdit
            label={`Label of ${name}`}
            initial={variant.label}
            validate={(text) => validateVariantLabel(text, product.variants?.length === 1)}
            onCancel={() => setEditing(false)}
            onSave={(text) => save({ label: text.trim() })}
          />
        ) : (
          <button type="button" className={ui.cellButton} disabled={busy} onClick={() => setEditing(true)}>
            <strong className={variant.active ? undefined : ui.inactiveName}>{labelText(variant)}</strong>
          </button>
        )}
        <br />
        <Offer product={product} variant={variant} />
      </span>
      <button type="button" className={ui.textButton} aria-label={`Selling units of ${name}`} onClick={() => onSellingUnits(product, variant.id)}>
        Selling units
      </button>
      <label className={ui.toggle}>
        <input
          type="checkbox"
          role="switch"
          aria-label={`Sell ${name}`}
          checked={variant.active}
          disabled={busy || editing}
          onChange={async () => setRefused((await save({ active: !variant.active })) ?? null)}
        />
        {status(variant)}
      </label>
      {refused && (
        <span className={ui.fieldError} role="alert">
          {refused}
        </span>
      )}
    </li>
  );
}

function AddVariant({ product, onSaved, onAdded }: Actions & { product: ProductView }) {
  const api = useApi();
  const [errors, setErrors] = useState<VariantErrors>({});
  const [note, setNote] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const asksFirst = unlabelled(product) !== null;
  const tracked = newVariantNote(product);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const read = readVariantForm(new FormData(form), asksFirst);
    setNote(null);
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    const refused = await addVariant(api, product, read.form, (saved) => onSaved(product.id, saved));
    setBusy(false);
    if (refused) return setErrors(refused);
    form.reset();
    setNote(addedNote(product, read.form.variant));
    onAdded();
  }

  return (
    <form onSubmit={submit} noValidate>
      <h3 className={ui.label}>Add a variant</h3>
      <p className={ui.small}>Another size or kind of {product.name}, with its own price.</p>
      {tracked && <p className={ui.small}>{tracked}</p>}
      {asksFirst && <Field name="first" label="Label of what you sell now" placeholder="250 g" error={errors.first} />}
      <Field name="label" label="Label of the new variant" placeholder="500 g" error={errors.label} />
      <Field name="price" label={`Price per ${product.unit}`} decimal error={errors.price} />
      {errors.form && (
        <p className={ui.fieldError} role="alert">
          {errors.form}
        </p>
      )}
      <button type="submit" className={ui.primary} disabled={busy}>
        Add
      </button>
      {note && (
        <p className={ui.small} role="status">
          {note} <Link href="/price-tiers">Price tiers</Link>
        </p>
      )}
    </form>
  );
}

function Field({ name, label, placeholder, decimal = false, error }: { name: string; label: string; placeholder?: string; decimal?: boolean; error?: string }) {
  const id = `variant-${name}`;
  const input = (
    <input id={id} name={name} placeholder={placeholder} inputMode={decimal ? "decimal" : undefined} autoComplete="off" aria-invalid={Boolean(error)} />
  );
  return (
    <div className={ui.field} style={{ marginTop: 12 }}>
      <label htmlFor={id} className={ui.label}>
        {label}
      </label>
      {decimal ? <span className={ui.prefix}>₱{input}</span> : input}
      {error && <span className={ui.fieldError}>{error}</span>}
    </div>
  );
}
