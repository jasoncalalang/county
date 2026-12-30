"use client";
// What the owner does with a purchase order that is no draft any more (plan PI14).
import type { PurchaseOrderView } from "@/lib/api-types";
import { purchaseActions, type PurchaseAction } from "@/lib/dashboard/purchase-orders";
import { purchaseText } from "@/lib/dashboard/purchase-text";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { useShell } from "./shell";

interface Props {
  order: PurchaseOrderView;
  busy: boolean;
  onAsk: (ending: PurchaseEnding) => void;
}

export function PurchaseActions({ order, busy, onAsk }: Props) {
  const { business, toast } = useShell();
  const may = (action: PurchaseAction) => purchaseActions(order.status).includes(action);
  const text = purchaseText(order, business.name);

  async function copy(copied: string) {
    try {
      await navigator.clipboard.writeText(copied);
      toast("Purchase order copied");
    } catch {
      toast("Could not copy. Print it instead.", "error");
    }
  }

  return (
    <div className={ui.actions}>
      {may("cancel") && (
        <button type="button" className={ui.dangerButton} disabled={busy} onClick={() => onAsk("cancel")}>
          Cancel purchase order
        </button>
      )}
      {may("close") && (
        <button type="button" className={ui.secondary} disabled={busy} onClick={() => onAsk("close")}>
          Close
        </button>
      )}
      {may("copy") && text && (
        <button type="button" className={ui.secondary} onClick={() => copy(text)}>
          Copy as text
        </button>
      )}
      {may("print") && (
        <button type="button" className={ui.primary} onClick={() => window.print()}>
          Print
        </button>
      )}
    </div>
  );
}

/** The two that cannot be taken back, which are asked first. */
export type PurchaseEnding = "close" | "cancel";

const ASKED: Record<PurchaseEnding, { what: string; then: string }> = {
  close: { what: "Close purchase order", then: "Nothing more is to come of it. It stays in the list as it was ordered." },
  cancel: { what: "Cancel purchase order", then: "It stays in the list as cancelled, and is no longer an order. If you gave it to the supplier, tell them." },
};

export function PurchaseEndDialog({ order, ending, onClose, onEnd }: { order: PurchaseOrderView; ending: PurchaseEnding | null; onClose: () => void; onEnd: (ending: PurchaseEnding) => void }) {
  return (
    <Dialog open={ending !== null} title={ending ? `${ASKED[ending].what} ${order.number}?` : ""} onClose={onClose}>
      {ending && (
        <>
          <p>{ASKED[ending].then}</p>
          <DialogActions>
            <button type="button" className={ui.secondary} onClick={onClose}>
              Keep it
            </button>
            <button type="button" className={`${ui.primary} ${ui.dangerPrimary}`} onClick={() => onEnd(ending)}>
              {ASKED[ending].what}
            </button>
          </DialogActions>
        </>
      )}
    </Dialog>
  );
}
