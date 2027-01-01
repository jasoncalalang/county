import { afterEach, beforeEach, describe, expect, test, vi } from "vitest";
import type { LinkOrderView, OnlineOfferView } from "../api-types";
import { showOrder } from "./handlers";
import { paymentReturn, payOnline } from "./pay";

// Plan PI17, C-W2: paying an order online, on its page of the reseller's link.

const TOKEN = "AbCdEfGhIjKlMnOpQrStUv";
const O = `/order/${TOKEN}/orders/41`;
const PAY = `${O}/online-payment`;
const WAITING = "If you have paid, it shows here within a few minutes.";

const order: LinkOrderView = {
  id: 41,
  number: 12,
  resellerId: 7,
  resellerName: "Aling Rosa",
  placedAt: "2026-12-31T02:00:00Z",
  deliveryDate: "2027-01-02",
  status: "confirmed",
  total: 1250,
  paid: false,
  note: null,
  confirmedAt: "2026-12-31T03:00:00Z",
  deliveredAt: null,
  cancelledAt: null,
  paidAt: null,
  events: [],
  lines: [{ sellingUnitId: 11, productId: 1, productName: "Tocino", unit: "pack", quantity: 10, price: 125, total: 1250 }],
};
const paid = { ...order, paid: true };

const offer = (more: Partial<OnlineOfferView> = {}): OnlineOfferView => ({ offered: true, amount: 1250, test: false, waiting: false, ...more });
const none = offer({ offered: false, amount: null });

type Answer = { status: number; body?: unknown };
const ok = (body: unknown): Answer => ({ status: 200, body });
const refused = (status: number, detail?: string): Answer => ({ status, body: { status, detail } });

/** What each request is answered, in turn, the last one again and again; a promise is one that is late. */
let answers: Record<string, (Answer | Promise<Answer> | Error)[]>;
let asked: string[];

const fakeFetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
  const key = `${init?.method ?? "GET"} ${String(input).replace("http://localhost:8080/api", "")}`;
  asked.push(key);
  const mine = answers[key] ?? [refused(404, "Not found")];
  const next = mine.length > 1 ? mine.shift()! : mine[0];
  if (next instanceof Error) throw next;
  const given = new Promise<never>((_, reject) => init?.signal?.addEventListener("abort", () => reject(init.signal!.reason)));
  const { status, body } = await Promise.race([next, given]);
  return new Response(body === undefined ? null : JSON.stringify(body), { status });
}) as typeof fetch;

const shown = async (limit?: number) => (await showOrder(TOKEN, "41", fakeFetch, { checkLimit: limit })).text();
const times = (key: string) => asked.filter((each) => each === key).length;
const textOf = (page: string) => page.replace(/<style>[^]*?<\/style>|<script>[^]*?<\/script>/g, "").replace(/<[^>]*>/g, " ");

beforeEach(() => {
  asked = [];
  answers = { [`GET ${O}`]: [ok(order)], [`GET ${PAY}`]: [ok(offer())] };
});
afterEach(() => vi.restoreAllMocks());

describe("what the order's page says of paying online", () => {
  test("a button with what the order owes, in a form that needs no script, and how it is paid", async () => {
    const page = await shown();

    expect(page).toContain(`<form method="post" action="${O}/pay">`);
    expect(page).toContain(">Pay ₱1,250.00 online</button>");
    expect(page).toContain("QR Ph");
    expect(page).not.toMatch(/test mode/i);
    expect(textOf(page)).not.toContain(WAITING);
    expect(asked).toEqual([`GET ${O}`, `GET ${PAY}`]);
  });

  test("the amount is what the API says is owed, not the order's total", async () => {
    answers[`GET ${PAY}`] = [ok(offer({ amount: 400.5 }))];
    expect(await shown()).toContain(">Pay ₱400.50 online</button>");
  });

  test("with a test key, that no money moves", async () => {
    answers[`GET ${PAY}`] = [ok(offer({ test: true }))];
    expect(await shown()).toContain(">Pay ₱1,250.00 online (test mode: no money moves)</button>");
  });

  test("Paid, once it is, and no button", async () => {
    answers[`GET ${O}`] = [ok(paid)];
    answers[`GET ${PAY}`] = [ok(none)];
    const page = await shown();

    expect(page).toContain('<span class="badge paid">Paid</span>');
    expect(page).not.toContain("/pay");
  });

  test.each([
    ["it is not offered", ok(none)],
    ["the API is of before online payments", refused(404)],
    ["it cannot be read", refused(500)],
    ["the answer was cut off, which is read as {}", ok({})],
    ["the API does not answer", new TypeError("fetch failed")],
  ])("nothing when %s", async (_what, answer) => {
    answers[`GET ${PAY}`] = [answer];
    const response = await showOrder(TOKEN, "41", fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(200);
    expect(page).toContain("Order #12 placed");
    expect(page).not.toContain("/pay");
    expect(textOf(page)).not.toMatch(/online|Paid/);
  });
});

describe("a payment that was started and is not confirmed yet", () => {
  const CHECK = `POST ${PAY}/check`;

  beforeEach(() => {
    answers[`GET ${PAY}`] = [ok(offer({ waiting: true }))];
  });

  test("is asked about, and still waiting the page says when it shows, beside the button", async () => {
    answers[CHECK] = [ok(offer({ waiting: true }))];
    const page = await shown();

    expect(textOf(page)).toContain(WAITING);
    expect(page).toContain(">Pay ₱1,250.00 online</button>");
    expect(asked).toEqual([`GET ${O}`, `GET ${PAY}`, CHECK]);
  });

  test("that the check recorded shows as paid at once: the order is read again", async () => {
    answers[`GET ${O}`] = [ok(order), ok(paid)];
    answers[CHECK] = [ok(none)];
    const page = await shown();

    expect(page).toContain('<span class="badge paid">Paid</span>');
    expect(page).not.toContain("/pay");
    expect(textOf(page)).not.toContain(WAITING);
    expect(asked).toEqual([`GET ${O}`, `GET ${PAY}`, CHECK, `GET ${O}`]);
  });

  test("that expired at PayMongo leaves the button, and the order as it was when it cannot be read again", async () => {
    answers[CHECK] = [ok(offer())];
    for (const again of [ok(order), refused(500), new TypeError("fetch failed")]) {
      answers[`GET ${O}`] = [ok(order), again];
      const page = await shown();
      expect(page).toContain(">Pay ₱1,250.00 online</button>");
      expect(textOf(page)).not.toContain(WAITING);
    }
  });

  // T14
  test("is given up after the limit, and the page is shown as it was", async () => {
    answers[CHECK] = [new Promise<never>(() => undefined)];
    const page = await shown(5);

    expect(textOf(page)).toContain(WAITING);
    expect(page).toContain(">Pay ₱1,250.00 online</button>");
    expect(times(`GET ${O}`)).toBe(1);
  });

  test("is waited for 2 seconds", async () => {
    const limit = vi.spyOn(AbortSignal, "timeout");
    answers[CHECK] = [ok(offer({ waiting: true }))];
    await showOrder(TOKEN, "41", fakeFetch);

    expect(limit.mock.calls).toEqual([[2000]]);
  });

  test.each([
    ["fails", refused(503)],
    ["gets no answer", new TypeError("fetch failed")],
    ["is answered in part, which is read as {}", ok({})],
  ])("is shown as it was when the check %s", async (_what, answer) => {
    answers[CHECK] = [answer];
    const page = await shown();

    expect(textOf(page)).toContain(WAITING);
    expect(page).toContain(">Pay ₱1,250.00 online</button>");
    expect(times(`GET ${O}`)).toBe(1);
  });

  test("leaves the order as it was when the second read of it is cut off, which is read as {}", async () => {
    answers[`GET ${O}`] = [ok(order), ok({})];
    answers[CHECK] = [ok(offer())];
    const page = await shown();

    expect(page).toContain("Order #12 placed");
    expect(page).toContain(">Pay ₱1,250.00 online</button>");
  });

  // The session stays open until a check closes it (ADR 0027, 4), but nothing will "show here" of what is paid into it.
  test.each([
    ["paid otherwise meanwhile", paid],
    ["cancelled meanwhile", { ...order, status: "cancelled" as const }],
  ])("is asked about but not promised on an order that was %s", async (_what, now) => {
    answers[`GET ${O}`] = [ok(now)];
    answers[`GET ${PAY}`] = [ok({ ...none, waiting: true })];
    answers[CHECK] = [ok({ ...none, waiting: true })];
    const page = await shown();

    expect(times(CHECK)).toBe(1);
    expect(textOf(page)).not.toContain(WAITING);
    expect(page).not.toContain("/pay");
  });
});

describe("pressing Pay", () => {
  const START = `POST ${PAY}`;
  const ADDRESS = "https://checkout.example.test/cs_1";

  test("sends the payer to where it is paid, and never says from where", async () => {
    answers[START] = [ok({ checkoutUrl: ADDRESS })];
    const response = await payOnline(TOKEN, "41", fakeFetch);

    expect(response.status).toBe(303);
    expect(response.headers.get("location")).toBe(ADDRESS);
    expect(response.headers.get("referrer-policy")).toBe("no-referrer");
    expect(response.headers.get("cache-control")).toBe("no-store");
    expect(asked).toEqual([START]);
  });

  test.each([
    [409, "A payment for this order is in progress. Try again in a few minutes."],
    [409, "This order cannot be paid online"],
    [503, "Online payment is not available right now"],
  ])("shows the order with why not on a %i: %s", async (status, detail) => {
    answers[START] = [refused(status, detail)];
    const response = await payOnline(TOKEN, "41", fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(status);
    expect(page).toContain(`<p class="errors" role="alert">${detail}</p>`);
    expect(page).toContain("Order #12 placed");
  });

  test("shows an order that was just paid as paid, with no button", async () => {
    answers[START] = [refused(409, "This order was just paid")];
    answers[`GET ${O}`] = [ok(paid)];
    answers[`GET ${PAY}`] = [ok(none)];
    const page = await (await payOnline(TOKEN, "41", fakeFetch)).text();

    expect(page).toContain("This order was just paid");
    expect(page).toContain('<span class="badge paid">Paid</span>');
    expect(page).not.toContain("/pay");
  });

  test.each([
    ["a failure of another kind", refused(500, "The request could not be completed")],
    ["an answer that was cut off, which is read as {}", ok({})],
    ["no answer", new TypeError("fetch failed")],
  ])("says of %s that it is not available right now", async (_what, answer) => {
    answers[START] = [answer];
    const response = await payOnline(TOKEN, "41", fakeFetch);

    expect(response.status).toBe(503);
    expect(await response.text()).toContain('<p class="errors" role="alert">Online payment is not available right now</p>');
  });

  test("is the inactive page for a link that no longer works, and for what is no order", async () => {
    answers[START] = [refused(404)];
    for (const id of ["41", "abc"]) {
      const response = await payOnline(TOKEN, id, fakeFetch);
      expect(response.status).toBe(404);
      expect(await response.text()).toContain("This link is no longer active.");
    }
    expect(asked).toEqual([START]);
  });
});

describe("the page a payer comes back to", () => {
  test("says to open the supplier's link again, and holds no link, no form and no data", async () => {
    const response = paymentReturn();
    const page = await response.text();

    expect(response.status).toBe(200);
    expect(response.headers.get("cache-control")).toBe("no-store");
    expect(response.headers.get("referrer-policy")).toBe("no-referrer");
    expect(page).toContain("To see your order, open the link your supplier sent you.");
    expect(page).not.toMatch(/<a |<form|<script|\/order\//);
  });
});
