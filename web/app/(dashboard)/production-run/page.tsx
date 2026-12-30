"use client";
// 6.5 Production run: what the kitchen makes for one delivery date, from confirmed orders.
import Link from "next/link";
import { useCallback } from "react";
import type { OrderCountsView, ProductionRunView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { loadCounts } from "@/lib/dashboard/counts";
import { confirmedFooter, runRowKey } from "@/lib/dashboard/orders";
import { stockText } from "@/lib/dashboard/recipes";
import { useLoad } from "@/lib/dashboard/use-load";
import { formatLongDate, formatShortDate } from "@/lib/format";
import { lineName } from "@/lib/items";
import { DatePicker } from "../_components/date-picker";
import { IngredientsNeeded } from "../_components/ingredients-needed";
import { Placeholder, useShell } from "../_components/shell";
import { useDeliveryDate } from "../_components/use-delivery-date";
import ui from "../../ui.module.css";

/** What there is of it already, under what is to be made: it may be promised to another date, so it is not taken off. */
function OnHand({ of }: { of: ProductionRunView["lines"][number] }) {
  const text = stockText(of);
  return text && <div className={ui.small}>{text}</div>;
}

export default function ProductionRunPage() {
  const api = useApi();
  const { business, toast } = useShell();
  const [date, setDate] = useDeliveryDate();

  const fetchRun = useCallback(async () => {
    const [run, counts] = await Promise.all([
      api.get<ProductionRunView>(`/production-run?date=${date}`),
      loadCounts<OrderCountsView>(api.get, "/orders/counts", { date }),
    ]);
    return { run, counts };
  }, [api, date]);
  const { data: loaded } = useLoad(fetchRun, {
    enabled: Boolean(date) && api.ready,
    onError: () => toast("Could not load the production run, try again", "error"),
  });
  const run = loaded?.run ?? null;
  const footer = confirmedFooter(loaded?.counts ?? null);
  const unconfirmed = run?.unconfirmedCount ?? 0;

  return (
    <>
      <p className={ui.printHeader}>
        {business.name} · Production run · {date && formatLongDate(date)}
      </p>
      <div className={`${ui.pageHeader} ${ui.noPrint}`}>
        <h1 className={ui.title}>Production run</h1>
        <button type="button" className={ui.secondary} onClick={() => window.print()}>
          Print
        </button>
      </div>
      <div className={`${ui.controls} ${ui.noPrint}`}>
        {date && <DatePicker date={date} deliveryDays={business.deliveryDays} onChange={setDate} />}
      </div>

      {!run || run.date !== date ? (
        <Placeholder />
      ) : (
        <>
          {unconfirmed > 0 && (
            <p className={`${ui.notice} ${ui.noPrint}`}>
              <Link href={`/orders?date=${date}&status=placed`}>
                {unconfirmed} {unconfirmed === 1 ? "order is" : "orders are"} not yet confirmed and{" "}
                {unconfirmed === 1 ? "is" : "are"} not included.
              </Link>
            </p>
          )}
          {run.lines.length === 0 ? (
            <div className={ui.empty}>
              <h2 className={ui.heading}>Nothing to make for {formatShortDate(run.date)}</h2>
              <p>Confirm orders to see them here.</p>
              <Link href={`/orders?date=${run.date}`} className={`${ui.primary} ${ui.noPrint}`}>
                Go to orders
              </Link>
            </div>
          ) : (
            <>
              <div className={ui.tableScroll}>
                <table className={ui.table}>
                  <thead>
                    <tr>
                      <th scope="col">Product</th>
                      <th scope="col">Unit</th>
                      <th scope="col" className={ui.right}>
                        Quantity
                      </th>
                      <th scope="col" className={ui.right}>
                        Orders
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {run.lines.map((line, position) => (
                      <tr key={runRowKey(line, position)}>
                        <td>{lineName(line.productName, line.variantLabel)}</td>
                        <td>{line.unit}</td>
                        <td className={ui.right}>
                          {line.quantity} <OnHand of={line} />
                        </td>
                        <td className={ui.right}>{line.orderCount}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <IngredientsNeeded run={run} />
              {footer && <p className={`${ui.small} ${ui.freshness}`}>{footer}</p>}
            </>
          )}
        </>
      )}
    </>
  );
}
