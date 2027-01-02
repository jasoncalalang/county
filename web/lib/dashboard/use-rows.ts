"use client";
// The rows of a paged list: the page wants 50 and 50 more for each "Load more", and reads them from
// the first row with loadRows. A poll, a reload after an action and "Load more" are all the same
// load, so the table never mixes rows read at different times and never falls back to the first
// page when something reloads it (ADR 0004; UI design 6.3: a fetch never clears the table).
import { useCallback, useState } from "react";
import { loadRows, type Get, type KeyOf, type QueryValue } from "./paging";
import { hold, rowsUnder, searchable, searchKept, type Held } from "./rows-held";
import { firstPage, wantedFor, withMore } from "./rows-wanted";
import { useLoad } from "./use-load";

interface Options<T> {
  /** False until the page can call the API (the session has a token). */
  enabled?: boolean;
  onError?: (error: unknown) => void;
  /** Reload every this many milliseconds while the page is open. */
  pollMs?: number;
  /** What tells two rows apart, the same function at every render: their `id` when it is left out. */
  keyOf?: KeyOf<T>;
}

/**
 * `get` must keep its identity between renders. `filters` (a date, a status) are compared by
 * value; the search text is the hook's own, so it can drop it when the API cannot search.
 */
export function useRows<T extends { id: number }>(get: Get, path: string, filters: Record<string, QueryValue>, options: Options<T> = {}) {
  const { keyOf } = options;
  const [q, setQ] = useState<string | null>(null);
  const key = JSON.stringify({ ...filters, q });
  const [stored, setAsked] = useState(() => firstPage(key));
  // A different query starts again from one page, and forgets the rows asked for under the last one.
  const asked = wantedFor(stored, key);
  if (asked !== stored) setAsked(asked);
  const { want } = asked;
  const fetchRows = useCallback(async (): Promise<Held<T>> => {
    const asked: Record<string, QueryValue> = JSON.parse(key);
    return hold(await loadRows<T>(get, path, asked, want, keyOf), asked);
  }, [get, path, key, want, keyOf]);
  const { data: held, error, loading, reload, edit: editData, loadedAt, failures } = useLoad(fetchRows, options);
  // Rows read under another query are not this query's rows: the page shows its placeholder.
  const current = rowsUnder(held, key);
  const kept = searchKept(held, q);
  if (kept !== q) setQ(kept);

  /** Search for `text`, or clear with null. The same text again reloads, so a failed search can be tried again. */
  const search = useCallback(
    (text: string | null) => {
      if (text === q) reload();
      else setQ(text);
    },
    [q, reload],
  );

  const loadMore = useCallback(() => setAsked(withMore(asked)), [asked]);
  /** Change the rows the page holds, e.g. after the owner saves one. */
  const edit = useCallback((change: (rows: T[]) => T[]) => editData((all) => all && { ...all, items: change(all.items) }), [editData]);

  return {
    /** The rows read under this query, or null until they arrive (also after a search or Clear). */
    rows: current?.items ?? null,
    more: current?.more ?? false,
    /** Whether to show the search box: false for an older API's bare array and for an empty list. */
    searchable: searchable(held),
    /** Whether any answer has arrived, for any query: the screen around the rows can show itself. */
    loaded: held !== null,
    /** False once the API has answered a bare array (an older API): it ignores `limit`, `after` and `q`. */
    paged: held === null || held.paged,
    /** The search the rows are read under, or null. */
    q,
    search,
    /** What the newest request failed with, or null. */
    error,
    loading,
    reload,
    edit,
    loadMore,
    loadedAt,
    failures,
  };
}
