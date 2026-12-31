"use client";
// The stock of one variant (plan PI11): its figures, its lots, what changed them, and the open orders that hold it.
import Link from "next/link";
import { useParams, useSearchParams } from "next/navigation";
import { useCallback } from "react";
import type { BranchView, OpenOrdersView, StockMovementView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { branchShown, isClosed } from "@/lib/dashboard/branches";
import { hasStatus } from "@/lib/dashboard/errors";
import { lotsOf } from "@/lib/dashboard/lot-forms";
import { lotPath, withoutLot } from "@/lib/dashboard/lots";
import { listPath } from "@/lib/dashboard/paging";
import { idIn, lowMark, stockFigures, stockTitle, variantRow } from "@/lib/dashboard/stock";
import { stockOf } from "@/lib/dashboard/stock-forms";
import { useLoad } from "@/lib/dashboard/use-load";
import { useRows } from "@/lib/dashboard/use-rows";
import { formatShortDate, STATUS_LABEL } from "@/lib/format";
import { Freshness } from "../../_components/freshness";
import { LoadMore } from "../../_components/load-more";
import { useLotActions } from "../../_components/lot-actions";
import { LotsTable } from "../../_components/lots-table";
import { Placeholder, useShell } from "../../_components/shell";
import { useStockActions } from "../../_components/stock-actions";
import { StockHistory } from "../../_components/stock-history";
import ui from "../../../ui.module.css";

const POLL_MS = 30_000;

export default function StockHistoryPage() {
  const variantId = idIn(useParams<{ variantId: string }>().variantId);
  const params = useSearchParams();
  const productId = idIn(params.get("product"));
  const { branches } = useShell();
  const at = branchShown(branches, params.get("branch"));
  return variantId === null || productId === null ? <NotFound /> : <VariantStock key={`${variantId} ${at?.id}`} variantId={variantId} productId={productId} at={at} />;
}

function NotFound() {
  return (
    <div className={ui.empty}>
      <h1 className={ui.heading}>Stock not found</h1>
      <Link href="/stock" className={ui.primary}>
        Go to stock
      </Link>
    </div>
  );
}

/** `at` is the branch it is of, or null while the business has one. */
function VariantStock({ variantId, productId, at }: { variantId: number; productId: number; at: BranchView | null }) {
  const api = useApi();
  const { branches } = useShell();
  const branchId = at?.id;
  const options = { enabled: api.ready, pollMs: POLL_MS };
  const fetchStock = useCallback(() => stockOf(api, productId, branchId), [api, productId, branchId]);
  const { data: stock, error, reload: reloadStock, loadedAt, failures } = useLoad(fetchStock, options);
  const history = useRows<StockMovementView>(api.get, `/stock/${variantId}/movements`, { branchId }, options);
  const fetchOrders = useCallback(() => api.get<OpenOrdersView>(listPath(`/stock/${variantId}/open-orders`, { branchId })), [api, variantId, branchId]);
  const { data: orders, reload: reloadOrders } = useLoad(fetchOrders, options);
  const row = stock && variantRow(stock, variantId, at);
  const fetchLots = useCallback(() => lotsOf(api, variantId, branchId), [api, variantId, branchId]);
  const { data: lots, reload: reloadLots } = useLoad(fetchLots, { ...options, enabled: api.ready && Boolean(row?.lotsTracked) });
  const reload = () => {
    reloadStock();
    history.reload();
    reloadOrders();
    reloadLots();
  };
  const { buttons, dialog } = useStockActions(reload);
  const ofLots = useLotActions(reload);

  if (hasStatus(error, 404) || (stock && !row)) return <NotFound />;
  if (!stock || !row) return <Placeholder />;
  const moves = stock.tracked && !isClosed(branches, row);
  const low = lowMark(row);
  const inNone = withoutLot(row);

  return (
    <>
      <Link href="/stock" className={ui.back}>
        ← Stock
      </Link>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>{stockTitle(row, branches)}</h1>
        {moves && buttons(row)}
      </div>
      <p>
        <span className={ui.num}>{stockFigures(row)}</span> <span className={ui.small}>in {row.unitName}</span>
      </p>
      {low && <p className={ui.warnText}>{low}</p>}
      {!stock.tracked && <p className={ui.small}>This product is not tracked: a delivery does not lower what is on hand.</p>}

      {row.lotsTracked && lots && (
        <section aria-labelledby="stock-lots" className={ui.section}>
          <div className={ui.pageHeader}>
            <h2 id="stock-lots" className={ui.heading}>
              Lots
            </h2>
            {moves && ofLots.intoLot(row)}
          </div>
          {inNone && <p className={(row.withoutLot ?? 0) < 0 ? ui.warnText : ui.small}>{inNone}</p>}
          <LotsTable lots={lots.items} buttons={(lot) => moves && ofLots.buttons(row, lot)} pageOf={(lot) => lotPath(row, lot)} />
        </section>
      )}
      <div className={ui.detail}>
        <section aria-labelledby="stock-history">
          <h2 id="stock-history" className={ui.heading}>
            History
          </h2>
          {history.rows === null ? <Placeholder /> : <StockHistory movements={history.rows} pageOf={(id) => lotPath(row, { id })} />}
          <LoadMore more={history.more} loading={history.loading} onClick={history.loadMore} />
        </section>
        <section aria-labelledby="stock-orders" className={ui.card}>
          <h2 id="stock-orders" className={ui.heading}>
            Open orders
          </h2>
          {orders && <OpenOrders orders={orders} unitName={row.unitName} />}
        </section>
      </div>
      <Freshness updatedAt={loadedAt} failures={failures} />
      {dialog}
      {ofLots.dialog}
    </>
  );
}

function OpenOrders({ orders: { count, items }, unitName }: { orders: OpenOrdersView; unitName: string }) {
  if (count === 0) return <p>No open order holds it.</p>;
  return (
    <>
      <ul className={ui.sellingUnits}>
        {items.map((order) => (
          <li key={order.orderId}>
            <span>
              <Link href={`/orders/${order.orderId}`}>
                #{order.number} · {order.resellerName}
              </Link>
              <br />
              <span className={ui.small}>
                {order.baseQuantity} {unitName}, {STATUS_LABEL[order.status].toLowerCase()}, for {formatShortDate(order.deliveryDate)}
              </span>
            </span>
          </li>
        ))}
      </ul>
      {count > items.length && (
        <p className={ui.small}>
          The first {items.length} of {count}, by delivery date.
        </p>
      )}
    </>
  );
}
