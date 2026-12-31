"use client";
// One purchase order (plan PI14): its form while it is a draft, then the paper that was ordered.
// The page printed is the paper, whatever it is that is on the screen.
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import type { PurchaseOrderView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import { purchaseAt } from "@/lib/dashboard/purchase-orders";
import { cancelPurchase, closePurchase, orderPurchase, type PurchaseMove } from "@/lib/dashboard/purchase-saves";
import { useLoad } from "@/lib/dashboard/use-load";
import { PurchaseBadge } from "../../../_components/badges";
import { OwnerOnly } from "../../../_components/owner-only";
import { PurchaseActions, PurchaseEndDialog, type PurchaseEnding } from "../../../_components/purchase-actions";
import { PurchaseOrderForm } from "../../../_components/purchase-order-form";
import { PurchasePaper } from "../../../_components/purchase-paper";
import { PurchaseReceived } from "../../../_components/purchase-received";
import { StockTabs } from "../../../_components/section-tabs";
import { Placeholder, useShell } from "../../../_components/shell";
import ui from "../../../../ui.module.css";

const ENDS = { close: closePurchase, cancel: cancelPurchase };

export default function PurchaseOrderPage() {
  return (
    <OwnerOnly>
      <PurchaseOrder />
    </OwnerOnly>
  );
}

function PurchaseOrder() {
  const { id } = useParams<{ id: string }>();
  const api = useApi();
  const { branches, business, toast } = useShell();
  const [ending, setEnding] = useState<PurchaseEnding | null>(null);
  const [busy, setBusy] = useState(false);
  /** Why the last thing asked was not done. */
  const [refusal, setRefusal] = useState<string | null>(null);
  // The router keeps this page once it is left: by the time it is come back to, that may no longer be so.
  useEffect(() => () => setRefusal(null), []);
  const fetchOrder = useCallback(() => api.get<PurchaseOrderView>(`/purchase-orders/${encodeURIComponent(id)}`), [api, id]);
  const { data: order, error, replace: setOrder } = useLoad(fetchOrder, {
    enabled: api.ready,
    onError: (failure) => {
      if (!hasStatus(failure, 404)) toast("Could not load the purchase order, try again", "error");
    },
  });

  /** Shows what is stored now, and why it is not what was asked for, or that it is. */
  function show(now: PurchaseOrderView | null, said: string | null, refused: boolean) {
    if (now) setOrder(now);
    setRefusal(refused ? said : null);
    if (said && !refused) toast(said);
  }

  async function move(asked: Promise<PurchaseMove>) {
    setEnding(null);
    setBusy(true);
    const { order: now, message, refused } = await asked;
    setBusy(false);
    show(now, message, refused);
  }

  if (!order) return hasStatus(error, 404) ? <NotFound /> : <Placeholder />;
  const draft = order.status === "draft";
  return (
    <>
      <div className={ui.noPrint}>
        <StockTabs owner />
        <Link href="/stock/purchase-orders" className={ui.back}>
          ← Purchase orders
        </Link>
        <div className={ui.pageHeader}>
          <div className={ui.badges}>
            <h1 className={ui.title}>{purchaseAt(order, branches)}</h1>
            <PurchaseBadge status={order.status} />
          </div>
          {!draft && <PurchaseActions order={order} busy={busy} onAsk={setEnding} />}
        </div>
        {refusal && (
          <p className={ui.notice} role="alert">
            {refusal}
          </p>
        )}
        {draft && (
          <PurchaseOrderForm
            order={order}
            onStored={show}
            moves={{ busy, onOrder: () => move(orderPurchase(api, order)), onCancel: () => setEnding("cancel") }}
          />
        )}
        <PurchaseEndDialog order={order} ending={ending} onClose={() => setEnding(null)} onEnd={(end) => move(ENDS[end](api, order))} />
      </div>
      <PurchasePaper order={order} business={business.name} printed={draft} />
      <PurchaseReceived order={order} />
    </>
  );
}

function NotFound() {
  return (
    <div className={ui.empty}>
      <h1 className={ui.heading}>Purchase order not found</h1>
      <Link href="/stock/purchase-orders" className={ui.primary}>
        Go to purchase orders
      </Link>
    </div>
  );
}
