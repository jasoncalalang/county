"use client";
// What a member does to the lots of one variant, on its own page.
import type { LotView, StockRowView } from "@/lib/api-types";
import { lotName } from "@/lib/dashboard/lots";
import { stockName } from "@/lib/dashboard/stock";
import ui from "../../ui.module.css";
import { LotCountForm } from "./lot-count-dialog";
import { LotReceiveForm } from "./lot-receive-dialog";
import { LotRemoveForm } from "./lot-remove-dialog";
import { StockDialog } from "./stock-dialog";
import { useAsked } from "./use-asked";

const ON_LOT = [
  { label: "Remove", title: "Remove from lot", Form: LotRemoveForm },
  { label: "Count", title: "Count lot", Form: LotCountForm },
];

type Open = { row: StockRowView } & ({ on?: undefined } | { on: (typeof ON_LOT)[number]; lot: LotView });

/** `onDone` reads again what is behind the dialog. */
export function useLotActions(onDone: () => void) {
  const { asked: open, ask, close, done } = useAsked<Open>(onDone);

  const receive = (row: StockRowView) => (
    <button type="button" className={ui.secondary} onClick={() => ask({ row })}>
      Receive into a lot
    </button>
  );
  const buttons = (row: StockRowView, lot: LotView) => (
    <div className={ui.actions}>
      {ON_LOT.map((on) => (
        <button key={on.label} type="button" className={ui.textButton} aria-label={`${on.label}, ${lotName(lot)}`} onClick={() => ask({ row, on, lot })}>
          {on.label}
        </button>
      ))}
    </div>
  );

  const title = open && (open.on ? `${open.on.title}: ${lotName(open.lot)}` : `Receive into a lot: ${stockName(open.row)}`);
  const dialog = (
    <StockDialog title={title ?? ""} productId={open?.row.productId ?? null} onClose={close}>
      {(loaded) => {
        if (!open) return null;
        if (!open.on) return <LotReceiveForm row={open.row} loaded={loaded} onClose={close} onDone={done} />;
        return <open.on.Form loaded={{ ...loaded, lot: open.lot }} onClose={close} onDone={done} />;
      }}
    </StockDialog>
  );
  return { receive, buttons, dialog };
}
