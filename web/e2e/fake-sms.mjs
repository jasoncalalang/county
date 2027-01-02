// Texts to resellers (plan PI19) of the in-memory API in fake-api.mjs: the business's Semaphore account, which
// resellers have texts on, and the list of texts. Nothing here calls Semaphore: a key is taken for its form, a test can
// have Semaphore refuse one or be down, and a text waits until a test says what became of it. The ids are numbered apart
// from every other id of the fake.

const API_KEY = /^[A-Za-z0-9]{8,100}$/;
const SENDER_NAME = /^[A-Za-z0-9]{1,11}$/;

/** What a business has of it: no account yet, on a server that can keep a key, with Semaphore up and taking any key. */
export const noSms = () => ({ available: true, connection: null, down: false, refuse: false, messages: [], nextId: 70_001 });

/** Texts over the fake's records: a business has them in `sms`. A reseller is answered as `resellerView` has them. */
export function fakeSms(db, { send, problem, field, body, now, audit, resellerView, resellerName, pageOf }) {
  const sms = () => db().sms;
  /** Whether texts can go: not while the stored key cannot be read. */
  const connected = () => sms().available && sms().connection !== null;
  const account = () => ({
    available: sms().available,
    connected: connected(),
    senderName: connected() ? sms().connection.senderName : null,
    connectedAt: connected() ? sms().connection.connectedAt : null,
  });
  const audited = (action, from, to) => audit({ action, changes: from === to ? [] : [{ field: "sms_sender_name", from, to }] });

  function connect(res, { apiKey, senderName = null }) {
    if (typeof apiKey !== "string") return field(res, "apiKey", "Enter the API key");
    if (!API_KEY.test(apiKey)) return field(res, "apiKey", "Enter the API key as Semaphore shows it: letters and digits");
    if (senderName !== null && !SENDER_NAME.test(senderName)) return field(res, "senderName", "Enter a sender name registered with Semaphore: up to 11 letters and digits");
    if (!sms().available) return problem(res, 503, "Text messages are not set up on this server");
    if (sms().down) return problem(res, 503, "Semaphore could not confirm this key. Nothing was changed. Try again.");
    if (sms().refuse) return field(res, "apiKey", "Semaphore did not accept this key");
    const before = sms().connection?.senderName ?? null;
    sms().connection = { senderName, connectedAt: now() };
    audited("sms_connected", before, senderName);
    return send(res, 200, account());
  }
  function disconnect(res) {
    const before = sms().connection;
    sms().connection = null;
    if (before) audited("sms_disconnected", before.senderName, null);
    return send(res, 200, account());
  }

  /** Turns a reseller's texts on or off: the audit log hears only of a change. */
  function set(res, id, action) {
    const reseller = db().resellers.find((r) => r.id === id);
    if (!reseller) return problem(res, 404, "Not found");
    const on = action === "start";
    if (reseller.sms !== on) audit({ action: on ? "reseller_sms_started" : "reseller_sms_stopped", resellerName: reseller.name });
    reseller.sms = on;
    return send(res, 200, resellerView(reseller));
  }

  const queue = (order, kind, { state = "waiting", reason = null } = {}) =>
    sms().messages.push({ id: sms().nextId++, kind, state, reason, at: now(), orderId: order.id, resellerId: order.resellerId });
  const orderOf = (id) => db().orders.find((order) => order.id === id);
  const LIST = {
    tag: "m",
    parts: 1,
    key: (row) => [row.id],
    fromParts: ([id]) => (Number.isInteger(id) && id >= 1 ? [id] : null),
    compare: (a, b) => b[0] - a[0],
    view: (row) => ({ ...row, orderNumber: orderOf(row.orderId).number, resellerName: resellerName(row) }),
  };

  const SETTINGS = "/settings/sms";
  const SWITCH = /^\/resellers\/(\d+)\/sms\/(start|stop)$/;
  return {
    /** A member confirmed or cancelled this order: a text waits for a reseller who is on, of a business that is connected. */
    changed(order, kind) {
      if (sms().connection && db().resellers.find(({ id }) => id === order.resellerId).sms) queue(order, kind);
    },
    owns: (path) => path === SETTINGS || path === "/sms-messages" || SWITCH.test(path),
    async answer(req, res, url, path) {
      // An API of before texts has no such path.
      if (db().legacy) return problem(res, 404, "Not found");
      const pressed = SWITCH.exec(path);
      if (pressed) return set(res, Number(pressed[1]), pressed[2]);
      if (path === "/sms-messages") return pageOf(res, url, sms().messages, LIST);
      if (req.method === "PUT") return connect(res, (await body(req)) ?? {});
      return req.method === "DELETE" ? disconnect(res) : send(res, 200, account());
    },
    /** Test hook: what the server and Semaphore are from now on, until the next reset, and texts of orders to list, oldest first. */
    async change(req, res) {
      const { messages = [], ...rest } = await body(req);
      Object.assign(sms(), rest);
      for (const { orderId, kind, ...became } of messages) queue(orderOf(orderId), kind, became);
      return send(res, 204);
    },
  };
}
