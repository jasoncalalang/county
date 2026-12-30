"use client";
// One purchase order (plan PI14): the form while it is a draft.
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback } from "react";
import type { PurchaseOrderView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import { purchaseTitle } from "@/lib/dashboard/purchase-orders";
import { useLoad } from "@/lib/dashboard/use-load";
import { PurchaseBadge } from "../../../_components/badges";
import { OwnerOnly } from "../../../_components/owner-only";
import { PurchaseOrderForm } from "../../../_components/purchase-order-form";
import { StockTabs } from "../../../_components/section-tabs";
import { Placeholder, useShell } from "../../../_components/shell";
import ui from "../../../../ui.module.css";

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
  const { toast } = useShell();
  const fetchOrder = useCallback(() => api.get<PurchaseOrderView>(`/purchase-orders/${encodeURIComponent(id)}`), [api, id]);
  const { data: order, error, replace: setOrder } = useLoad(fetchOrder, {
    enabled: api.ready,
    onError: (failure) => {
      if (!hasStatus(failure, 404)) toast("Could not load the purchase order, try again", "error");
    },
  });

  if (!order) return hasStatus(error, 404) ? <NotFound /> : <Placeholder />;
  return (
    <>
      <StockTabs owner />
      <Link href="/stock/purchase-orders" className={ui.back}>
        ← Purchase orders
      </Link>
      <div className={ui.pageHeader}>
        <div className={ui.badges}>
          <h1 className={ui.title}>{purchaseTitle(order.number)}</h1>
          <PurchaseBadge status={order.status} />
        </div>
      </div>
      {order.status === "draft" && (
        <PurchaseOrderForm
          order={order}
          onStored={(now, said, refused) => {
            setOrder(now);
            toast(said, refused ? "error" : undefined);
          }}
        />
      )}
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
