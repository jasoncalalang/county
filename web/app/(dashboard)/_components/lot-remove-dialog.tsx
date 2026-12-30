"use client";
import { useState } from "react";
import { useApi } from "@/lib/dashboard/api";
import { readRemovalForm, saveRemoval, type LotStock } from "@/lib/dashboard/lot-forms";
import { lotName } from "@/lib/dashboard/lots";
import { adjustReasons, saveKey } from "@/lib/dashboard/stock-forms";
import { AmountField, InLot, NoteField, ReasonField, StockFormEnd, useStockForm, type StockFormProps } from "./stock-dialog";

/** Goods of one lot written off, an expired one too. */
export function LotRemoveForm({ loaded, onClose, onDone }: StockFormProps<LotStock>) {
  const api = useApi();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const { stock, message, errors, busy, submit } = useStockForm({ loaded, onDone });

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readRemovalForm(new FormData(event.currentTarget), stock);
    submit(read, (input) => saveRemoval(api, key, stock, input), ({ lot }) => `${lotName(lot)}: ${lot.onHand} in this lot`);
  }

  return (
    <form onSubmit={onSubmit} noValidate>
      <InLot stock={stock} />
      <ReasonField groups={adjustReasons({ lotsTracked: true })} error={errors.reason} />
      <AmountField name="quantity" label={`Quantity in ${stock.unitName}`} error={errors.quantity} />
      <NoteField error={errors.note} />
      <StockFormEnd message={message} busy={busy} action="Save" onClose={onClose} />
    </form>
  );
}
