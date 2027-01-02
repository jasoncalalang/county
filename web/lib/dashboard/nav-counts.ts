// What the links of the navigation count, and how each count is shown and said.
import { unreadShown, unreadSpoken } from "./notifications";

export interface NavCounts {
  /** The orders to confirm, of every date. */
  placed: number;
  /** What the member has not read, 100 for that or more; null when it is not known. */
  unread: number | null;
}

/** The count beside a link: the pill, and what a screen reader says for the link. Null when there is nothing to count. */
export function navCount(href: string, { placed, unread }: NavCounts): { shown: string; spoken: string } | null {
  if (href === "/orders" && placed > 0) return { shown: String(placed), spoken: `Orders, ${placed} to confirm` };
  if (href === "/notifications" && unread) return { shown: unreadShown(unread), spoken: `Notifications, ${unreadSpoken(unread)}` };
  return null;
}
