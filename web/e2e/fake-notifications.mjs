// What members are told of (plan PI19) in the in-memory API of fake-api.mjs. The ids are numbered apart from every other
// id of the fake, so that a client that takes one for the other, or a count for an id, is caught.

const UNREAD_MOST = 100;

/** What a business has of it: nothing happened yet, so nobody has read anything. */
export const noNotifications = () => ({ rows: [], nextId: 50_001, readTo: { owner: 0, staff: 0 } });

/** Notifications over the fake's records: a business has them in `notifications`. */
export function fakeNotifications(db, { send, problem, now }) {
  const told = () => db().notifications;
  const caller = () => db().role ?? "owner";
  const isUnread = (row) => row.id > told().readTo[caller()];

  return {
    /** A reseller or a payer did this. */
    add(kind, { order }) {
      told().rows.push({ id: told().nextId++, kind, at: now(), orderId: order.id, resellerId: order.resellerId, branchId: order.branchId });
    },
    owns: (path) => /^\/notifications(\/|$)/.test(path),
    answer(req, res, path) {
      // An API of before notifications has none of these paths.
      if (db().legacy) return problem(res, 404, "Not found");
      if (path === "/notifications/count") return send(res, 200, { unread: Math.min(UNREAD_MOST, told().rows.filter(isUnread).length) });
      return problem(res, 404, "Not found");
    },
  };
}
