"use client";
// One product of the Products page, as a table row and as a card on a phone. Both hold the same
// cells, which edit in place for the owner and are plain text for staff.
import Link from "next/link";
import type { ProductEditInput, ProductView, UnitView } from "@/lib/api-types";
import { lotControl } from "@/lib/dashboard/lots";
import {
  basePrice,
  minimumInitial,
  minimumLabel,
  notForSale,
  priceCell,
  productChange,
  validateProductMinimum,
  validateProductName,
  validateProductPrice,
} from "@/lib/dashboard/product-form";
import { priceInitial } from "@/lib/dashboard/price";
import { trackingControl } from "@/lib/dashboard/stock";
import { unitChoices } from "@/lib/dashboard/units";
import { variantsControl } from "@/lib/dashboard/variant-form";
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
  onSave: (product: ProductView, change: Partial<ProductEditInput>) => Promise<boolean>;
  /** The same for the price typed on the row, which is saved on the product's selling unit. */
  onPrice: (product: ProductView, price: string) => Promise<boolean>;
  /** Opens the units a variant of the product is sold by. An API release before variants names none. */
  onSellingUnits: (product: ProductView, variantId: number | undefined) => void;
  /** Opens the variants the product comes in. */
  onVariants: (product: ProductView) => void;
  /** Asks to start or stop tracking the product's stock. */
  onTracking: (product: ProductView) => void;
  /** Asks to turn the product's lots on or off. */
  onLots: (product: ProductView) => void;
}

interface TextCellProps extends Props {
  field: EditableField;
  label: string;
  /** Where the editor starts. */
  initial: string;
  decimal?: boolean;
  validate: (value: string) => string | null;
  save: (value: string) => Promise<boolean>;
  children: React.ReactNode;
}

function TextCell({ field, label, initial, decimal = false, validate, save, children, product, owner, editing, onEdit }: TextCellProps) {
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
      label={`${label} of ${product.name}`}
      initial={initial}
      decimal={decimal}
      validate={validate}
      onCancel={() => onEdit(null)}
      onSave={async (value) => {
        if (await save(value)) onEdit(null);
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

function VariantsButton({ product, owner, onVariants }: Props) {
  const text = variantsControl(product, owner);
  return (
    text && (
      <button type="button" className={ui.textButton} aria-label={`${text} of ${product.name}`} onClick={() => onVariants(product)}>
        {text}
      </button>
    )
  );
}

function TrackingButton({ product, owner, onTracking }: Props) {
  const text = trackingControl(product, owner);
  return (
    text && (
      <button type="button" className={ui.textButton} aria-label={`${text}, ${product.name}`} onClick={() => onTracking(product)}>
        {text}
      </button>
    )
  );
}

function LotsButton({ product, owner, onLots }: Props) {
  const text = lotControl(product, owner);
  return (
    text && (
      <button type="button" className={ui.textButton} aria-label={`${text}, ${product.name}`} onClick={() => onLots(product)}>
        {text}
      </button>
    )
  );
}

/** What a product opens. One of several variants has them behind their number, and each has units of its own. */
function RowActions(props: Props) {
  const { product, owner, onSellingUnits } = props;
  const single = (product.variants?.length ?? 1) === 1;
  return (
    <span className={ui.actions}>
      {single && owner && (
        <button
          type="button"
          className={ui.textButton}
          aria-label={`Selling units of ${product.name}`}
          onClick={() => onSellingUnits(product, product.variants?.[0].id)}
        >
          Selling units
        </button>
      )}
      {single && <VariantsButton {...props} />}
      <TrackingButton {...props} />
      <LotsButton {...props} />
      <Link href={`/products/${product.id}/recipe`} className={ui.textButton} aria-label={`Recipe of ${product.name}`}>
        Recipe
      </Link>
    </span>
  );
}

const SaleMark = ({ product }: Pick<Props, "product">) => notForSale(product) && <span className={`${ui.badge} ${ui.draft}`}>Not for sale</span>;

function NameCell(props: Props) {
  const { product, onSave } = props;
  return (
    <TextCell
      {...props}
      field="name"
      label="Name"
      initial={product.name}
      validate={validateProductName}
      save={(value) => onSave(product, productChange("name", value, product))}
    >
      {product.name}
    </TextCell>
  );
}

/** A product with several variants has no one price to edit: their number opens them, each with its own. */
function PriceCell(props: Props) {
  const { product, onPrice } = props;
  const base = basePrice(product);
  if (!base) return product.variants ? <VariantsButton {...props} /> : priceCell(product);
  return (
    <TextCell
      {...props}
      field="price"
      label="Price"
      initial={priceInitial(base)}
      decimal
      validate={validateProductPrice}
      save={(value) => onPrice(product, value)}
    >
      {priceCell(product)}
    </TextCell>
  );
}

function MinimumCell(props: Props) {
  const { product, onSave } = props;
  const fractional = takesFractions(product);
  return (
    <TextCell
      {...props}
      field="minimum"
      label="Minimum"
      initial={minimumInitial(product)}
      decimal={fractional}
      validate={(value) => validateProductMinimum(value, fractional)}
      save={(value) => onSave(product, productChange("minimum", value, product))}
    >
      {minimumLabel(product)}
    </TextCell>
  );
}

export function ProductRow(props: Props) {
  return (
    <tr className={props.product.active ? undefined : ui.inactiveRow}>
      <td>
        <div className={ui.cardLine}>
          <span className={ui.badges}>
            <NameCell {...props} />
            <SaleMark {...props} />
          </span>
          <RowActions {...props} />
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
        per <UnitCell {...props} /> <SaleMark {...props} />
      </div>
      <div className={ui.small}>
        Minimum per delivery date: <MinimumCell {...props} />
      </div>
      <div className={ui.cardLine}>
        <ActiveCell {...props} />
        <RowActions {...props} />
      </div>
    </li>
  );
}
