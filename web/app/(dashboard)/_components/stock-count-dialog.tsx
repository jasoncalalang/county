"use client";
import { useState } from "react";
import { useApi } from "@/lib/dashboard/api";
import { stockTitle } from "@/lib/dashboard/stock";
import { readCountForm, saveCount, saveKey } from "@/lib/dashboard/stock-forms";
import { useShell } from "./shell";
import { AmountField, Figures, NoteField, StockFormEnd, useStockForm, type VariantFormProps } from "./stock-dialog";

/** What is there now becomes what is on hand, unless that changed since the dialog showed it. */
export function StockCountForm({ row, loaded, onClose, onDone }: VariantFormProps) {
  const api = useApi();
  const { branches } = useShell();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const { stock, message, errors, busy, submit } = useStockForm({ loaded, onDone });

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readCountForm(new FormData(event.currentTarget), stock, row);
    submit(read, (input) => saveCount(api, key, stock, row, input), ({ level }) => `${stockTitle(level, branches)}: ${level.onHand} on hand`);
  }

  return (
    <form onSubmit={onSubmit} noValidate>
      <Figures stock={stock} row={row} />
      <AmountField name="counted" label={`Counted in ${stock.unitName}`} hint="Count what open orders hold too." error={errors.counted} />
      <NoteField error={errors.note} />
      <StockFormEnd message={message} busy={busy} action="Save" onClose={onClose} />
    </form>
  );
}
