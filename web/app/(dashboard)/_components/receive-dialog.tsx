"use client";
// Receives what came for a purchase order (plan PI14): what is still to come of it is read when it opens.
import { useCallback, useState } from "react";
import type { ReceivingRowView, ReceivingView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import { purchaseTitle } from "@/lib/dashboard/purchase-orders";
import { overText, receivingPath } from "@/lib/dashboard/receiving";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { PurchaseReceipts } from "./purchase-receipts";
import { ReceiveForm } from "./receive-form";

interface Props {
  /** The purchase order, or null while the dialog is closed. */
  order: ReceivingRowView | null;
  /** Saved or not: the dialog goes. */
  onClose: () => void;
}

export function ReceiveDialog({ order, onClose }: Props) {
  return (
    <Dialog open={order !== null} title={order ? `Receive ${purchaseTitle(order.number).toLowerCase()}` : ""} onClose={onClose}>
      {order && <Loaded id={order.id} onClose={onClose} />}
    </Dialog>
  );
}

function Loaded({ id, onClose }: { id: number; onClose: () => void }) {
  const api = useApi();
  const fetchOrder = useCallback(() => api.get<ReceivingView>(receivingPath(id)), [api, id]);
  const { data, error } = useLoad(fetchOrder, { enabled: api.ready });
  // What it is by now, once a save was told that nothing more can be received.
  const [ended, setEnded] = useState<{ order: ReceivingView | null } | null>(null);
  const now = ended ? ended.order : hasStatus(error, 404) ? null : data;
  const over = ended || now || hasStatus(error, 404) ? overText(now) : null;
  if (now && !over) return <ReceiveForm loaded={now} onOver={(order) => setEnded({ order })} onClose={onClose} />;
  return (
    <>
      <p role="status">{over ?? (error ? "Could not load this, try again" : "Loading…")}</p>
      {now && <PurchaseReceipts receipts={now.receipts} lines={now.lines} />}
      <DialogActions>
        <button type="button" className={ui.secondary} onClick={onClose}>
          Close
        </button>
      </DialogActions>
    </>
  );
}
