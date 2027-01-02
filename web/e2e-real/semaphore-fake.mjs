// A stand-in for Semaphore on this machine (plan PI19): the two calls county makes of it. It texts nobody and takes any
// API key by its form, which no file holds. It knows nothing beyond the run, and keeps what it was sent for a spec to read.
import { createServer } from "node:http";

const port = Number(process.env.SEMAPHORE_PORT);
const origin = `http://127.0.0.1:${port}`;
const texts = [];

function send(response, status, body) {
  response.writeHead(status, { "content-type": "application/json" });
  response.end(JSON.stringify(body));
}
const isKey = (key) => /^[A-Za-z0-9]{8,100}$/.test(key ?? "");

async function textOf(request) {
  let text = "";
  for await (const chunk of request) text += chunk;
  return text;
}

/** Takes a text, and says of it what Semaphore does: a list of one, with the number in it. */
function take(response, fields) {
  const [key, number, message] = ["apikey", "number", "message"].map((name) => fields.get(name));
  if (!/^639\d{9}$/.test(number ?? "") || !message) return send(response, 422, { number: ["Refused by the stand-in"] });
  texts.push({ key, number, message, sender: fields.get("sendername") });
  return send(response, 200, [{ message_id: texts.length, recipient: number, message, status: "Pending", type: "Single" }]);
}

createServer(async (request, response) => {
  const { pathname, searchParams } = new URL(request.url, origin);
  if (pathname === "/healthz") return send(response, 200, {});
  // What an account was asked to send, for a spec that knows its key.
  if (pathname === "/texts") return send(response, 200, texts.filter(({ key }) => key === searchParams.get("apikey")).map(({ number, message, sender }) => ({ number, message, sender })));

  const call = `${request.method} ${pathname}`;
  const fields = call === "POST /api/v4/messages" ? new URLSearchParams(await textOf(request)) : searchParams;
  if (!isKey(fields.get("apikey"))) return send(response, 401, { message: "Refused by the stand-in" });
  if (call === "POST /api/v4/messages") return take(response, fields);
  if (call === "GET /api/v4/account") return send(response, 200, { account_id: 1, account_name: "The stand-in", status: "Active", credit_balance: 100 });
  return send(response, 404, {});
}).listen(port, "127.0.0.1", () => console.log(`a stand-in for Semaphore on ${origin}`));
