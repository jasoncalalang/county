"use client";
// 6.3 Orders for one delivery date (UI design; functional spec 3.4).
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useMemo } from "react";
import type { OrderCountsView, OrderSummaryView, OrderView, ResellerView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { branchLabel, showBranches } from "@/lib/dashboard/branches";
import { loadCounts } from "@/lib/dashboard/counts";
import { emptyDateNote, itemsSummary, orderChips, orderFilter, ordersQuery, summarize } from "@/lib/dashboard/orders";
import { loadRows } from "@/lib/dashboard/paging";
import { useLoad } from "@/lib/dashboard/use-load";
import { useRows } from "@/lib/dashboard/use-rows";
import { formatMoney, formatPlaced, formatShortDate, STATUS_LABEL, type Status } from "@/lib/format";
import { PaidBadge, StatusBadge } from "../_components/badges";
import { DatePicker } from "../_components/date-picker";
import { Freshness } from "../_components/freshness";
import { LoadMore } from "../_components/load-more";
import { useOrderActions } from "../_components/order-actions";
import { SearchBox } from "../_components/search-box";
import { Placeholder, useShell } from "../_components/shell";
import { useBranchCalendar } from "../_components/use-branch-calendar";
import { useBranchFilter } from "../_components/use-branch-filter";
import { useCutoffToday } from "../_components/use-cutoff-today";
import { useDeliveryDate } from "../_components/use-delivery-date";
import ui from "../../ui.module.css";

const POLL_MS = 30_000;

export default function OrdersPage() {
  const api = useApi();
  const { branches } = useShell();
  const { chosen, select } = useBranchFilter();
  const calendar = useBranchCalendar(chosen);
  const router = useRouter();
  const pathname = usePathname();
  const params = useSearchParams();
  const [date, setDate] = useDeliveryDate(calendar, chosen?.id);
  const cutoff = useCutoffToday(calendar, chosen?.id);
  const filter = orderFilter(params.get("status"));
  const ready = Boolean(date) && api.ready;

  // The rows are the API's page, in its order; a fetch never clears the table (UI design 6.3).
  const {
    rows: orders,
    more,
    searchable,
    paged,
    loaded,
    q,
    search,
    loading,
    edit,
    reload,
    loadMore,
    loadedAt: updatedAt,
    failures,
  } = useRows<OrderSummaryView>(api.get, "/orders", ordersQuery(date, chosen, filter), { enabled: ready, pollMs: POLL_MS });

  // The chips and the summary line come from the counts of the date and the branch, whatever the rows show.
  const fetchCounts = useCallback(
    async () => ({ date, branchId: chosen?.id, counts: await loadCounts<OrderCountsView>(api.get, "/orders/counts", ordersQuery(date, chosen)) }),
    [api, date, chosen],
  );
  const { data: loadedCounts, reload: reloadCounts } = useLoad(fetchCounts, { enabled: ready, pollMs: POLL_MS });
  const counts = loadedCounts?.date === date && loadedCounts.branchId === chosen?.id ? loadedCounts.counts : null;
  const chips = useMemo(() => orderChips(counts), [counts]);
  const summary = useMemo(() => summarize(counts), [counts]);
  const ordersOnDate = chips[0].count;

  // A date with nothing on it, said only of rows read with no filter and no search. Under a status
  // chip the counts say it, and an older API gives no counts, so the chips stay.
  const dateIsEmpty = orders !== null && orders.length === 0 && q === null && (filter === "all" || ordersOnDate === 0);

  // Only an empty date needs the resellers: it tells a new business from a quiet day.
  const fetchAnyReseller = useCallback(async () => (await loadRows<ResellerView>(api.get, "/resellers", {}, 1)).items.length > 0, [api]);
  const { data: anyReseller } = useLoad(fetchAnyReseller, { enabled: api.ready && dateIsEmpty });
  const hasResellers = anyReseller ?? true;

  const onUpdated = useCallback(
    (updated: OrderView) => {
      edit((all) => all.map((o) => (o.id === updated.id ? { ...o, ...updated, items: o.items } : o)));
      reload();
      reloadCounts();
    },
    [edit, reload, reloadCounts],
  );
  const { buttons, dialogs } = useOrderActions(onUpdated);

  const setFilter = (status: Status | "all") => {
    const next = new URLSearchParams(params.toString());
    if (status === "all") next.delete("status");
    else next.set("status", status);
    router.replace(`${pathname}?${next.toString()}`, { scroll: false });
  };

  const showSearch = searchable || (paged && ordersOnDate !== null && ordersOnDate > 0);

  return (
    <>
      <h1 className={ui.title}>Orders</h1>
      <div className={ui.controls}>
        {select}
        {date && <DatePicker date={date} deliveryDays={calendar.deliveryDays} onChange={setDate} />}
      </div>
      {showSearch && <SearchBox label="Search orders" hint="Reseller or order number" onSearch={search} />}

      {loaded && !dateIsEmpty && (
        <>
          <div className={ui.chips} role="group" aria-label="Filter by status">
            {chips.map(({ filter: s, count }) => (
              <button key={s} type="button" className={ui.chip} aria-pressed={filter === s} onClick={() => setFilter(s)}>
                {s === "all" ? "All" : STATUS_LABEL[s]} {count !== null && <span className={ui.num}>{count}</span>}
              </button>
            ))}
          </div>
          {summary && (
            <p className={`${ui.small} ${ui.summary}`}>
              {summary.main}
              {summary.warning && (
                <>
                  {" · "}
                  <span className={ui.warnText}>{summary.warning}</span>
                </>
              )}
            </p>
          )}
        </>
      )}

      {orders === null ? (
        <Placeholder />
      ) : dateIsEmpty ? (
        !hasResellers ? (
          <div className={ui.empty}>
            <h2 className={ui.heading}>No orders yet</h2>
            <p>Add a reseller and send them their link.</p>
            <Link href="/resellers?add=1" className={ui.primary}>
              Add reseller
            </Link>
          </div>
        ) : (
          <div className={ui.empty}>
            <h2 className={ui.heading}>No orders for {date && formatShortDate(date)}</h2>
            <p>{emptyDateNote(cutoff, chosen)}</p>
          </div>
        )
      ) : (
        <>
          {orders.length > 0 && (
            <>
              <div className={ui.tableWrap}>
                <table className={ui.table}>
                  <thead>
                    <tr>
                      <th scope="col">#</th>
                      <th scope="col">Reseller</th>
                      {showBranches(branches) && <th scope="col">Branch</th>}
                      <th scope="col">Placed</th>
                      <th scope="col">Items</th>
                      <th scope="col" className={ui.right}>
                        Total
                      </th>
                      <th scope="col">Status</th>
                      <th scope="col">Paid</th>
                      <th scope="col">
                        <span className="visually-hidden">Actions</span>
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {orders.map((o) => (
                      <tr key={o.id}>
                        <td>
                          <Link href={`/orders/${o.id}`}>#{o.number}</Link>
                        </td>
                        <td>{o.resellerName}</td>
                        {showBranches(branches) && <td className={ui.note}>{branchLabel(branches, o)}</td>}
                        <td className={ui.small}>{formatPlaced(o.placedAt)}</td>
                        <td className={`${ui.small} ${ui.items}`} title={itemsSummary(o.items)}>
                          {itemsSummary(o.items)}
                        </td>
                        <td className={ui.right}>{formatMoney(o.total)}</td>
                        <td>
                          <StatusBadge status={o.status} />
                        </td>
                        <td>
                          <PaidBadge status={o.status} paid={o.paid} />
                        </td>
                        <td>{buttons(o)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>

              <ul className={ui.cards}>
                {orders.map((o) => (
                  <li key={o.id}>
                    <div className={ui.cardLine}>
                      <strong>
                        <Link href={`/orders/${o.id}`}>#{o.number}</Link> · {o.resellerName}
                      </strong>
                      <strong className={ui.num}>{formatMoney(o.total)}</strong>
                    </div>
                    {showBranches(branches) && <div className={`${ui.small} ${ui.note}`}>{branchLabel(branches, o)}</div>}
                    <div className={`${ui.small} ${ui.items}`}>{itemsSummary(o.items)}</div>
                    <div className={ui.cardLine}>
                      <span className={ui.badges}>
                        <StatusBadge status={o.status} />
                        <PaidBadge status={o.status} paid={o.paid} />
                      </span>
                      {buttons(o)}
                    </div>
                  </li>
                ))}
              </ul>
              <LoadMore more={more} loading={loading} onClick={loadMore} />
            </>
          )}
          {orders.length === 0 && q !== null && (
            <div className={ui.empty}>
              <p>No orders match “{q}”.</p>
            </div>
          )}
          {orders.length === 0 && q === null && <p className={ui.small}>No {filter} orders for this date.</p>}
        </>
      )}
      <Freshness updatedAt={updatedAt} failures={failures} />
      {dialogs}
    </>
  );
}
