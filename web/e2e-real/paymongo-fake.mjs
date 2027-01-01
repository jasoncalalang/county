// A stand-in for PayMongo on this machine (plan PI17): the four calls county makes of it, the page where an order is
// paid, and the signed event that tells county of it. It moves no money and takes any secret key by its form, which
// no file holds. It knows nothing beyond the run.
import { createHmac, randomBytes } from "node:crypto";
import { createServer } from "node:http";

const port = Number(process.env.PAYMONGO_PORT);
const origin = `http://127.0.0.1:${port}`;
const id = (kind) => `${kind}_${randomBytes(12).toString("hex")}`;

const hooks = [];
const sessions = new Map();
/** The session each request key made: PayMongo makes none twice. */
const requests = new Map();

const webhookView = ({ id: hookId, secret }) => ({ data: { id: hookId, type: "webhook", attributes: { secret_key: secret, status: "enabled" } } });
const resourceOf = ({ id: sessionId, status, payments }) => ({
  id: sessionId,
  type: "checkout_session",
  attributes: { checkout_url: `${origin}/pay/${sessionId}`, status, payments },
});
const sessionView = (session) => ({ data: resourceOf(session) });

function send(response, status, body) {
  response.writeHead(status, { "content-type": "application/json" });
  response.end(JSON.stringify(body));
}
const refused = (response, status, code) => send(response, status, { errors: [{ code, detail: "Refused by the stand-in" }] });

/** The secret key a call is made with, or null: it is the user of Basic authentication, with no password. */
function keyOf({ headers }) {
  const [, credentials = ""] = /^Basic (\S+)$/.exec(headers.authorization ?? "") ?? [];
  const [key, password] = Buffer.from(credentials, "base64").toString("utf8").split(":");
  return /^sk_(test|live)_\w+$/.test(key) && password === "" ? key : null;
}

async function textOf(request) {
  let text = "";
  for await (const chunk of request) text += chunk;
  return text;
}

function addHook(response, key, { url, events }) {
  if (events?.[0] !== "checkout_session.payment.paid") return refused(response, 400, "parameter_invalid");
  const hook = { id: id("hook"), key, url, secret: id("whsk") };
  hooks.push(hook);
  return send(response, 200, webhookView(hook));
}

function makeSession(response, key, requestKey, attributes) {
  const before = requests.get(`${key} ${requestKey}`);
  if (before) return send(response, 200, sessionView(before));
  const [{ amount, currency }] = attributes.line_items;
  if (!requestKey || currency !== "PHP" || !Number.isInteger(amount) || attributes.send_email_receipt !== false) return refused(response, 400, "parameter_invalid");
  const session = { id: id("cs"), key, amount, status: "active", payments: [], returnTo: attributes.success_url };
  sessions.set(session.id, session);
  requests.set(`${key} ${requestKey}`, session);
  return send(response, 200, sessionView(session));
}

/** What is told of a session that was paid, as its account's endpoints get it: signed over the very bytes. */
async function tell(session) {
  const live = session.key.startsWith("sk_live_");
  const event = { data: { id: id("evt"), type: "event", attributes: { type: "checkout_session.payment.paid", livemode: live, data: resourceOf(session) } } };
  const body = JSON.stringify(event);
  const at = Math.floor(Date.now() / 1000);
  for (const { url, secret } of hooks.filter(({ key }) => key === session.key)) {
    const signature = createHmac("sha256", secret).update(`${at}.${body}`).digest("hex");
    const header = `t=${at},te=${live ? "" : signature},li=${live ? signature : ""}`;
    const answer = await fetch(url, { method: "POST", headers: { "content-type": "application/json", "paymongo-signature": header }, body });
    if (!answer.ok) console.error(`an event was not taken: ${answer.status}`);
  }
}

/** The page where a session is paid. Of one button county is told, of the other it is not. */
async function payPage(request, response, session) {
  if (request.method === "POST") {
    const silent = new URLSearchParams(await textOf(request)).has("silent");
    session.status = "expired";
    session.payments.push({ id: id("pay"), type: "payment", attributes: { status: "paid", amount: session.amount, currency: "PHP", source: { type: "qrph" } } });
    if (!silent) await tell(session);
    response.writeHead(303, { location: session.returnTo });
    return response.end();
  }
  response.writeHead(200, { "content-type": "text/html; charset=utf-8" });
  return response.end(`<!doctype html><html lang="en"><title>A page for PayMongo's</title><h1>A page for PayMongo's</h1><p>PHP ${(session.amount / 100).toFixed(2)}</p>
<form method="post"><button>Pay with QR Ph</button> <button name="silent" value="1">Pay, and tell nobody</button></form></html>`);
}

createServer(async (request, response) => {
  const path = new URL(request.url, origin).pathname;
  if (path === "/healthz") return send(response, 200, {});
  // Where county asked to be told, for a test that forges an event.
  if (path === "/hooks") return send(response, 200, hooks.map(({ url }) => url));
  const paying = /^\/pay\/(\w+)$/.exec(path);
  const paid = paying && sessions.get(paying[1]);
  if (paid) return payPage(request, response, paid);

  const key = keyOf(request);
  if (!key) return refused(response, 401, "authentication_failed");
  const call = `${request.method} ${path}`;
  if (call === "POST /v1/webhooks") return addHook(response, key, JSON.parse(await textOf(request)).data.attributes);
  if (call === "POST /v2/checkout_sessions") return makeSession(response, key, request.headers["idempotency-key"], JSON.parse(await textOf(request)).data.attributes);
  const [, sessionId, expiry] = /^\/v1\/checkout_sessions\/(\w+)(\/expire)?$/.exec(path) ?? [];
  const session = sessions.get(sessionId);
  if (session?.key !== key) return refused(response, 404, "resource_not_found");
  if (!expiry) return send(response, 200, sessionView(session));
  if (session.status !== "active") return refused(response, 400, "parameter_invalid");
  session.status = "expired";
  return send(response, 200, sessionView(session));
}).listen(port, "127.0.0.1", () => console.log(`a stand-in for PayMongo on ${origin}`));
