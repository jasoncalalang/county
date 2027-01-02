import type { NotificationCountView, NotificationView } from "../api-types";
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

/** What happened as one sentence, and the part of it that leads to the order or the quote. */
export interface NotificationLine {
  before: string;
  link: { text: string; href: string } | null;
  after: string;
}

export function notificationLine(n: NotificationView): NotificationLine {
  throw new Error(`not implemented: ${n.kind}`);
}

/** What stands in the place of the list when its first read fails, or null for a 401, which is on its way to sign-in. */
export function listFailure(error: unknown): string | null {
  throw new Error(`not implemented: ${error}`);
}
