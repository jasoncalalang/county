"use client";
// The rows of a paged list: the page wants 50 and 50 more for each "Load more", and reads them from
// the first row with loadRows. A poll, a reload after an action and "Load more" are all the same
// load, so the table never mixes rows read at different times and never falls back to the first
// page when something reloads it (ADR 0004; UI design 6.3: a fetch never clears the table).
import { useCallback, useState } from "react";
import { loadRows, type Get, type QueryValue, type Rows } from "./paging";
import { firstPage, wantedFor, withMore } from "./rows-wanted";
import { useLoad } from "./use-load";

interface Options {
  /** False until the page can call the API (the session has a token). */
  enabled?: boolean;
  onError?: (error: unknown) => void;
  /** Reload every this many milliseconds while the page is open. */
  pollMs?: number;
}

/** `get` must keep its identity between renders. The query is compared by value. */
export function useRows<T>(get: Get, path: string, query: Record<string, QueryValue>, options: Options = {}) {
  const key = JSON.stringify(query);
  const [stored, setAsked] = useState(() => firstPage(key));
  // A different query starts again from one page, and forgets the rows asked for under the last one.
  const asked = wantedFor(stored, key);
  if (asked !== stored) setAsked(asked);
  const { want } = asked;
  const fetchRows = useCallback((): Promise<Rows<T>> => loadRows<T>(get, path, JSON.parse(key), want), [get, path, key, want]);
  const { data, loading, reload, edit: editData, loadedAt, failures } = useLoad(fetchRows, options);

  const loadMore = useCallback(() => setAsked(withMore(asked)), [asked]);
  /** Change the rows the page holds, e.g. after the owner saves one. */
  const edit = useCallback((change: (rows: T[]) => T[]) => editData((all) => all && { ...all, items: change(all.items) }), [editData]);

  return {
    /** The rows, or null until the first answer. */
    rows: data?.items ?? null,
    more: data?.more ?? false,
    /** False when the API answered a bare array: there is no search and no "Load more". */
    paged: data?.paged ?? true,
    loading,
    reload,
    edit,
    loadMore,
    loadedAt,
    failures,
  };
}
