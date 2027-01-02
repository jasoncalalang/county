import type { NotificationCountView } from "../api-types";
import { loadCounts } from "./counts";
import type { Get } from "./paging";

// What members are told of (plan PI19, ADR 0028): what resellers and payers did, and what of it the member has read.

/** How much the member has not read, 100 for that or more; null when the API does not say. */
export async function readUnread(get: Get): Promise<number | null> {
  const unread = (await loadCounts<NotificationCountView>(get, "/notifications/count"))?.unread;
  return typeof unread === "number" ? unread : null;
}

/** The API counts no further than 100. */
const isMore = (unread: number): boolean => unread > 99;

/** The number beside the link. */
export const unreadShown = (unread: number): string => (isMore(unread) ? "99+" : String(unread));

/** The same for a screen reader. */
export const unreadSpoken = (unread: number): string => (isMore(unread) ? "more than 99 unread" : `${unread} unread`);
