// What members are told of (plan PI19) in the in-memory API of fake-api.mjs. The ids are numbered apart from every other
// id of the fake, so that a client that takes one for the other, or a count for an id, is caught.

const UNREAD_MOST = 100;

/** What a business has of it: nothing happened yet, so nobody has read anything. */
export const noNotifications = () => ({ rows: [], nextId: 50_001, readTo: { owner: 0, staff: 0 }, email: { owner: false, staff: false }, emailAvailable: true, failRead: false, failSettings: false });

/** Notifications over the fake's records: a business has them in `notifications`. */
export function fakeNotifications(db, { send, problem, field, body, now, pageOf, resellerName }) {
  const told = () => db().notifications;
  const caller = () => db().role ?? "owner";
  const isUnread = (row) => row.id > told().readTo[caller()];
  const setting = () => ({ email: told().email[caller()], emailAvailable: told().emailAvailable });
  const numberOf = (records, id) => records.find((each) => each.id === id)?.number ?? null;
  const LIST = {
    tag: "n",
    parts: 1,
    key: (row) => [row.id],
    fromParts: ([id]) => (Number.isInteger(id) && id >= 1 ? [id] : null),
    compare: (a, b) => b[0] - a[0],
    view: (row) => ({ ...row, orderNumber: numberOf(db().orders, row.orderId), quoteNumber: numberOf(db().quotes, row.quoteId), resellerName: resellerName(row), unread: isUnread(row) }),
  };

  return {
    /** A reseller or a payer did this. What has no order is at the branch its reseller orders from. */
    add(kind, { order = null, quote = null }) {
      const { resellerId } = order ?? quote;
      const branchId = order?.branchId ?? db().resellers.find(({ id }) => id === resellerId).branchId;
      told().rows.push({ id: told().nextId++, kind, at: now(), orderId: order?.id ?? null, quoteId: quote?.id ?? null, resellerId, branchId });
    },
    owns: (path) => /^\/notifications(\/|$)/.test(path),
    async answer(req, res, url, path) {
      // An API of before notifications has none of these paths.
      if (db().legacy) return problem(res, 404, "Not found");
      if (path === "/notifications") return pageOf(res, url, told().rows, LIST);
      if (path === "/notifications/count") return send(res, 200, { unread: Math.min(UNREAD_MOST, told().rows.filter(isUnread).length) });
      if (path === "/notifications/read" && req.method === "POST") {
        if (told().failRead) return problem(res, 500, "Something went wrong");
        const upTo = (await body(req))?.upTo;
        if (!Number.isInteger(upTo) || upTo < 1) return field(res, "upTo", "Use the id of a notification");
        // No further than the newest there is, and never back.
        told().readTo[caller()] = Math.max(told().readTo[caller()], Math.min(upTo, told().rows.at(-1)?.id ?? 0));
        return send(res, 204);
      }
      if (path === "/notifications/settings") {
        if (told().failSettings) return problem(res, 500, "Something went wrong");
        if (req.method === "GET") return send(res, 200, setting());
        const email = (await body(req))?.email;
        if (typeof email !== "boolean") return field(res, "email", "Enter true or false");
        if (email && !told().emailAvailable) return problem(res, 503, "Email is not set up on this server");
        told().email[caller()] = email;
        return send(res, 200, setting());
      }
      return problem(res, 404, "Not found");
    },
    /** Test hook: whether the server sends email, and what fails, from now on until the next reset. */
    async change(req, res) {
      Object.assign(told(), await body(req));
      return send(res, 204);
    },
  };
}
