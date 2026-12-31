"use client";
// Purchase orders (plan PI14): what the business orders of its suppliers, newest first.
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useState } from "react";
import type { PurchaseOrderRowView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { beforePurchasing, PURCHASE_FILTERS, PURCHASE_STATUS_LABEL, purchaseAt, purchaseFilter } from "@/lib/dashboard/purchase-orders";
import { useRows } from "@/lib/dashboard/use-rows";
import { formatMoney, formatShortDate, manilaDate } from "@/lib/format";
import { PurchaseBadge } from "../../_components/badges";
import { LoadMore } from "../../_components/load-more";
import { OwnerOnly } from "../../_components/owner-only";
import { StockTabs } from "../../_components/section-tabs";
import { Placeholder, useShell } from "../../_components/shell";
import ui from "../../../ui.module.css";

export default function PurchaseOrdersPage() {
  return (
    <OwnerOnly>
      <PurchaseOrders />
    </OwnerOnly>
  );
}

const written = ({ createdAt }: PurchaseOrderRowView) => formatShortDate(manilaDate(new Date(createdAt)));
const expected = ({ expectedOn }: PurchaseOrderRowView) => (expectedOn ? formatShortDate(expectedOn) : "");

function PurchaseOrders() {
  const api = useApi();
  const { toast } = useShell();
  const router = useRouter();
  const pathname = usePathname();
  const filter = purchaseFilter(useSearchParams().get("status"));
  const [older, setOlder] = useState(false);
  const { rows, more, loading, loadMore } = useRows<PurchaseOrderRowView>(api.get, "/purchase-orders", { status: filter === "all" ? null : filter }, {
    enabled: api.ready,
    onError: (error) => {
      setOlder(beforePurchasing(error));
      if (!beforePurchasing(error)) toast("Could not load purchase orders, try again", "error");
    },
  });

  const add = (
    <Link href="/stock/purchase-orders/new" className={ui.primary}>
      New purchase order
    </Link>
  );

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Purchase orders</h1>
        <div className={ui.actions}>
          <Link href="/stock/suppliers" className={ui.secondary}>
            Suppliers
          </Link>
          {!older && add}
        </div>
      </div>
      <StockTabs owner />
      <div className={ui.chips} role="group" aria-label="Filter by status">
        {PURCHASE_FILTERS.map((each) => (
          <button
            key={each}
            type="button"
            className={ui.chip}
            aria-pressed={filter === each}
            onClick={() => router.replace(each === "all" ? pathname : `${pathname}?status=${each}`, { scroll: false })}
          >
            {each === "all" ? "All" : PURCHASE_STATUS_LABEL[each]}
          </button>
        ))}
      </div>

      {rows === null ? (
        older ? (
          <p>Purchase orders are not available yet. Try again in a few minutes.</p>
        ) : (
          <Placeholder />
        )
      ) : rows.length > 0 ? (
        <>
          <Rows rows={rows} />
          <LoadMore more={more} loading={loading} onClick={loadMore} />
        </>
      ) : filter === "all" ? (
        <div className={ui.empty}>
          <h2 className={ui.heading}>No purchase orders yet</h2>
          <p>Write down what you buy of a supplier. Print it or copy it as text once you order it.</p>
          {add}
        </div>
      ) : (
        <p>No {filter} purchase orders.</p>
      )}
    </>
  );
}

function Rows({ rows }: { rows: PurchaseOrderRowView[] }) {
  const { branches } = useShell();
  const link = (row: PurchaseOrderRowView) => <Link href={`/stock/purchase-orders/${row.id}`}>{purchaseAt(row, branches)}</Link>;
  return (
    <>
      <div className={ui.tableWrap}>
        <table className={ui.table}>
          <thead>
            <tr>
              <th scope="col">Purchase order</th>
              <th scope="col">Supplier</th>
              <th scope="col">Written</th>
              <th scope="col">Expected</th>
              <th scope="col">Status</th>
              <th scope="col" className={ui.right}>
                Total
              </th>
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <tr key={row.id}>
                <td className={ui.note}>{link(row)}</td>
                <td className={ui.note}>{row.supplierName}</td>
                <td>{written(row)}</td>
                <td>{expected(row)}</td>
                <td>
                  <PurchaseBadge status={row.status} />
                </td>
                <td className={ui.right}>{formatMoney(row.total)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <ul className={ui.cards}>
        {rows.map((row) => (
          <li key={row.id}>
            <div className={ui.cardLine}>
              <strong>{link(row)}</strong>
              <PurchaseBadge status={row.status} />
            </div>
            <div className={ui.note}>{row.supplierName}</div>
            <div className={ui.cardLine}>
              <span className={ui.small}>
                {written(row)}
                {row.expectedOn && `, expected ${expected(row)}`}
              </span>
              <span className={ui.num}>{formatMoney(row.total)}</span>
            </div>
          </li>
        ))}
      </ul>
    </>
  );
}
