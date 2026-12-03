// The count endpoints (GET /orders/counts, GET /quotes/counts) are newer than the lists: an API
// release from before paging answers 404 for them, and the screens then show no numbers.
import { hasStatus } from "./errors";
import { listPath, type Get, type QueryValue } from "./paging";

/** The counts at `path`, or null on a 404 (an older API). Any other failure is thrown. */
export async function loadCounts<T>(get: Get, path: string, query: Record<string, QueryValue> = {}): Promise<T | null> {
  try {
    return await get<T>(listPath(path, query));
  } catch (error) {
    if (hasStatus(error, 404)) return null;
    throw error;
  }
}
