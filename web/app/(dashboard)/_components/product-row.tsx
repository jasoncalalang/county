"use client";
// One product of the Products page, as a table row and as a card on a phone. Both hold the same
// cells, which edit in place for the owner and are plain text for staff.
import type { ProductInput, ProductView, UnitView } from "@/lib/api-types";
import {
  minimumInitial,
  minimumLabel,
  productChange,
  validateProductMinimum,
  validateProductName,
  validateProductPrice,
} from "@/lib/dashboard/product-form";
import { unitChoices } from "@/lib/dashboard/units";
import { formatMoney } from "@/lib/format";
import { takesFractions } from "@/lib/quantity";
import { InlineEdit } from "./inline-edit";
import ui from "../../ui.module.css";

type EditableField = "name" | "price" | "minimum";
/** The one cell of the page that is being edited. */
export type Editing = { id: number; field: EditableField | "unit" } | null;

interface Props {
  product: ProductView;
  /** The business's units, or null until they are loaded, and for staff, who are not sent them. */
  units: UnitView[] | null;
  owner: boolean;
  editing: Editing;
  onEdit: (editing: Editing) => void;
  /** Resolves with whether the change was saved. */
  onSave: (product: ProductView, change: Partial<ProductInput>) => Promise<boolean>;
  /** Opens the units the product is sold by. */
  onSellingUnits: (product: ProductView) => void;
}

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

function TextCell({ field, children, product, owner, editing, onEdit, onSave }: Props & { field: EditableField; children: React.ReactNode }) {
  if (!owner) return children;
  if (editing?.id !== product.id || editing.field !== field) {
    return (
      <button type="button" className={ui.cellButton} onClick={() => onEdit({ id: product.id, field })}>
        {children}
      </button>
    );
  }
  return (
    <InlineEdit
      label={`${FIELDS[field].label} of ${product.name}`}
      initial={FIELDS[field].initial(product)}
      decimal={field === "price" || (field === "minimum" && takesFractions(product))}
      validate={FIELDS[field].validate(product)}
      onCancel={() => onEdit(null)}
      onSave={async (value) => {
        if (await onSave(product, productChange(field, value, product))) onEdit(null);
      }}
    />
  );
}

function UnitCell({ product, units, owner, editing, onEdit, onSave }: Props) {
  if (!owner) return product.unit;
  if (!units || editing?.id !== product.id || editing.field !== "unit") {
    return (
      <button type="button" className={ui.cellButton} disabled={!units} onClick={() => onEdit({ id: product.id, field: "unit" })}>
        {product.unit}
      </button>
    );
  }
  return (
    <select
      aria-label={`Unit of ${product.name}`}
      defaultValue={product.unitId}
      autoFocus
      onBlur={() => onEdit(null)}
      onChange={async (e) => {
        const chosen = units.find((unit) => String(unit.id) === e.target.value);
        if (chosen) await onSave(product, { unitId: chosen.id });
        onEdit(null);
      }}
    >
      {unitChoices(units, product.unitId).map(({ id, label }) => (
        <option key={id} value={id}>
          {label}
        </option>
      ))}
    </select>
  );
}

function ActiveCell({ product, owner, onSave }: Props) {
  const status = product.active ? "Active" : "Inactive";
  if (!owner) return <span>{status}</span>;
  return (
    <label className={ui.toggle}>
      <input type="checkbox" role="switch" checked={product.active} onChange={() => onSave(product, { active: !product.active })} />
      {status}
    </label>
  );
}

const SellingUnitsButton = ({ product, owner, onSellingUnits }: Props) =>
  owner && (
    <button type="button" className={ui.textButton} aria-label={`Selling units of ${product.name}`} onClick={() => onSellingUnits(product)}>
      Selling units
    </button>
  );

const NameCell = (props: Props) => (
  <TextCell {...props} field="name">
    {props.product.name}
  </TextCell>
);
const PriceCell = (props: Props) => (
  <TextCell {...props} field="price">
    {formatMoney(props.product.price)}
  </TextCell>
);
const MinimumCell = (props: Props) => (
  <TextCell {...props} field="minimum">
    {minimumLabel(props.product)}
  </TextCell>
);

export function ProductRow(props: Props) {
  return (
    <tr className={props.product.active ? undefined : ui.inactiveRow}>
      <td>
        <div className={ui.cardLine}>
          <NameCell {...props} />
          <SellingUnitsButton {...props} />
        </div>
      </td>
      <td>
        <UnitCell {...props} />
      </td>
      <td className={ui.right}>
        <PriceCell {...props} />
      </td>
      <td>
        <MinimumCell {...props} />
      </td>
      <td>
        <ActiveCell {...props} />
      </td>
    </tr>
  );
}

export function ProductCard(props: Props) {
  return (
    <li>
      <div className={ui.cardLine}>
        <strong className={props.product.active ? undefined : ui.inactiveName}>
          <NameCell {...props} />
        </strong>
        <strong className={ui.num}>
          <PriceCell {...props} />
        </strong>
      </div>
      <div className={ui.small}>
        per <UnitCell {...props} />
      </div>
      <div className={ui.small}>
        Minimum per delivery date: <MinimumCell {...props} />
      </div>
      <div className={ui.cardLine}>
        <ActiveCell {...props} />
        <SellingUnitsButton {...props} />
      </div>
    </li>
  );
}
