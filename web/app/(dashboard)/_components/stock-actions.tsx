"use client";
// What a member does to a variant's stock, shared by the Stock list and a variant's history.
import { useState } from "react";
import type { StockRowView } from "@/lib/api-types";
import { rowActions } from "@/lib/dashboard/lots";
import { isOwner } from "@/lib/dashboard/roles";
import { stockName, type StockAction } from "@/lib/dashboard/stock";
import ui from "../../ui.module.css";
import { ReorderPointForm } from "./reorder-point-dialog";
import { useShell } from "./shell";
import { StockAdjustForm } from "./stock-adjust-dialog";
import { StockCountForm } from "./stock-count-dialog";
import { StockDialog, type VariantFormProps } from "./stock-dialog";

const DIALOGS: Record<StockAction, { title: (name: string, byLot?: boolean) => string; Form: (props: VariantFormProps) => React.ReactNode }> = {
  adjust: { title: (name, byLot) => `${byLot ? "Removed without a lot" : "Received or removed"}: ${name}`, Form: StockAdjustForm },
  count: { title: (name) => `Count ${name}`, Form: StockCountForm },
  reorder: { title: (name) => `Reorder point of ${name}`, Form: ReorderPointForm },
};

/** `onDone` reads again what is behind the dialog. */
export function useStockActions(onDone: () => void) {
  const { role } = useShell();
  const [open, setOpen] = useState<{ action: StockAction; row: StockRowView } | null>(null);
  const { title, Form } = DIALOGS[open?.action ?? "adjust"];
  // A save may be answered after its dialog was closed and another opened: that one stays.
  const close = () => setOpen((now) => (now === open ? null : now));

  /** `first` stands before them: what the screen itself offers for the row. */
  const buttons = (row: StockRowView, first?: React.ReactNode) => (
    <div className={ui.actions}>
      {first}
      {rowActions(row, isOwner(role)).map(({ action, label }) => (
        <button key={action} type="button" className={ui.textButton} onClick={() => setOpen({ action, row })}>
          {label}
        </button>
      ))}
    </div>
  );

  const dialog = (
    <StockDialog title={open ? title(stockName(open.row), open.row.lotsTracked) : ""} productId={open?.row.productId ?? null} onClose={close}>
      {(loaded) =>
        open && (
          <Form
            row={open.row}
            loaded={loaded}
            onClose={close}
            onDone={() => {
              close();
              onDone();
            }}
          />
        )
      }
    </StockDialog>
  );

  return { buttons, dialog };
}
