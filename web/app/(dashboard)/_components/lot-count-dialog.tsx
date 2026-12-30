"use client";
import { useState } from "react";
import { useApi } from "@/lib/dashboard/api";
import { readLotCountForm, saveLotCount, type LotStock } from "@/lib/dashboard/lot-forms";
import { lotName } from "@/lib/dashboard/lots";
import { saveKey } from "@/lib/dashboard/stock-forms";
import { AmountField, InLot, NoteField, StockFormEnd, useStockForm, type StockFormProps } from "./stock-dialog";

/** What is in one lot becomes what was counted, unless that changed since the dialog showed it. */
export function LotCountForm({ loaded, onClose, onDone }: StockFormProps<LotStock>) {
  const api = useApi();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const { stock, message, errors, busy, submit } = useStockForm({ loaded, onDone });

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readLotCountForm(new FormData(event.currentTarget), stock);
    submit(read, (input) => saveLotCount(api, key, stock, input), ({ lot }) => `${lotName(lot)}: ${lot.onHand} in this lot`);
  }

  return (
    <form onSubmit={onSubmit} noValidate>
      <InLot stock={stock} />
      <AmountField name="counted" label={`Counted in ${stock.unitName}`} hint="Count what open orders hold too." error={errors.counted} />
      <NoteField error={errors.note} />
      <StockFormEnd message={message} busy={busy} action="Save" onClose={onClose} />
    </form>
  );
}
