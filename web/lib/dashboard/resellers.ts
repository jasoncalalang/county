import type { ResellerView } from "../api-types";
import { TIME_ZONE } from "../format";
import { loadRows, searchText, type Get } from "./paging";

export type LinkStatus = { expired: boolean; label: string };

const day = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", year: "numeric", timeZone: TIME_ZONE });

/** `26 Feb 2027`, the day in Manila. */
function expiryDay(instant: Date): string {
  const parts = day.formatToParts(instant);
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
  return `${get("day")} ${get("month")} ${get("year")}`;
}

/** Whether a reseller's order link still works at `now`, and the line the owner reads about it. */
export function linkStatus(reseller: Pick<ResellerView, "linkExpiresAt">, now: Date): LinkStatus {
  const expiresAt = new Date(reseller.linkExpiresAt);
  // The API refuses a link at its expiry, not only after it.
  const expired = now.getTime() >= expiresAt.getTime();
  return { expired, label: `Link ${expired ? "expired" : "expires"} ${expiryDay(expiresAt)}` };
}

/**
 * The reseller an order or quote names, found by searching for the name it carries, which spares
 * the page reading every reseller. Null when no match has the id or the lookup fails: the page
 * then shows without the mobile number, never as "not found".
 */
export async function findReseller(get: Get, id: number, name: string): Promise<ResellerView | null> {
  try {
    const { items } = await loadRows<ResellerView>(get, "/resellers", { q: searchText(name) }, Infinity);
    return items.find((r) => r.id === id) ?? null;
  } catch {
    return null;
  }
}

/** The reseller an address names by its id, or null when there is none or the list does not load. */
export async function resellerById(get: Get, id: string): Promise<ResellerView | null> {
  try {
    const { items } = await loadRows<ResellerView>(get, "/resellers", {}, Infinity);
    return items.find((r) => String(r.id) === id) ?? null;
  } catch {
    return null;
  }
}

/** The row of a reseller after its link or status changed: only the list says when they last ordered and what they owe. */
export function afterAction({ lastOrderAt, owed, credit }: ResellerView, answer: ResellerView): ResellerView {
  return { ...answer, lastOrderAt, owed, credit };
}
