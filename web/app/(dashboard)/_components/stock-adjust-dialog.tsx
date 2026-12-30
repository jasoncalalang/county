"use client";
import { useState } from "react";
import { useApi } from "@/lib/dashboard/api";
import { stockName } from "@/lib/dashboard/stock";
import { adjustReasons, readAdjustForm, saveAdjustment, saveKey } from "@/lib/dashboard/stock-forms";
import { AmountField, Figures, NoteField, ReasonField, StockFormEnd, useStockForm, type VariantFormProps } from "./stock-dialog";

/** Stock of a variant that came in or went out: the reason says which. */
export function StockAdjustForm({ row, loaded, onClose, onDone }: VariantFormProps) {
  const api = useApi();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const { stock, message, errors, busy, submit } = useStockForm({ loaded, onDone });

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readAdjustForm(new FormData(event.currentTarget), stock);
    submit(read, (input) => saveAdjustment(api, key, stock, row.id, input), ({ level }) => `${stockName(level)}: ${level.onHand} on hand`);
  }

  return (
    <form onSubmit={onSubmit} noValidate>
      <Figures stock={stock} row={row} />
      <ReasonField groups={adjustReasons(stock)} error={errors.reason} />
      <AmountField name="quantity" label={`Quantity in ${stock.unitName}`} error={errors.quantity} />
      <NoteField error={errors.note} />
      <StockFormEnd message={message} busy={busy} action="Save" onClose={onClose} />
    </form>
  );
}
