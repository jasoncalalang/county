"use client";
// The owner corrects the code or the date of a lot that was typed wrong (plan PI12).
import type { LotDetailView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { readCorrectForm, saveCorrection, type LotStock } from "@/lib/dashboard/lot-forms";
import { lotName } from "@/lib/dashboard/lots";
import { LotFields, unfinishedDate } from "./lot-fields";
import { StockDialog, StockFormEnd, useStockForm, type StockFormProps } from "./stock-dialog";
import { useAsked } from "./use-asked";

/** `onDone` reads again what is behind the dialog. */
export function useLotCorrection(onDone: () => void) {
  /** The lot as it was when the dialog was asked for. */
  const { asked: lot, ask, close, done } = useAsked<LotDetailView>(onDone);
  const dialog = (
    <StockDialog title={lot ? `Correct ${lotName(lot)}` : ""} productId={lot?.productId ?? null} onClose={close}>
      {(loaded) => lot && <CorrectForm loaded={{ ...loaded, lot }} onClose={close} onDone={done} />}
    </StockDialog>
  );
  return { ask, dialog };
}

function CorrectForm({ loaded, onClose, onDone }: StockFormProps<LotStock>) {
  const api = useApi();
  const { stock, message, errors, busy, submit } = useStockForm({ loaded, onDone });

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const read = readCorrectForm(new FormData(form), new Date(), unfinishedDate(form));
    submit(read, (input) => saveCorrection(api, stock, input), (lot) => `Corrected to ${lotName(lot)}`);
  }

  return (
    <form onSubmit={onSubmit} noValidate>
      <p>What the lot holds and its history stay as they are.</p>
      <LotFields errors={errors} lot={stock.lot} />
      <StockFormEnd message={message} busy={busy} action="Save" onClose={onClose} />
    </form>
  );
}
