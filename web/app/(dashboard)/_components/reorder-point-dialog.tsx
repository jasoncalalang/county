"use client";
import { useApi } from "@/lib/dashboard/api";
import { stockTitle } from "@/lib/dashboard/stock";
import { readReorderForm, rowIn, saveReorderPoint } from "@/lib/dashboard/stock-forms";
import { useShell } from "./shell";
import { AmountField, Figures, StockFormEnd, useStockForm, type VariantFormProps } from "./stock-dialog";

/** The owner says how little available is a reason to order a variant again. */
export function ReorderPointForm({ row, loaded, onClose, onDone }: VariantFormProps) {
  const api = useApi();
  const { branches } = useShell();
  const { stock, message, errors, busy, submit } = useStockForm({ loaded, onDone });
  const point = rowIn(loaded, row).reorderPoint;

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readReorderForm(new FormData(event.currentTarget), stock);
    submit(read, (input) => saveReorderPoint(api, stock, row, input), (saved) => `Reorder point of ${stockTitle(saved, branches)} saved`);
  }

  return (
    <form onSubmit={onSubmit} noValidate>
      <Figures stock={stock} row={row} />
      <AmountField
        name="reorderPoint"
        label={`Order again at, in ${stock.unitName}`}
        hint="It is marked low once this much or less is available. Leave it empty for no mark."
        initial={point?.toString()}
        error={errors.reorderPoint}
      />
      <StockFormEnd message={message} busy={busy} action="Save" onClose={onClose} />
    </form>
  );
}
