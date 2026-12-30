"use client";
// The owner turns the lots of a product on, on top of its stock being tracked, or off.
import type { ProductStockView, ProductView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { startLots, stopLots, stopLotsNotes } from "@/lib/dashboard/lot-forms";
import { StockDialog, StockFormEnd, useStockForm, type StockFormProps } from "./stock-dialog";
import { useAsked } from "./use-asked";

interface Change {
  title: (name: string) => string;
  notes: (stock: ProductStockView) => string[];
  action: string;
  save: typeof startLots;
  done: (name: string) => string;
}

const START: Change = {
  title: (name) => `Track the lots of ${name}`,
  notes: () => [
    "From then on, goods come in into a lot: the code on the pack, its expiry date or both. A delivery takes the lots that expire first. What is on hand now stays without a lot.",
  ],
  action: "Track lots",
  save: startLots,
  done: (name) => `${name} is tracked by lot`,
};
const STOP: Change = {
  title: (name) => `Stop tracking the lots of ${name}?`,
  notes: stopLotsNotes,
  action: "Stop lot tracking",
  save: stopLots,
  done: (name) => `${name} is no longer tracked by lot`,
};

/** `onDone` reads again what is behind the dialog. */
export function useLotTracking(onDone: () => void) {
  /** The product as it was when the dialog was asked for. */
  const { asked: product, ask, close, done } = useAsked<ProductView>(onDone);
  const change = product?.lotsTracked ? STOP : START;

  const dialog = (
    <StockDialog title={product ? change.title(product.name) : ""} productId={product?.id ?? null} onClose={close}>
      {(loaded) => <SwitchForm change={change} loaded={loaded} onClose={close} onDone={done} />}
    </StockDialog>
  );
  return { ask, dialog };
}

function SwitchForm({ change, loaded, onClose, onDone }: StockFormProps & { change: Change }) {
  const api = useApi();
  const { stock, message, busy, submit } = useStockForm({ loaded, onDone });

  function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    submit({ ok: true, input: undefined }, () => change.save(api, stock), ({ productName }) => change.done(productName));
  }

  return (
    <form onSubmit={onSubmit}>
      {change.notes(stock).map((note) => (
        <p key={note}>{note}</p>
      ))}
      <StockFormEnd message={message} busy={busy} action={change.action} onClose={onClose} />
    </form>
  );
}
