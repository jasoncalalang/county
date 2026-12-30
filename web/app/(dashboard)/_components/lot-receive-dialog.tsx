"use client";
import { useState } from "react";
import { useApi } from "@/lib/dashboard/api";
import { expiryHint, readReceiveForm, saveReceipt } from "@/lib/dashboard/lot-forms";
import { lotName } from "@/lib/dashboard/lots";
import { REASONS, saveKey } from "@/lib/dashboard/stock-forms";
import { AmountField, Figures, NoteField, ReasonField, StockField, StockFormEnd, useStockForm, type VariantFormProps } from "./stock-dialog";

const GOODS_IN = REASONS.filter(({ adds }) => adds);

/** Goods that came in, into the lot of the code and the date on the pack. */
export function LotReceiveForm({ row, loaded, onClose, onDone }: VariantFormProps) {
  const api = useApi();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const [date, setDate] = useState("");
  const { stock, message, errors, busy, submit } = useStockForm({ loaded, onDone });

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const { badInput } = (form.elements.namedItem("expiresOn") as HTMLInputElement).validity;
    const read = readReceiveForm(new FormData(form), stock, new Date(), badInput);
    submit(read, (input) => saveReceipt(api, key, stock, row.id, input), ({ lot }) => `${lotName(lot)}: ${lot.onHand} in this lot`);
  }

  return (
    <form onSubmit={onSubmit} noValidate>
      <Figures stock={stock} row={row} />
      <ReasonField groups={GOODS_IN} error={errors.reason} />
      <AmountField name="quantity" label={`Quantity in ${stock.unitName}`} error={errors.quantity} />
      <StockField name="code" label="Lot code" hint="Off the pack: its lot code, its expiry date or both." error={errors.code}>
        {(input) => <input {...input} autoComplete="off" />}
      </StockField>
      <StockField name="expiresOn" label="Expiry date" hint={expiryHint(date, new Date()) ?? undefined} error={errors.expiresOn}>
        {(input) => <input {...input} type="date" onChange={(event) => setDate(event.target.value)} />}
      </StockField>
      <NoteField error={errors.note} />
      <StockFormEnd message={message} busy={busy} action="Save" onClose={onClose} />
    </form>
  );
}
