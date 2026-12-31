"use client";
// The form of what came for a purchase order (plan PI14): how much of each line and the lot it enters,
// with what the save adds to the stock and what came before.
import { useState } from "react";
import type { ReceivingLineView, ReceivingView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { readCorrectForm } from "@/lib/dashboard/lot-forms";
import { LOT_HINT } from "@/lib/dashboard/production";
import {
  arrivalNotes,
  arrivalRows,
  equals,
  lineProgress,
  namesALot,
  readArrival,
  receivedText,
  savePurchaseReceipt,
  unitsOf,
  withUnit,
  type ArrivalErrors,
  type ArrivalRow,
  type TypedIn,
} from "@/lib/dashboard/receiving";
import { field, saveKey } from "@/lib/dashboard/stock-forms";
import { lineName } from "@/lib/items";
import ui from "../../ui.module.css";
import { LotFields, unfinishedDate } from "./lot-fields";
import { PurchaseReceipts } from "./purchase-receipts";
import { useShell } from "./shell";
import { StockField, StockFormEnd } from "./stock-dialog";

interface Props {
  loaded: ReceivingView;
  /** Nothing more can be received: with the purchase order as it is now, null for a cancelled one. */
  onOver: (order: ReceivingView | null) => void;
  onClose: () => void;
}

export function ReceiveForm({ loaded, onOver, onClose }: Props) {
  const api = useApi();
  const { toast } = useShell();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const [order, setOrder] = useState(loaded);
  const [rows, setRows] = useState(() => arrivalRows(loaded));
  const [errors, setErrors] = useState<ArrivalErrors>({});
  const [changed, setChanged] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const adds = arrivalNotes(rows, order);
  const change = (row: ArrivalRow) => setRows(rows.map((each) => (each.lineId === row.lineId ? row : each)));

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const typed = event.currentTarget;
    const data = new FormData(typed);
    const lotOf = (line: number) => readCorrectForm(data, new Date(), unfinishedDate(typed, line), line);
    const read = readArrival(rows, order, { reference: field(data, "reference"), lotOf });
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    const save = await savePurchaseReceipt(api, key, order, read.input);
    setBusy(false);
    setChanged(save.kind === "changed" ? save.message : null);
    switch (save.kind) {
      case "refused":
        return setErrors(save.errors);
      case "changed":
        return setOrder(save.order);
      case "over":
        return onOver(save.order);
      case "saved":
        toast(receivedText(save.order));
        return onClose();
    }
  }

  return (
    <form onSubmit={submit} noValidate>
      <ul className={ui.recipeRows} aria-label="Items">
        {rows.map((row) => {
          const line = order.lines.find(({ id }) => id === row.lineId);
          return line && <Came key={row.lineId} row={row} line={line} errors={errors.lines?.[row.lineId] ?? {}} onChange={change} />;
        })}
      </ul>
      <StockField name="reference" label="Supplier's delivery receipt no. (optional)" error={errors.reference}>
        {(input) => <input {...input} autoComplete="off" />}
      </StockField>
      {adds.length > 0 && (
        <>
          <h3 className={ui.label}>What this adds to the stock</h3>
          <ul aria-label="What this adds to the stock" className={ui.note}>
            {adds.map((each, i) => (
              <li key={i}>{each}</li>
            ))}
          </ul>
        </>
      )}
      <StockFormEnd message={errors.form ?? changed} busy={busy} action="Save" onClose={onClose}>
        <PurchaseReceipts receipts={order.receipts} lines={order.lines} />
      </StockFormEnd>
    </form>
  );
}

interface CameProps {
  row: ArrivalRow;
  line: ReceivingLineView;
  errors: { quantity?: string; code?: string; expiresOn?: string };
  onChange: (row: ArrivalRow) => void;
}

/** What came of one line, in the unit it was bought in or the product's own, and the lot it enters. */
function Came({ row, line, errors, onChange }: CameProps) {
  const units = unitsOf(line);
  const both = equals(row, line);
  return (
    <li className={ui.arrival}>
      <div className={ui.note}>
        <strong>{lineName(line.productName, line.variantLabel)}</strong>
        <div className={ui.small}>{lineProgress(line)}</div>
      </div>
      <StockField name={`quantity-${line.id}`} label={units.length > 1 ? "Quantity" : `Quantity in ${line.baseUnitName}`} hint={both ?? undefined} error={errors.quantity}>
        {(input) => <input {...input} inputMode="decimal" autoComplete="off" value={row.quantity} onChange={(event) => onChange({ ...row, quantity: event.target.value })} />}
      </StockField>
      {units.length > 1 && (
        <StockField name={`unit-${line.id}`} label="Unit">
          {(input) => (
            <select {...input} value={row.unit} onChange={(event) => onChange(withUnit(row, line, event.target.value as TypedIn))}>
              {units.map(({ unit, label }) => (
                <option key={unit} value={unit}>
                  {label}
                </option>
              ))}
            </select>
          )}
        </StockField>
      )}
      {namesALot(line) && (
        <>
          <LotFields errors={errors} line={line.id} />
          <p className={ui.small}>{LOT_HINT}</p>
        </>
      )}
    </li>
  );
}
