// Online payments (plan PI17) of the in-memory API in fake-api.mjs: the business's PayMongo account, and what is paid
// with it on a page that stands for PayMongo's. Nothing here calls PayMongo: a key is taken for its form, and a test can
// have PayMongo be down or keep to itself what was paid.

const ASKED_EVERY = 60_000;
const escaped = (text) => text.replace(/[&<>"]/g, (c) => `&#${c.charCodeAt(0)};`);

/** The mode of a secret key by its form; what the API says of any other. */
function read(key) {
  const [, mode] = /^sk_(test|live)_[A-Za-z0-9]{8,}$/.exec(key) ?? [];
  if (mode) return { mode };
  return { refusal: key.startsWith("pk_") ? "This is the public key. Enter the secret key, which starts with sk_" : "Enter the secret key as PayMongo shows it, starting with sk_test_ or sk_live_" };
}

/** What a business has of it: no account yet, on a server that can keep a key, with PayMongo up and telling what is paid. */
export const noOnline = () => ({ available: true, connection: null, down: false, silent: false, channel: "qrph", sessions: [] });

/** Online payments over the fake's records: a business has them in `online`. */
export function fakeOnlinePayments(db, { send, problem, field, now, audit, body, payments, orderView, origin, returnTo }) {
  const online = () => db().online;
  function account() {
    const { available, connection } = online();
    return { available, state: connection?.state ?? "none", connectedAt: connection?.connectedAt ?? null };
  }
  const audited = (action, from, to) => audit({ action, changes: [{ field: "online_payments_mode", from, to }] });

  function connect(res, { secretKey }) {
    const { mode, refusal } = read(secretKey);
    if (refusal) return field(res, "secretKey", refusal);
    if (online().down) return problem(res, 503, "PayMongo could not confirm this key. Nothing was changed. Try again.");
    const before = online().connection;
    // The key already there registers nothing.
    if (before?.key !== secretKey || before.state === "unreadable") {
      online().connection = { key: secretKey, mode, state: mode, connectedAt: now() };
      audited("online_payments_connected", before?.mode ?? null, mode);
    }
    return send(res, 200, account());
  }
  function disconnect(res) {
    const before = online().connection;
    online().connection = null;
    if (before) audited("online_payments_disconnected", before.mode, null);
    return send(res, 200, account());
  }

  /** What an order owes when it can be paid online, or nothing. */
  function due(order) {
    const { paid, amountDue } = payments.money(order);
    return order.status !== "cancelled" && !paid && amountDue >= 1 ? amountDue : null;
  }
  const sessionOf = (order) => online().sessions.find((session) => session.orderId === order.id && session.state === "open");
  const lastOf = (order) => online().sessions.findLast((session) => session.orderId === order.id);
  const usable = () => ["test", "live"].includes(account().state);

  function offer(order) {
    const amount = usable() ? due(order) : null;
    return { offered: amount !== null, amount, test: amount !== null && account().state === "test", waiting: Boolean(sessionOf(order)) };
  }
  /** The address where the order is paid: the same one while it owes the same. */
  function pay(res, order) {
    const amount = due(order);
    if (!usable()) return problem(res, 409, "Online payment is not available");
    if (amount === null) return problem(res, 409, "This order cannot be paid online");
    if (online().down) return problem(res, 503, "Online payment is not available right now");
    let session = sessionOf(order);
    if (session && session.amount !== amount) session = void (session.state = "expired");
    if (!session) {
      session = { id: online().sessions.length + 1, orderId: order.id, amount, test: account().state === "test", state: "open", startedAt: now(), askedAt: Date.now(), channel: null };
      online().sessions.push(session);
    }
    return send(res, 200, { checkoutUrl: `${origin}/api/__checkout/${session.id}` });
  }

  /** What was paid comes to the business. With a test key nothing is recorded. */
  function arrived(session) {
    session.state = session.test ? "test_paid" : "paid";
    if (!session.test) payments.cameOnline(db().orders.find((order) => order.id === session.orderId), session);
  }
  /** Asks for the order's session; the status and the words when there is no answer. */
  function unanswered(order) {
    const session = sessionOf(order);
    if (!session) return null;
    if (Date.now() - session.askedAt < ASKED_EVERY) return [409, "PayMongo was asked less than a minute ago. Try again shortly."];
    session.askedAt = Date.now();
    if (online().down) return [503, "PayMongo did not answer. Try again."];
    if (session.channel !== null) arrived(session);
    return null;
  }

  /** The page that stands for PayMongo's: paid there, the payer goes back to where the business's pages say. */
  function checkout(req, res, id) {
    const session = online().sessions.find((each) => each.id === id && each.state === "open");
    if (!session) return problem(res, 404, "Not found");
    if (req.method === "POST") {
      session.channel = online().channel;
      if (!online().silent) arrived(session);
      res.writeHead(303, { location: returnTo });
      return res.end();
    }
    res.writeHead(200, { "content-type": "text/html; charset=utf-8" });
    return res.end(`<!doctype html><html lang="en"><title>A page for PayMongo's</title><h1>A page for PayMongo's</h1><p>${escaped(`₱${session.amount.toFixed(2)}`)}</p><form method="post"><button>Pay with QR Ph</button></form></html>`);
  }

  const SETTINGS = "/settings/online-payments";
  const CHECK = /^\/orders\/(\d+)\/online-payment\/check$/;
  return {
    checkout,
    /** What a reseller's link asks of one of its orders: the offer, the address to pay at, or a check. */
    ofLink(req, res, order, what) {
      if (db().legacy) return problem(res, 404, "Not found");
      if (what === "check") unanswered(order);
      return req.method === "POST" && what !== "check" ? pay(res, order) : send(res, 200, offer(order));
    },
    /** What an opened order says of a payment that was started. */
    ofOrder(order) {
      const session = lastOf(order);
      const shown = session && ["open", "test_paid"].includes(session.state);
      return { onlinePayment: shown ? { state: session.state, amount: session.amount, startedAt: session.startedAt } : null };
    },
    owns: (path) => path === SETTINGS || CHECK.test(path),
    async answer(req, res, path) {
      // An API of before online payments has no such path.
      if (db().legacy) return problem(res, 404, "Not found");
      const [, id] = CHECK.exec(path) ?? [];
      if (id) {
        const order = db().orders.find((each) => each.id === Number(id));
        if (!order) return problem(res, 404, "Not found");
        const why = unanswered(order);
        return why ? problem(res, ...why) : send(res, 200, orderView(order));
      }
      if (req.method === "PUT") return connect(res, await body(req));
      return req.method === "DELETE" ? disconnect(res) : send(res, 200, account());
    },
    /** Test hook: what PayMongo or the stored key is from now on, until the next reset, and that a minute went by. */
    async change(req, res) {
      const { unreadable, minute, ...more } = await body(req);
      Object.assign(online(), more);
      if (minute) for (const session of online().sessions) session.askedAt -= ASKED_EVERY;
      if (unreadable) online().connection.state = "unreadable";
      return send(res, 204);
    },
  };
}
