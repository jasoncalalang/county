// Lists come as pages: `{items, nextCursor}` (plan PI4). A bare array is an older API's whole list,
// which ignored `limit`, `after` and `q`, so it reads as a list that cannot be searched or paged.
import type { Page } from "../api-types";

export type Get = <T>(path: string) => Promise<T>;

/** What a list calls one of its rows. */
export type KeyOf<T> = (row: T) => string | number;

export type QueryValue = string | number | null | undefined;

export interface Rows<T> {
  items: T[];
  /** A page followed the last row read, so asking for more can find rows. */
  more: boolean;
  /** False when the API answered a bare array: it ignored `limit`, `after` and `q`. */
  paged: boolean;
}

const MAX_LIMIT = 200;
const MAX_SEARCH = 80;

/** A page, or a bare array as the whole list with no cursor. Anything else is not a list. */
export function readPage<T>(body: unknown): Page<T> & { paged: boolean } {
  if (Array.isArray(body)) return { items: body as T[], nextCursor: null, paged: false };
  if (typeof body === "object" && body !== null) {
    const { items, nextCursor } = body as Record<string, unknown>;
    if (Array.isArray(items) && (typeof nextCursor === "string" || nextCursor === null)) {
      return { items: items as T[], nextCursor, paged: true };
    }
  }
  throw new Error("The list is neither a page nor an array");
}

/** The path with its query string, built by URLSearchParams so a value can never add a parameter. */
export function listPath(path: string, query: Record<string, QueryValue>): string {
  const params = new URLSearchParams();
  for (const [name, value] of Object.entries(query)) {
    if (value !== undefined && value !== null && value !== "") params.set(name, String(value));
  }
  const text = params.toString();
  return text === "" ? path : `${path}?${text}`;
}

/**
 * Reads pages from the first row until `want` rows are held, the cursor is null, a page is empty
 * or the API answers a bare array. `want` of `Infinity` reads the whole list. Two rows with one
 * `keyOf` are the same row, read twice.
 */
export async function loadRows<T extends { id: number }>(
  get: Get,
  path: string,
  query: Record<string, QueryValue>,
  want: number,
  keyOf: KeyOf<T> = ({ id }) => id,
): Promise<Rows<T>> {
  let items: T[] = [];
  let after: string | null = null;
  for (;;) {
    const limit = Math.min(MAX_LIMIT, want - items.length);
    const page: Page<T> & { paged: boolean } = readPage<T>(await get(listPath(path, { ...query, limit, after })));
    // A bare array is the whole list, so it replaces what earlier pages gave (an old API pod
    // answering in the middle of a walk), and is never added to it.
    if (!page.paged) return { items: page.items, more: false, paged: false };
    // A row whose place in the list moved between two requests (an order confirmed meanwhile) comes
    // again, further on: the later read is the fresh one, held once, at its later place.
    const again = new Set(page.items.map(keyOf));
    items = [...items.filter((row) => !again.has(keyOf(row))), ...page.items];
    if (page.items.length === 0 || page.nextCursor === null) return { items, more: false, paged: true };
    if (items.length >= want) return { items, more: true, paged: true };
    after = page.nextCursor;
  }
}

/** What the search box sends: trimmed, at most 80 characters (code points, as the API counts them), and null when nothing is left. */
export function searchText(input: string): string | null {
  const text = Array.from(input.trim()).slice(0, MAX_SEARCH).join("").trim();
  return text === "" ? null : text;
}
