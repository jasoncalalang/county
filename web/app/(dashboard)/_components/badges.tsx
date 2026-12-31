import type { DiscrepancyStatus, PurchaseOrderStatus, QuoteStatus } from "@/lib/api-types";
import { DISCREPANCY_STATUS_LABEL } from "@/lib/discrepancy";
import { PAYMENT_STATUS_LABEL, paymentBadge } from "@/lib/dashboard/orders";
import { PURCHASE_STATUS_LABEL } from "@/lib/dashboard/purchase-orders";
import { QUOTE_STATUS_LABEL, STATUS_LABEL, type Status } from "@/lib/format";
import ui from "../../ui.module.css";

export function StatusBadge({ status }: { status: Status }) {
  return <span className={`${ui.badge} ${ui[status]}`}>{STATUS_LABEL[status]}</span>;
}

/** How an order's money stands, where that is said. */
export function PaidBadge({ order }: { order: Parameters<typeof paymentBadge>[0] }) {
  const badge = paymentBadge(order);
  return badge && <span className={`${ui.badge} ${ui[badge]}`}>{PAYMENT_STATUS_LABEL[badge]}</span>;
}

export function QuoteBadge({ status }: { status: QuoteStatus }) {
  return <span className={`${ui.badge} ${ui[status]}`}>{QUOTE_STATUS_LABEL[status]}</span>;
}

export function ReportBadge({ status }: { status: DiscrepancyStatus }) {
  return <span className={`${ui.badge} ${ui[status]}`}>{DISCREPANCY_STATUS_LABEL[status]}</span>;
}

export function PurchaseBadge({ status }: { status: PurchaseOrderStatus }) {
  return <span className={`${ui.badge} ${ui[status]}`}>{PURCHASE_STATUS_LABEL[status]}</span>;
}
