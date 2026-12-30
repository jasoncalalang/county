"use client";
// The lots an order was delivered from (plan PI12). It is read once the order is delivered, on opening it
// or on pressing Deliver, and is not there when none of it was of a lot or the API cannot tell.
import Link from "next/link";
import { useCallback, useId } from "react";
import type { OrderLotsView, OrderView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import { lotPage, orderLots } from "@/lib/dashboard/lots";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";

function Lot({ of: { lot, lotId } }: { of: ReturnType<typeof orderLots>[number] }) {
  return lotId === null ? <span>{lot}</span> : <Link href={lotPage(lotId)}>{lot}</Link>;
}

export function LotsDelivered({ order: { id, status } }: { order: Pick<OrderView, "id" | "status"> }) {
  const api = useApi();
  const heading = useId();
  const fetchLots = useCallback(() => api.get<OrderLotsView>(`/orders/${id}/lots`), [api, id]);
  const { data, error, reload } = useLoad(fetchLots, { enabled: api.ready && status === "delivered" });
  const lots = orderLots(data?.items ?? []);
  const failed = Boolean(error) && !hasStatus(error, 404);
  if (lots.length === 0 && !failed) return null;

  return (
    <section className={ui.report} aria-labelledby={heading}>
      <h2 id={heading} className={ui.heading}>
        Lots delivered
      </h2>
      {failed ? (
        <>
          <p className={ui.fieldError} role="alert">
            The lots could not be loaded.
          </p>
          <button type="button" className={ui.secondary} style={{ marginTop: 8 }} onClick={reload}>
            Try again
          </button>
        </>
      ) : (
        <>
          <div className={ui.tableWrap}>
            <table className={ui.table}>
              <thead>
                <tr>
                  <th scope="col">Product</th>
                  <th scope="col">Lot</th>
                  <th scope="col" className={ui.right}>
                    Qty
                  </th>
                </tr>
              </thead>
              <tbody>
                {lots.map((of, index) => (
                  <tr key={index}>
                    <td className={ui.note}>{of.name}</td>
                    <td className={ui.note}>
                      <Lot of={of} />
                    </td>
                    <td className={ui.right}>{of.quantity}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <ul className={ui.cards}>
            {lots.map((of, index) => (
              <li key={index}>
                <div className={ui.cardLine}>
                  <strong>{of.name}</strong>
                  <span className={ui.num}>{of.quantity}</span>
                </div>
                <Lot of={of} />
              </li>
            ))}
          </ul>
        </>
      )}
    </section>
  );
}
