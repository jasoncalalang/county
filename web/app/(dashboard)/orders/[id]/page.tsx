"use client";
// 6.4 One order: lines, note, reseller, history and the same actions as its row.
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useState } from "react";
import type { OrderView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { branchLabel } from "@/lib/dashboard/branches";
import { hasStatus } from "@/lib/dashboard/errors";
import { lineKey } from "@/lib/dashboard/lines";
import { orderHistory, orderMoney, pageActions } from "@/lib/dashboard/orders";
import { findReseller } from "@/lib/dashboard/resellers";
import { useLoad } from "@/lib/dashboard/use-load";
import { formatDayTime, formatLongDate, formatMobile, formatMoney } from "@/lib/format";
import { lineName } from "@/lib/items";
import { PaidBadge, StatusBadge } from "../../_components/badges";
import { DiscrepancySection } from "../../_components/discrepancy-section";
import { LotsDelivered } from "../../_components/lots-delivered";
import { OnlinePayment } from "../../_components/online-payment";
import { useOrderActions } from "../../_components/order-actions";
import { OrderPayments } from "../../_components/payment-rows";
import { Placeholder, useShell } from "../../_components/shell";
import ui from "../../../ui.module.css";

export default function OrderDetailPage() {
  const { id } = useParams<{ id: string }>();
  const api = useApi();
  const { branches } = useShell();
  const [missing, setMissing] = useState(false);
  const onError = (error: unknown) => {
    if (hasStatus(error, 404, 422)) setMissing(true);
  };

  const fetchOrder = useCallback(() => api.get<OrderView>(`/orders/${encodeURIComponent(id)}`), [api, id]);
  const { data: order, replace: setOrder } = useLoad(fetchOrder, { enabled: api.ready, onError });
  const resellerId = order?.resellerId;
  const resellerName = order?.resellerName;
  const fetchReseller = useCallback(
    async () => (resellerId === undefined || resellerName === undefined ? null : findReseller(api.get, resellerId, resellerName)),
    [api, resellerId, resellerName],
  );
  const { data: reseller } = useLoad(fetchReseller, { enabled: api.ready && order !== null });

  const { buttons, dialogs } = useOrderActions(setOrder, pageActions);

  if (missing) {
    return (
      <div className={ui.empty}>
        <h1 className={ui.heading}>Order not found</h1>
        <Link href="/orders" className={ui.primary}>
          Go to orders
        </Link>
      </div>
    );
  }
  if (!order) return <Placeholder />;

  const history = orderHistory(order);
  const branch = branchLabel(branches, order);

  return (
    <>
      <Link href={`/orders?date=${order.deliveryDate}`} className={ui.back}>
        ← Orders
      </Link>
      <div className={ui.pageHeader}>
        <div className={ui.badges}>
          <h1 className={ui.title}>Order #{order.number}</h1>
          <StatusBadge status={order.status} />
          <PaidBadge order={order} />
        </div>
        {buttons(order)}
      </div>

      <div className={ui.detail}>
        <section>
          <div className={ui.tableScroll}>
            <table className={ui.table}>
              <thead>
                <tr>
                  <th scope="col">Product</th>
                  <th scope="col" className={ui.right}>
                    Qty
                  </th>
                  <th scope="col" className={ui.right}>
                    Unit price
                  </th>
                  <th scope="col" className={ui.right}>
                    Line total
                  </th>
                </tr>
              </thead>
              <tbody>
                {order.lines.map((line, index) => (
                  <tr key={lineKey(line, index)}>
                    <td>{lineName(line.productName, line.variantLabel)}</td>
                    <td className={ui.right}>
                      {line.quantity} {line.unit}
                    </td>
                    <td className={ui.right}>{formatMoney(line.price)}</td>
                    <td className={ui.right}>{formatMoney(line.total)}</td>
                  </tr>
                ))}
              </tbody>
              <tfoot>
                <tr>
                  <td colSpan={3}>Total</td>
                  <td className={ui.right}>{formatMoney(order.total)}</td>
                </tr>
              </tfoot>
            </table>
          </div>
          {order.note && <blockquote className={ui.quote}>{order.note}</blockquote>}
          <LotsDelivered order={order} />
          <DiscrepancySection order={order} />
          <OnlinePayment order={order} onChecked={setOrder} />
          <OrderPayments order={order} />
        </section>

        <aside className={`${ui.card} ${ui.parcel}`}>
          <dl className={ui.facts}>
            <div>
              <dt>Reseller</dt>
              <dd>
                {reseller ? (
                  <>
                    <strong>{reseller.name}</strong>
                    <br />
                    <span className={ui.num}>{formatMobile(reseller.mobile)}</span>
                  </>
                ) : (
                  <strong>{order.resellerName}</strong>
                )}
              </dd>
            </div>
            {branch && (
              <div>
                <dt>Branch</dt>
                <dd className={ui.note}>{branch}</dd>
              </div>
            )}
            <div>
              <dt>Delivery date</dt>
              <dd>{formatLongDate(order.deliveryDate)}</dd>
            </div>
            {orderMoney(order).map(({ term, text }) => (
              <div key={term}>
                <dt>{term}</dt>
                <dd className={ui.num}>{text}</dd>
              </div>
            ))}
            <div>
              <dt>History</dt>
              <dd>
                <ul className={ui.history}>
                  {history.map(({ label, at, by }) => (
                    <li key={`${label} ${at}`}>{`${label} ${formatDayTime(at)}${by ? ` by ${by}` : ""}`}</li>
                  ))}
                </ul>
              </dd>
            </div>
          </dl>
        </aside>
      </div>
      {dialogs}
    </>
  );
}
