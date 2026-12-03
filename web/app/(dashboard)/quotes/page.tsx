"use client";
// Quotes: every quote of the business, newest first, filtered by status (build plan §3).
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useMemo } from "react";
import type { QuoteCountsView, QuoteStatus, QuoteSummaryView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { loadCounts } from "@/lib/dashboard/counts";
import { quoteChips, quoteFilter } from "@/lib/dashboard/quotes";
import { useLoad } from "@/lib/dashboard/use-load";
import { useRows } from "@/lib/dashboard/use-rows";
import { formatMoney, formatShortDate, manilaDate, QUOTE_STATUS_LABEL, quoteNumber } from "@/lib/format";
import { QuoteBadge } from "../_components/badges";
import { LoadMore } from "../_components/load-more";
import { SearchBox } from "../_components/search-box";
import { Placeholder, useShell } from "../_components/shell";
import ui from "../../ui.module.css";

export default function QuotesPage() {
  const api = useApi();
  const { toast } = useShell();
  const router = useRouter();
  const pathname = usePathname();
  const params = useSearchParams();
  const filter = quoteFilter(params.get("status"));
  const {
    rows: quotes,
    more,
    searchable,
    paged,
    loaded,
    q,
    search,
    loading,
    loadMore,
  } = useRows<QuoteSummaryView>(api.get, "/quotes", { status: filter === "all" ? null : filter }, {
    enabled: api.ready,
    onError: () => toast("Could not load quotes, try again", "error"),
  });

  // The chips come from the counts of every quote, whatever the rows show.
  const fetchCounts = useCallback(() => loadCounts<QuoteCountsView>(api.get, "/quotes/counts"), [api]);
  const { data: counts } = useLoad(fetchCounts, { enabled: api.ready });
  const chips = useMemo(() => quoteChips(counts ?? null), [counts]);
  const quotesInAll = chips[0].count;

  const setFilter = (status: QuoteStatus | "all") => {
    const next = new URLSearchParams(params.toString());
    if (status === "all") next.delete("status");
    else next.set("status", status);
    router.replace(`${pathname}?${next.toString()}`, { scroll: false });
  };

  // "No quotes yet" is said only of rows read under no filter and no search; under a chip the counts or the chip text say it.
  const noQuotes = quotes !== null && quotes.length === 0 && q === null && (filter === "all" || quotesInAll === 0);
  const showSearch = searchable || (paged && quotesInAll !== null && quotesInAll > 0);
  const created = (quote: QuoteSummaryView) => formatShortDate(manilaDate(new Date(quote.createdAt)));

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Quotes</h1>
        <Link href="/quotes/new" className={ui.primary}>
          New quote
        </Link>
      </div>

      {showSearch && <SearchBox label="Search quotes" hint="Reseller or quote number" onSearch={search} />}

      {loaded && !noQuotes && (
        <div className={ui.chips} role="group" aria-label="Filter by status">
          {chips.map(({ filter: s, count }) => (
            <button key={s} type="button" className={ui.chip} aria-pressed={filter === s} onClick={() => setFilter(s)}>
              {s === "all" ? "All" : QUOTE_STATUS_LABEL[s]} {count !== null && <span className={ui.num}>{count}</span>}
            </button>
          ))}
        </div>
      )}

      {quotes === null ? (
        <Placeholder />
      ) : noQuotes ? (
        <div className={ui.empty}>
          <h2 className={ui.heading}>No quotes yet</h2>
          <p>Offer a reseller a set of products at today&apos;s prices. They accept it from their order link.</p>
          <Link href="/quotes/new" className={ui.primary}>
            New quote
          </Link>
        </div>
      ) : (
        <>
          {quotes.length > 0 && (
            <>
              <div className={ui.tableWrap}>
                <table className={ui.table}>
                  <thead>
                    <tr>
                      <th scope="col">Quote</th>
                      <th scope="col">Reseller</th>
                      <th scope="col">Created</th>
                      <th scope="col">Accept by</th>
                      <th scope="col" className={ui.right}>
                        Total
                      </th>
                      <th scope="col">Status</th>
                    </tr>
                  </thead>
                  <tbody>
                    {quotes.map((quote) => (
                      <tr key={quote.id}>
                        <td>
                          <Link href={`/quotes/${quote.id}`}>{quoteNumber(quote.number)}</Link>
                        </td>
                        <td>{quote.resellerName}</td>
                        <td className={ui.small}>{created(quote)}</td>
                        <td className={ui.small}>{formatShortDate(quote.expiresOn)}</td>
                        <td className={ui.right}>{formatMoney(quote.total)}</td>
                        <td>
                          <QuoteBadge status={quote.status} />
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>

              <ul className={ui.cards}>
                {quotes.map((quote) => (
                  <li key={quote.id}>
                    <div className={ui.cardLine}>
                      <strong>
                        <Link href={`/quotes/${quote.id}`}>{quoteNumber(quote.number)}</Link> · {quote.resellerName}
                      </strong>
                      <strong className={ui.num}>{formatMoney(quote.total)}</strong>
                    </div>
                    <div className={ui.cardLine}>
                      <span className={ui.small}>Accept by {formatShortDate(quote.expiresOn)}</span>
                      <QuoteBadge status={quote.status} />
                    </div>
                  </li>
                ))}
              </ul>
              <LoadMore more={more} loading={loading} onClick={loadMore} />
            </>
          )}
          {quotes.length === 0 && q !== null && (
            <div className={ui.empty}>
              <p>No quotes match “{q}”.</p>
            </div>
          )}
          {quotes.length === 0 && q === null && filter !== "all" && (
            <p className={ui.small}>No {QUOTE_STATUS_LABEL[filter].toLowerCase()} quotes.</p>
          )}
        </>
      )}
    </>
  );
}
