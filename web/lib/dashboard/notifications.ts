import type { Get } from "./paging";

// What members are told of (plan PI19, ADR 0028): what resellers and payers did, and what of it the member has read.

/** How much the member has not read, 100 for that or more; null when the API does not say. */
export async function readUnread(get: Get): Promise<number | null> {
  throw new Error(`not implemented: ${typeof get}`);
}
