"use client";
// A new purchase order (plan PI14): saved as a draft, then checked and ordered on its own page.
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { OwnerOnly } from "../../../_components/owner-only";
import { PurchaseOrderForm } from "../../../_components/purchase-order-form";
import { StockTabs } from "../../../_components/section-tabs";
import { useShell } from "../../../_components/shell";
import ui from "../../../../ui.module.css";

export default function NewPurchaseOrderPage() {
  return (
    <OwnerOnly>
      <NewPurchaseOrder />
    </OwnerOnly>
  );
}

function NewPurchaseOrder() {
  const router = useRouter();
  const { toast } = useShell();
  // The router keeps this page once it is left: the next one written on it starts from an empty form.
  const [written, setWritten] = useState(0);
  return (
    <>
      <StockTabs owner />
      <Link href="/stock/purchase-orders" className={ui.back}>
        ← Purchase orders
      </Link>
      <h1 className={ui.title}>New purchase order</h1>
      <PurchaseOrderForm
        key={written}
        order={null}
        onStored={(order, said, refused) => {
          toast(said, refused ? "error" : undefined);
          router.push(`/stock/purchase-orders/${order.id}`);
          setWritten(written + 1);
        }}
      />
    </>
  );
}
