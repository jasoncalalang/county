"use client";
// Receives what came for a purchase order (plan PI14): what is still to come of it is read when it opens.
import { useCallback, useState } from "react";
import type { ReceivingRowView, ReceivingView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import { purchaseTitle } from "@/lib/dashboard/purchase-orders";
import { overText, receivingPath } from "@/lib/dashboard/receiving";
import { useLoad } from "@/lib/dashboard/use-load";
import { Dialog, DialogNotice } from "./dialog";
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
  // What it is by now, once a save was told that nothing more can be received: null when it was cancelled.
  const [ended, setEnded] = useState<ReceivingView | null>();
  const cancelled = ended === null || hasStatus(error, 404);
  const now = ended ?? (cancelled ? null : data);
  const over = now || cancelled ? overText(now) : null;
  if (now && !over) return <ReceiveForm loaded={now} onOver={setEnded} onClose={onClose} />;
  return (
    <DialogNotice text={over ?? (error ? "Could not load this, try again" : "Loading…")} onClose={onClose}>
      {now && <PurchaseReceipts receipts={now.receipts} lines={now.lines} />}
    </DialogNotice>
  );
}
