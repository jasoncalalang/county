"use client";
import { useState } from "react";
import { useApi } from "@/lib/dashboard/api";
import { readSortForm, saveSort } from "@/lib/dashboard/lot-forms";
import { lotName, withoutLot } from "@/lib/dashboard/lots";
import { saveKey } from "@/lib/dashboard/stock-forms";
import { LotFields, unfinishedDate } from "./lot-fields";
import { AmountField, NoteField, StockFormEnd, useStockForm, type VariantFormProps } from "./stock-dialog";
import ui from "../../ui.module.css";

/** Goods already on hand and in no lot, into the lot of the code and the date on the pack. */
export function LotSortForm({ row, loaded, onClose, onDone }: VariantFormProps) {
  const api = useApi();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const { stock, message, errors, busy, submit } = useStockForm({ loaded, onDone });
  const now = stock.variants.find(({ id }) => id === row.id) ?? row;

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const read = readSortForm(new FormData(form), stock, new Date(), unfinishedDate(form));
    submit(read, (input) => saveSort(api, key, stock, row.id, input), ({ lot }) => `${lotName(lot)}: ${lot.onHand} in this lot`);
  }

  return (
    <form onSubmit={onSubmit} noValidate>
      <p className={ui.small}>{withoutLot(now)}</p>
      <AmountField name="quantity" label={`Quantity in ${stock.unitName}`} error={errors.quantity} />
      <LotFields errors={errors} />
      <NoteField error={errors.note} />
      <StockFormEnd message={message} busy={busy} action="Save" onClose={onClose} />
    </form>
  );
}
