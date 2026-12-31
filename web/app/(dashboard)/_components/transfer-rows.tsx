"use client";
// The lines of the form that moves stock (plan PI15): what goes, of which lot, and how much of it.
import { useCallback } from "react";
import { useApi } from "@/lib/dashboard/api";
import { lotsOf } from "@/lib/dashboard/lot-forms";
import {
  lotChoices,
  movableAt,
  withGoods,
  withLine,
  withoutLine,
  withTyped,
  type Movable,
  type TransferDraft,
  type TransferErrors,
  type TransferRow,
  type TransferRowErrors,
} from "@/lib/dashboard/transfer-form";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";
import { StockField } from "./stock-dialog";

interface Props {
  /** Where the goods leave. */
  branchId: number;
  draft: TransferDraft;
  errors: TransferErrors;
  onChange: (draft: TransferDraft) => void;
}

export function TransferRows({ branchId, draft, errors, onChange }: Props) {
  const api = useApi();
  const fetchGoods = useCallback(() => movableAt(api.get, branchId), [api, branchId]);
  const { data: goods, error } = useLoad(fetchGoods, { enabled: api.ready });
  if (!goods) return <p role="status">{error ? "Could not load the stock, try again" : "Loading…"}</p>;
  if (goods.length === 0) return <p role="status">There is no stock here to move.</p>;
  const longer = withLine(draft);
  return (
    <>
      <ul className={`${ui.recipeRows} ${ui.purchaseRows}`} aria-label="Items">
        {draft.rows.map((row) => (
          <Row
            key={row.key}
            row={row}
            branchId={branchId}
            goods={goods}
            errors={errors.rows?.[row.key] ?? {}}
            onGoods={(chosen) => onChange(withGoods(draft, row.key, chosen))}
            onType={(typed) => onChange(withTyped(draft, row.key, typed))}
            onRemove={() => onChange(withoutLine(draft, row.key))}
          />
        ))}
      </ul>
      {errors.lines && <p className={ui.fieldError}>{errors.lines}</p>}
      <button type="button" className={ui.textButton} disabled={longer === draft} onClick={() => onChange(longer)}>
        Add item
      </button>
    </>
  );
}

interface RowProps {
  row: TransferRow;
  branchId: number;
  goods: Movable[];
  errors: TransferRowErrors;
  onGoods: (goods: Movable | null) => void;
  onType: (typed: Partial<Pick<TransferRow, "lot" | "quantity">>) => void;
  onRemove: () => void;
}

function Row({ row: { key, goods: chosen, lot, quantity }, branchId, goods, errors, onGoods, onType, onRemove }: RowProps) {
  return (
    <li>
      <StockField name={`goods-${key}`} label="Item" error={errors.goods}>
        {(input) => (
          <select {...input} value={chosen?.variantId ?? ""} onChange={(event) => onGoods(goods.find(({ variantId }) => String(variantId) === event.target.value) ?? null)}>
            <option value="">Choose an item</option>
            {goods.map(({ variantId, name, onHand, unitName }) => (
              <option key={variantId} value={variantId}>
                {name} ({onHand} {unitName})
              </option>
            ))}
          </select>
        )}
      </StockField>
      {chosen?.lotsTracked && <Lots key={chosen.variantId} name={`lot-${key}`} goods={chosen} branchId={branchId} lot={lot} error={errors.lot} onChoose={(each) => onType({ lot: each })} />}
      {chosen && (
        <StockField name={`quantity-${key}`} label={`Quantity in ${chosen.unitName}`} error={errors.quantity}>
          {(input) => (
            <input
              {...input}
              inputMode={chosen.fractional ? "decimal" : "numeric"}
              autoComplete="off"
              value={quantity}
              onChange={(event) => onType({ quantity: event.target.value })}
            />
          )}
        </StockField>
      )}
      <div className={ui.purchaseRowEnd}>
        <span />
        <button type="button" className={ui.textButton} aria-label={`Remove ${chosen?.name ?? "this line"}`} onClick={onRemove}>
          Remove
        </button>
      </div>
    </li>
  );
}

interface LotsProps {
  name: string;
  goods: Movable;
  branchId: number;
  lot: string;
  error?: string;
  onChoose: (lot: string) => void;
}

/** The lots of a line's goods at the branch they leave. */
function Lots({ name, goods, branchId, lot, error, onChoose }: LotsProps) {
  const api = useApi();
  const fetchLots = useCallback(() => lotsOf(api, goods.variantId, branchId), [api, goods.variantId, branchId]);
  const { data, error: failure } = useLoad(fetchLots, { enabled: api.ready });
  if (!data) return <p role="status">{failure ? "Could not load the lots, try again" : "Loading…"}</p>;
  return (
    <StockField name={name} label="Lot" error={error}>
      {(input) => (
        <select {...input} value={lot} onChange={(event) => onChoose(event.target.value)}>
          <option value="">Choose a lot</option>
          {lotChoices(goods, data.items).map(({ value, label }) => (
            <option key={value} value={value}>
              {label}
            </option>
          ))}
        </select>
      )}
    </StockField>
  );
}
