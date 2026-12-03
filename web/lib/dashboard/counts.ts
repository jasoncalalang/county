// The count endpoints (GET /orders/counts, GET /quotes/counts) are newer than the lists: an API
// release from before paging answers 404 for them, and the screens then show no numbers.
import type { Get, QueryValue } from "./paging";

export async function loadCounts<T>(_get: Get, _path: string, _query: Record<string, QueryValue> = {}): Promise<T | null> {
  throw new Error("not implemented");
}
