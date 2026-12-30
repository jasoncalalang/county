"use client";
// The lines of a purchase order's form (plan PI14): what is bought, by which unit, and what it costs.
import type { UnitView } from "@/lib/api-types";
import {
  byOwnUnit,
  goodsFor,
  rowFigures,
  unitsFor,
  withGoods,
  withoutLine,
  withTyped,
  withUnit,
  type Goods,
  type PrefillFrom,
  type PurchaseDraft,
  type PurchaseErrors,
  type PurchaseRow,
  type RowErrors,
} from "@/lib/dashboard/purchase-form";
import { formatMoney } from "@/lib/format";
import ui from "../../ui.module.css";

interface Props {
  draft: PurchaseDraft;
  /** Everything that can be bought. */
  goods: Goods[];
  /** What a line is filled in from once its item is chosen. */
  from: PrefillFrom;
  errors: PurchaseErrors["rows"];
  onChange: (draft: PurchaseDraft) => void;
}

export function PurchaseRows({ draft, goods, from, errors, onChange }: Props) {
  return (
    <ul className={`${ui.recipeRows} ${ui.purchaseRows}`} aria-label="Items">
      {draft.rows.map((row) => (
        <Row
          key={row.key}
          row={row}
          goods={goodsFor(draft, row.key, goods)}
          units={from.units}
          errors={errors?.[row.key] ?? {}}
          onGoods={(chosen) => onChange(withGoods(draft, row.key, chosen, from))}
          onUnit={(unitId) => onChange(withUnit(draft, row.key, unitId))}
          onType={(typed) => onChange(withTyped(draft, row.key, typed))}
          onRemove={() => onChange(withoutLine(draft, row.key))}
        />
      ))}
    </ul>
  );
}

interface RowProps {
  row: PurchaseRow;
  goods: Goods[];
  units: UnitView[];
  errors: RowErrors;
  onGoods: (goods: Goods | null) => void;
  onUnit: (unitId: string) => void;
  onType: (typed: Partial<Pick<PurchaseRow, "contains" | "quantity" | "cost">>) => void;
  onRemove: () => void;
}

function Row({ row, goods, units, errors, onGoods, onUnit, onType, onRemove }: RowProps) {
  const figures = rowFigures(row, units);
  const unitName = units.find(({ id }) => String(id) === row.unitId)?.name ?? "unit";
  return (
    <li>
      <Labelled of={row} name="goods" label="Item" error={errors.goods}>
        {(input) => (
          <select {...input} value={row.goods?.variantId ?? ""} onChange={(e) => onGoods(goods.find(({ variantId }) => String(variantId) === e.target.value) ?? null)}>
            <option value="">Choose an item</option>
            {goods.map(({ variantId, name, active }) => (
              <option key={variantId} value={variantId}>
                {active ? name : `${name} (no longer in use)`}
              </option>
            ))}
          </select>
        )}
      </Labelled>
      {row.goods && (
        <>
          <Labelled of={row} name="quantity" label="Quantity" error={errors.quantity}>
            {(input) => <input {...input} inputMode="decimal" autoComplete="off" value={row.quantity} onChange={(e) => onType({ quantity: e.target.value })} />}
          </Labelled>
          <Labelled of={row} name="unit" label="Unit" error={errors.unit}>
            {(input) => (
              <select {...input} value={row.unitId} onChange={(e) => onUnit(e.target.value)}>
                {unitsFor(row, units).map(({ id, label }) => (
                  <option key={id} value={id}>
                    {label}
                  </option>
                ))}
              </select>
            )}
          </Labelled>
          {!byOwnUnit(row) && (
            <Labelled of={row} name="contains" label={`${row.goods.baseUnitName} in one ${unitName}`} error={errors.contains}>
              {(input) => <input {...input} inputMode="numeric" autoComplete="off" value={row.contains} onChange={(e) => onType({ contains: e.target.value })} />}
            </Labelled>
          )}
          <Labelled of={row} name="cost" label={`Cost of one ${unitName}`} error={errors.cost}>
            {(input) => <input {...input} inputMode="decimal" autoComplete="off" value={row.cost} onChange={(e) => onType({ cost: e.target.value })} />}
          </Labelled>
        </>
      )}
      <div className={ui.purchaseRowEnd}>
        <span className={ui.num}>{figures && `${figures.amount}: ${formatMoney(figures.total)}`}</span>
        <button type="button" className={ui.textButton} aria-label={`Remove ${row.goods?.name ?? "this line"}`} onClick={onRemove}>
          Remove
        </button>
      </div>
    </li>
  );
}

interface LabelledProps {
  of: PurchaseRow;
  name: string;
  label: string;
  error?: string;
  children: (input: { id: string; "aria-invalid": boolean }) => React.ReactNode;
}

function Labelled({ of, name, label, error, children }: LabelledProps) {
  const id = `line-${of.key}-${name}`;
  return (
    <div className={ui.field}>
      <label htmlFor={id} className={ui.label}>
        {label}
      </label>
      {children({ id, "aria-invalid": Boolean(error) })}
      {error && <span className={ui.fieldError}>{error}</span>}
    </div>
  );
}
