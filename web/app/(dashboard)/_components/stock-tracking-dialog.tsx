"use client";
// The owner starts to track a product's stock, from a count of each of its variants, or stops.
import { useState } from "react";
import type { ProductView, StockRowView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { atBranchText } from "@/lib/dashboard/branches";
import { openingNote, stockName, stockRowKey } from "@/lib/dashboard/stock";
import { countedField, openingFigures, readOpeningForm, startTracking, stopTracking } from "@/lib/dashboard/stock-forms";
import { useShell } from "./shell";
import { AmountField, StockDialog, StockFormEnd, useStockForm, type StockFormProps } from "./stock-dialog";

interface Props {
  /** The product as it was when the dialog was asked for, or null while there is none. */
  product: ProductView | null;
  onClose: () => void;
  onDone: () => void;
}

export function StockTrackingDialog({ product, onClose, onDone }: Props) {
  const Form = product?.stockTracked ? StopForm : StartForm;
  const title = product?.stockTracked ? `Stop tracking the stock of ${product.name}?` : `Track the stock of ${product?.name}`;
  return (
    <StockDialog title={title} productId={product?.id ?? null} onClose={onClose}>
      {(loaded) => <Form loaded={loaded} onClose={onClose} onDone={onDone} />}
    </StockDialog>
  );
}

function StartForm({ loaded, onClose, onDone }: StockFormProps) {
  const api = useApi();
  const { branches } = useShell();
  const { stock, message, errors, busy, submit } = useStockForm({ loaded, onDone });

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readOpeningForm(new FormData(event.currentTarget), stock);
    submit(read, (input) => startTracking(api, stock, input, branches), ({ productName }) => `${productName} is tracked`);
  }

  return (
    <form onSubmit={onSubmit} noValidate>
      <p>{openingNote(stock)}</p>
      {stock.variants.map((variant) => (
        <OpeningCount key={stockRowKey(variant)} variant={variant} fractional={stock.fractional} error={errors[countedField(variant)]} />
      ))}
      <StockFormEnd message={message} busy={busy} action="Start tracking" onClose={onClose} />
    </form>
  );
}

function OpeningCount({ variant, fractional, error }: { variant: StockRowView; fractional: boolean; error?: string }) {
  const { branches } = useShell();
  const [typed, setTyped] = useState("");
  return (
    <AmountField
      name={countedField(variant)}
      label={atBranchText(stockName(variant), branches, variant)}
      hint={openingFigures(variant, typed, fractional)}
      error={error}
      onType={setTyped}
    />
  );
}

function StopForm({ loaded, onClose, onDone }: StockFormProps) {
  const api = useApi();
  const { stock, message, busy, submit } = useStockForm({ loaded, onDone });

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    submit({ ok: true, input: undefined }, () => stopTracking(api, stock), ({ productName }) => `${productName} is no longer tracked`);
  }

  return (
    <form onSubmit={onSubmit}>
      <p>Its history stays, but a delivery no longer lowers what is on hand, so starting again needs a new count.</p>
      <StockFormEnd message={message} busy={busy} action="Stop tracking" onClose={onClose} />
    </form>
  );
}
