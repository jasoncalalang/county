"use client";
// Stock (plan PI11): what is on hand, promised and available of each variant of a tracked product.
// The owner tracks a product on Products.
import Link from "next/link";
import { useState } from "react";
import type { StockRowView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { branchLabel, showBranches } from "@/lib/dashboard/branches";
import { receivePath } from "@/lib/dashboard/lots";
import { isOwner } from "@/lib/dashboard/roles";
import { beforeStock, lowMark, stockFigures, stockName, stockPath, stockRowKey, stockTitle } from "@/lib/dashboard/stock";
import { useRows } from "@/lib/dashboard/use-rows";
import { Freshness } from "../_components/freshness";
import { LoadMore } from "../_components/load-more";
import { StockTabs } from "../_components/section-tabs";
import { Placeholder, useShell } from "../_components/shell";
import { useStockActions } from "../_components/stock-actions";
import { useBranchFilter } from "../_components/use-branch-filter";
import ui from "../../ui.module.css";

const POLL_MS = 30_000;

export default function StockPage() {
  const api = useApi();
  const { role, branches } = useShell();
  const { chosen, select } = useBranchFilter();
  const [lowOnly, setLowOnly] = useState(false);
  const [older, setOlder] = useState(false);
  const { rows, more, loading, reload, loadMore, loadedAt, failures } = useRows<StockRowView>(api.get, "/stock", { low: lowOnly ? "true" : null, branchId: chosen?.id }, {
    enabled: api.ready,
    pollMs: POLL_MS,
    keyOf: stockRowKey,
    onError: (error) => setOlder(beforeStock(error)),
  });
  const { buttons, dialog } = useStockActions(reload);

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Stock</h1>
        <label className={ui.toggle}>
          <input type="checkbox" role="switch" checked={lowOnly} onChange={() => setLowOnly(!lowOnly)} />
          Low stock only
        </label>
      </div>
      <StockTabs owner={isOwner(role)} />
      {select}

      {rows === null ? (
        older ? (
          <p>Stock is not available yet. Try again in a few minutes.</p>
        ) : (
          <Placeholder />
        )
      ) : rows.length > 0 ? (
        <>
          <div className={ui.tableWrap}>
            <table className={ui.table}>
              <thead>
                <tr>
                  <th scope="col">Product</th>
                  {showBranches(branches) && <th scope="col">Branch</th>}
                  <th scope="col">Unit</th>
                  <th scope="col">Stock</th>
                  <th scope="col">
                    <span className="visually-hidden">Actions</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={stockRowKey(row)} className={row.active ? undefined : ui.inactiveRow}>
                    <td>
                      <Link href={stockPath(row, branches)}>{stockName(row)}</Link>
                    </td>
                    {showBranches(branches) && <td className={ui.note}>{branchLabel(branches, row)}</td>}
                    <td>{row.unitName}</td>
                    <td>
                      <Level row={row} />
                    </td>
                    <td>{buttons(row, <Receive row={row} />)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <ul className={ui.cards}>
            {rows.map((row) => (
              <li key={stockRowKey(row)}>
                <strong>
                  <Link href={stockPath(row, branches)}>{stockTitle(row, branches)}</Link>
                </strong>
                <div>
                  <Level row={row} />
                </div>
                <div className={ui.small}>in {row.unitName}</div>
                {buttons(row, <Receive row={row} />)}
              </li>
            ))}
          </ul>
          <LoadMore more={more} loading={loading} onClick={loadMore} />
        </>
      ) : lowOnly ? (
        <p>Nothing is low.</p>
      ) : (
        <div className={ui.empty}>
          <h2 className={ui.heading}>No product is tracked yet</h2>
          <p>The owner starts to track a product on Products.</p>
          <Link href="/products" className={ui.primary}>
            Go to products
          </Link>
        </div>
      )}
      <Freshness updatedAt={loadedAt} failures={failures} />
      {dialog}
    </>
  );
}

/** A variant tracked by lot receives on its own page, where its lots are. */
function Receive({ row }: { row: StockRowView }) {
  const { branches } = useShell();
  const path = receivePath(row, branches);
  return (
    path && (
      <Link href={path} className={ui.textButton}>
        Receive into a lot
      </Link>
    )
  );
}

function Level({ row }: { row: StockRowView }) {
  const low = lowMark(row);
  return (
    <>
      <span className={ui.num}>{stockFigures(row)}</span>
      {low && <div className={`${ui.small} ${ui.warnText}`}>{low}</div>}
    </>
  );
}
