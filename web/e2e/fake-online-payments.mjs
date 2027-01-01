// Online payments (plan PI17) of the in-memory API in fake-api.mjs: the business's PayMongo account. Nothing here calls
// PayMongo: a key is taken for its form, and a test can have PayMongo be down.

/** The mode of a secret key by its form; what the API says of any other. */
function read(key) {
  const [, mode] = /^sk_(test|live)_[A-Za-z0-9]{8,}$/.exec(key) ?? [];
  if (mode) return { mode };
  return { refusal: key.startsWith("pk_") ? "This is the public key. Enter the secret key, which starts with sk_" : "Enter the secret key as PayMongo shows it, starting with sk_test_ or sk_live_" };
}

/** What a business has of it: no account yet, on a server that can keep a key, with PayMongo up. */
export const noOnline = () => ({ available: true, connection: null, down: false });

/** Online payments over the fake's records: a business has them in `online`. */
export function fakeOnlinePayments(db, { send, problem, field, now, audit, body }) {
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

  const SETTINGS = "/settings/online-payments";
  return {
    owns: (path) => path === SETTINGS,
    async answer(req, res) {
      // An API of before online payments has no such path.
      if (db().legacy) return problem(res, 404, "Not found");
      if (req.method === "PUT") return connect(res, await body(req));
      return req.method === "DELETE" ? disconnect(res) : send(res, 200, account());
    },
    /** Test hook: what PayMongo or the stored key is from now on, until the next reset. */
    async change(req, res) {
      const { down, unreadable } = await body(req);
      online().down = down ?? online().down;
      if (unreadable) online().connection.state = "unreadable";
      return send(res, 204);
    },
  };
}
