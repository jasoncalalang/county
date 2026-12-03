import type { QueryValue, Rows } from "./paging";

// The rows a paged screen holds, and the query they were read under. A screen shows them only
// for that query: a new search never describes the rows of the last one in its own words, and
// "No products yet" is only said of a list with nothing in it (UI design 6.6 and 6.7). A reload
// under the same query keeps its rows on screen (ADR 0004; UI design 6.3).

export interface Held<T> extends Rows<T> {
  /** `JSON.stringify` of the query the rows were read under. */
  key: string;
  /** `q` asked for something, so an empty answer means "no match", not "nothing here". A date or a status is a filter, not a search. */
  searching: boolean;
}

export function hold<T>(rows: Rows<T>, query: Record<string, QueryValue>): Held<T> {
  const searching = query.q !== null && query.q !== undefined && query.q !== "";
  return { ...rows, key: JSON.stringify(query), searching };
}

/** The held rows if they were read under `key`; null before the first answer or under another query. */
export function rowsUnder<T>(held: Held<T> | null, key: string): Held<T> | null {
  return held !== null && held.key === key ? held : null;
}

/**
 * Whether the screen shows its search box: the API pages, and the last answer had rows or was a
 * search. It does not depend on the query being read now, so the box stays while a new search or
 * a Clear is on its way, or fails, and the owner can try again from it.
 */
export function searchable<T>(held: Held<T> | null): boolean {
  return held !== null && held.paged && (held.items.length > 0 || held.searching);
}

/**
 * The search text the screen keeps. A bare array means the API ignored `q` and the box is
 * hidden, so the text goes with it: it must not come back later over rows it still filters.
 */
export function searchKept<T>(held: Held<T> | null, q: string | null): string | null {
  return held !== null && !held.paged ? null : q;
}
