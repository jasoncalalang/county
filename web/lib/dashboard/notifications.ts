import type { NotificationCountView, NotificationKind, NotificationView } from "../api-types";
import { quoteNumber } from "../format";
import { loadCounts } from "./counts";
import { hasStatus, TRY_AGAIN } from "./errors";
import type { Verbs } from "./api";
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

/** The order or the quote that a sentence is about. It has an address only when its id is one: an id is data. */
interface About {
  text: string;
  href: string | null;
}
const at = (path: string, id: unknown): string | null => (Number.isSafeInteger(id) && Number(id) > 0 ? `${path}/${id}` : null);
const orderOf = ({ orderId, orderNumber }: NotificationView): About => ({ text: `order #${orderNumber}`, href: at("/orders", orderId) });
const quoteOf = (n: NotificationView): About => ({ text: `quote ${quoteNumber(n.quoteNumber!)}`, href: at("/quotes", n.quoteId) });

type Sentence = [before: string, about: About | null, after?: string];

const SENTENCES: Record<NotificationKind, (n: NotificationView) => Sentence> = {
  order_placed: (n) => [`${n.resellerName} placed `, orderOf(n)],
  order_cancelled: (n) => [`${n.resellerName} cancelled `, orderOf(n)],
  quote_accepted: (n) => [`${n.resellerName} accepted ${quoteOf(n).text}, now `, orderOf(n)],
  quote_declined: (n) => [`${n.resellerName} declined `, quoteOf(n)],
  discrepancy_reported: (n) => [`${n.resellerName} reported a problem with the delivery of `, orderOf(n)],
  paid_online: (n) => ["An online payment came in for ", orderOf(n), ` of ${n.resellerName}`],
};

/** A kind of a newer API, which has no words here yet. */
function somethingNew(n: NotificationView): Sentence {
  if (n.orderNumber !== null) return ["Something new happened on ", orderOf(n)];
  if (n.quoteNumber !== null) return ["Something new happened on ", quoteOf(n)];
  return ["Something new happened. Reload to see it.", null];
}

export function notificationLine(n: NotificationView): NotificationLine {
  const [before, about, after = ""] = Object.hasOwn(SENTENCES, n.kind) ? SENTENCES[n.kind](n) : somethingNew(n);
  if (about?.href) return { before, link: { text: about.text, href: about.href }, after };
  return { before: before + (about?.text ?? ""), link: null, after };
}

/** What stands in the place of the list when its first read fails, or null for a 401, which is on its way to sign-in. */
export function listFailure(error: unknown): string | null {
  if (hasStatus(error, 401)) return null;
  return hasStatus(error, 404) ? "Notifications are not available yet. Reload and try again." : "Could not load notifications, try again";
}

type Mark = Pick<NotificationView, "id" | "unread">;

/** How far "Mark all as read" marks: the newest one on the screen, so that none is marked unseen. Null when it is read. */
export function markUpTo(rows: Mark[]): number | null {
  const newest = rows.at(0);
  return newest?.unread ? newest.id : null;
}

/** The rows once everything up to this one is read. */
export function markedRead<T extends Mark>(rows: T[], upTo: number): T[] {
  return rows.map((row) => (row.id <= upTo ? { ...row, unread: false } : row));
}

/** Tells the API. A refusal has no message when it is on its way to sign-in. */
export async function markRead(api: Pick<Verbs, "post">, upTo: number): Promise<{ kind: "marked" } | { kind: "refused"; message: string | null }> {
  try {
    await api.post("/notifications/read", { upTo });
    return { kind: "marked" };
  } catch (error) {
    return { kind: "refused", message: hasStatus(error, 401) ? null : TRY_AGAIN };
  }
}
