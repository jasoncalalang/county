"use client";
// What a reseller paid and owes (plan PI16): the balance, the orders that owe, and the payments, the newest first.
// Every member records a payment, the owner voids one. Its address holds the reseller's id only.
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useId, useState } from "react";
import type { PaymentView, ReceivableView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { forReseller, type PaymentTarget } from "@/lib/dashboard/payment-form";
import { balanceOf, paymentsFailure, readReceivable } from "@/lib/dashboard/payments";
import { resellerById } from "@/lib/dashboard/resellers";
import { useLoad } from "@/lib/dashboard/use-load";
import { useRows } from "@/lib/dashboard/use-rows";
import { formatLongDate, formatMoney } from "@/lib/format";
import { LoadMore } from "../../../_components/load-more";
import { PaymentDialog } from "../../../_components/payment-dialog";
import { PaymentRows } from "../../../_components/payment-rows";
import { Placeholder } from "../../../_components/shell";
import { VoidDialog } from "../../../_components/void-dialog";
import ui from "../../../../ui.module.css";

export default function PaymentsPage() {
  const { id } = useParams<{ id: string }>();
  const api = useApi();
  const [target, setTarget] = useState<PaymentTarget | null>(null);
  const [voiding, setVoiding] = useState<PaymentView | null>(null);
  const [rowsFailure, setRowsFailure] = useState<string | null>(null);

  const fetchReseller = useCallback(() => resellerById(api.get, id), [api, id]);
  const { data: reseller } = useLoad(fetchReseller, { enabled: api.ready });
  const fetchReceivable = useCallback(() => readReceivable(api.get, id), [api, id]);
  const { data: receivable, error, reload: reloadReceivable } = useLoad(fetchReceivable, { enabled: api.ready });
  const payments = useRows<PaymentView>(api.get, `/resellers/${encodeURIComponent(id)}/payments`, {}, {
    enabled: api.ready,
    onError: (failure) => setRowsFailure(paymentsFailure(failure)),
  });
  const failure = (error ? paymentsFailure(error) : null) ?? rowsFailure;

  function reload() {
    setRowsFailure(null);
    reloadReceivable();
    payments.reload();
  }
  /** Saved or not, all of it is read again: a save whose answer was lost may be kept. An answer can come
   * after its dialog was closed, and another may be open by then: that one stays. */
  function close() {
    setTarget((now) => (now === target ? null : now));
    setVoiding((now) => (now === voiding ? null : now));
    reload();
  }

  return (
    <>
      <Link href="/resellers" className={ui.back}>
        ← Resellers
      </Link>
      <div className={ui.pageHeader}>
        <h1 className={`${ui.title} ${ui.note}`}>{reseller ? `Payments of ${reseller.name}` : "Payments"}</h1>
        {receivable && (
          <button type="button" className={ui.primary} onClick={() => setTarget(forReseller(receivable))}>
            Record payment
          </button>
        )}
      </div>
      {failure && (
        <div className={ui.empty}>
          <p>{failure}</p>
          <button type="button" className={ui.secondary} onClick={reload}>
            Try again
          </button>
        </div>
      )}
      {receivable && <Balance receivable={receivable} />}
      {payments.rows === null ? (
        !failure && <Placeholder />
      ) : payments.rows.length === 0 ? (
        <p className={ui.muted}>No payments yet.</p>
      ) : (
        <>
          <h2 className={ui.heading}>Payments</h2>
          <PaymentRows payments={payments.rows} onVoid={setVoiding} />
          <LoadMore more={payments.more} loading={payments.loading} onClick={payments.loadMore} />
        </>
      )}
      <PaymentDialog title="Record payment" target={target} onClose={close} />
      <VoidDialog payment={voiding} onClose={close} />
    </>
  );
}

/** How the reseller stands now, and the orders that owe. */
function Balance({ receivable: { owed, credit, orders, moreOrders } }: { receivable: ReceivableView }) {
  const heading = useId();
  const balance = balanceOf(owed, credit);
  return (
    <>
      <section className={ui.card} aria-labelledby={heading}>
        <h2 id={heading} className={ui.label}>
          Balance
        </h2>
        {balance && (
          <p className={ui.heading}>
            {balance.label} {balance.amount > 0 && <span className={ui.num}>{formatMoney(balance.amount)}</span>}
          </p>
        )}
        <p className={ui.small}>
          {formatMoney(owed)} owed for deliveries · {formatMoney(credit)} credit
        </p>
      </section>
      {orders.length > 0 && (
        <>
          <h2 className={ui.heading} style={{ marginTop: 24 }}>
            Orders that owe
          </h2>
          <ul className={ui.sellingUnits} aria-label="Orders that owe">
            {orders.map((order) => (
              <li key={order.id}>
                <div>
                  <Link href={`/orders/${order.id}`}>#{order.number}</Link> · {formatLongDate(order.deliveryDate)} · {formatMoney(order.amountDue)} left of {formatMoney(order.total)}
                  {order.status !== "delivered" && " · not delivered yet"}
                </div>
              </li>
            ))}
          </ul>
        </>
      )}
      {moreOrders && <p className={ui.small}>Only the first {orders.length} orders are listed.</p>}
    </>
  );
}
