"use client";
// The owner turns the lots of a product on, on top of its stock being tracked, or off.
import { useState } from "react";
import type { ProductView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { startLots, stopLots } from "@/lib/dashboard/lot-forms";
import { StockDialog, StockFormEnd, useStockForm, type StockFormProps } from "./stock-dialog";

const START = {
  title: (name: string) => `Track the lots of ${name}`,
  note: "From then on, goods come in into a lot: the code on the pack, its expiry date or both. A delivery takes the lots that expire first. What is on hand now stays without a lot.",
  action: "Track lots",
  save: startLots,
  done: (name: string) => `${name} is tracked by lot`,
};
const STOP: typeof START = {
  title: (name) => `Stop tracking the lots of ${name}?`,
  note: "Its lots have to be empty first. They stay in its history, and goods then come in without a lot.",
  action: "Stop lot tracking",
  save: stopLots,
  done: (name) => `${name} is no longer tracked by lot`,
};

/** `onDone` reads again what is behind the dialog. */
export function useLotTracking(onDone: () => void) {
  /** The product as it was when the dialog was asked for. */
  const [product, setProduct] = useState<ProductView | null>(null);
  // A save may be answered after its dialog was closed and another opened: that one stays.
  const close = () => setProduct((now) => (now === product ? null : now));
  const change = product?.lotsTracked ? STOP : START;

  const dialog = (
    <StockDialog title={product ? change.title(product.name) : ""} productId={product?.id ?? null} onClose={close}>
      {(loaded) => (
        <SwitchForm
          change={change}
          loaded={loaded}
          onClose={close}
          onDone={() => {
            close();
            onDone();
          }}
        />
      )}
    </StockDialog>
  );
  return { ask: setProduct, dialog };
}

function SwitchForm({ change, loaded, onClose, onDone }: StockFormProps & { change: typeof START }) {
  const api = useApi();
  const { stock, message, busy, submit } = useStockForm({ loaded, onDone });

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    submit({ ok: true, input: undefined }, () => change.save(api, stock), ({ productName }) => change.done(productName));
  }

  return (
    <form onSubmit={onSubmit}>
      <p>{change.note}</p>
      <StockFormEnd message={message} busy={busy} action={change.action} onClose={onClose} />
    </form>
  );
}
