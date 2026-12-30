import { beforeEach, describe, expect, test } from "vitest";
import type { CatalogView, OrderView } from "../api-types";
import { ICON_PATH } from "../brand";
import { cancelOrder, placeOrder, showOrder, showPriceList } from "./handlers";

const TOKEN = "AbCdEfGhIjKlMnOpQrStUv";

/** The one unit a product of these tests is sold by, its base. */
const soldBy = (id: number, unit: string, fractional: boolean, price: number) => ({
  unit,
  price,
  sellingUnits: [{ id, unit, fractional, contains: 1, price }],
});

const catalog: CatalogView = {
  businessName: "Nena's Longganisa",
  resellerName: "Aling Rosa",
  deliveryDate: "2026-11-27",
  cutoff: "16:00:00",
  orderingOpen: true,
  opensAt: null,
  closesAt: null,
  products: [
    { id: 1, name: "Longganisa Hamonado", ...soldBy(11, "pack", false, 120), minOrderQuantity: 0, orderedQuantity: 0 },
    { id: 3, name: "Tocino", ...soldBy(13, "kg", true, 320), minOrderQuantity: 0, orderedQuantity: 0 },
  ],
  recentOrders: [],
};

/** The same two products by units the business made: a Gram takes fractions, a Tray does not. */
const ownUnits: CatalogView["products"] = [
  { ...catalog.products[0], ...soldBy(11, "Gram", true, 120) },
  { ...catalog.products[1], ...soldBy(13, "Tray", false, 320) },
];

const order: OrderView = {
  id: 41,
  number: 1,
  resellerId: 7,
  resellerName: "Aling Rosa",
  placedAt: "2026-11-26T02:00:00Z",
  deliveryDate: "2026-11-27",
  status: "placed",
  total: 2800,
  paid: false,
  note: "before 7am",
  confirmedAt: null,
  deliveredAt: null,
  cancelledAt: null,
  paidAt: null,
  events: [],
  lines: [
    { sellingUnitId: 11, productId: 1, productName: "Longganisa Hamonado", unit: "pack", quantity: 10, price: 120, total: 1200 },
    { sellingUnitId: 13, productId: 3, productName: "Tocino", unit: "kg", quantity: 5, price: 320, total: 1600 },
  ],
};

type Route = (init: RequestInit | undefined) => { status: number; body?: unknown };
let routes: Record<string, Route>;
let calls: { key: string; body: unknown }[];

const fakeFetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
  const path = String(input).replace("http://localhost:8080/api", "");
  const key = `${init?.method ?? "GET"} ${path}`;
  calls.push({ key, body: init?.body ? JSON.parse(String(init.body)) : undefined });
  const route = routes[key];
  const { status, body } = route ? route(init) : { status: 404, body: { status: 404, detail: "Not found" } };
  return new Response(body === undefined ? null : JSON.stringify(body), { status });
}) as typeof fetch;

function form(fields: Record<string, string>): FormData {
  const data = new FormData();
  for (const [k, v] of Object.entries(fields)) data.append(k, v);
  return data;
}

const KEY = "0b6f2c1e-8a3d-4f5b-9c7e-1d2e3f4a5b6c";

beforeEach(() => {
  calls = [];
  routes = {
    [`GET /order/${TOKEN}`]: () => ({ status: 200, body: catalog }),
    [`GET /order/${TOKEN}/orders/41`]: () => ({ status: 200, body: order }),
  };
});

describe("price list", () => {
  test("shows business, reseller, delivery date and one quantity field per product", async () => {
    const response = await showPriceList(TOKEN, fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(200);
    expect(response.headers.get("cache-control")).toBe("private, max-age=0");
    expect(response.headers.get("set-cookie")).toBeNull();
    expect(page).toContain("Nena&#39;s Longganisa");
    expect(page).toContain("Ordering as Aling Rosa");
    expect(page).toContain("Delivery on Fri, 27 Nov");
    expect(page).toContain('name="qs11"');
    expect(page).toContain('name="qs13"');
    expect(page).toMatch(/name="idempotencyKey" value="[0-9a-f-]{36}"/);
    expect(page).not.toContain("autocomplete=\"off\"");
  });

  test("a kg product takes decimals and a pack takes whole numbers", async () => {
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).toMatch(/inputmode="numeric"[^>]*step="1"[^>]*id="qs11"/);
    expect(page).toMatch(/inputmode="decimal"[^>]*step="0.001"[^>]*id="qs13"/);
  });

  test("a product of the business's own unit takes decimals when the unit does", async () => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...catalog, products: ownUnits } });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).toMatch(/inputmode="decimal"[^>]*step="0.001"[^>]*id="qs11"/);
    expect(page).toMatch(/inputmode="numeric"[^>]*step="1"[^>]*id="qs13"/);
  });

  test("markup in a unit's name is shown as text", async () => {
    const [ham] = catalog.products;
    routes[`GET /order/${TOKEN}`] = () => ({
      status: 200,
      body: { ...catalog, products: [{ ...ham, ...soldBy(11, "<b>x</b>", false, 120), minOrderQuantity: 2, orderedQuantity: 1 }] },
    });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).not.toContain("<b>x</b>");
    expect(page).toContain("&lt;b&gt;x&lt;/b&gt; · ₱120.00 · minimum 2 &lt;b&gt;x&lt;/b&gt; per delivery date");
    expect(page).toContain("1 &lt;b&gt;x&lt;/b&gt; already ordered");
  });

  test("stays within the page budget: under 50 KB with a 2 KB script and 8 KB of CSS", async () => {
    const many = { ...catalog, products: Array.from({ length: 50 }, (_, i) => ({ id: i + 1, name: `Product ${i + 1} with a longer name`, ...soldBy(1000 + i, "pack", false, 123.45), minOrderQuantity: 0, orderedQuantity: 0 })) };
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...many, recentOrders: Array.from({ length: 10 }, (_, i) => ({ id: i + 1, number: i + 1, deliveryDate: "2026-11-27", total: 2160, status: "placed", placedAt: "2026-11-26T02:00:00Z" })) } });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();
    const { ORDER_PAGE_SCRIPT } = await import("./script");
    const { ORDER_PAGE_CSS } = await import("./styles");

    expect(new TextEncoder().encode(page).length).toBeLessThan(50 * 1024);
    expect(new TextEncoder().encode(ORDER_PAGE_SCRIPT).length).toBeLessThan(2 * 1024);
    expect(new TextEncoder().encode(ORDER_PAGE_CSS).length).toBeLessThan(8 * 1024);
  });

  test("a row with a minimum shows it with its unit, a row without shows nothing", async () => {
    const [ham, tocino] = catalog.products;
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...catalog, products: [ham, { ...tocino, minOrderQuantity: 5 }] } });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).toContain("kg · ₱320.00 · minimum 5 kg per delivery date");
    expect(page).toContain("pack · ₱120.00</span>");
    expect(page.match(/per delivery date/g)).toHaveLength(1);
  });

  test("a minimum with decimals and one on a pack read as the API gives them", async () => {
    const [ham, tocino] = catalog.products;
    routes[`GET /order/${TOKEN}`] = () => ({
      status: 200,
      body: { ...catalog, products: [{ ...ham, minOrderQuantity: 12 }, { ...tocino, minOrderQuantity: 2.5 }] },
    });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).toContain("pack · ₱120.00 · minimum 12 pack per delivery date");
    expect(page).toContain("kg · ₱320.00 · minimum 2.5 kg per delivery date");
  });

  test("what is already ordered for the date shows when above zero and not otherwise", async () => {
    const [ham, tocino] = catalog.products;
    routes[`GET /order/${TOKEN}`] = () => ({
      status: 200,
      body: { ...catalog, products: [ham, { ...tocino, minOrderQuantity: 5, orderedQuantity: 3 }] },
    });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).toContain("3 kg already ordered");
    expect(page.match(/already ordered/g)).toHaveLength(1);

    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...catalog, products: [ham, { ...tocino, minOrderQuantity: 5 }] } });
    expect(await (await showPriceList(TOKEN, fakeFetch)).text()).not.toContain("already ordered");
  });

  // Pins the reading of L2 that the quantity shows for any product, not only one with a minimum.
  test("what is already ordered shows on a row with no minimum too", async () => {
    const [ham, tocino] = catalog.products;
    routes[`GET /order/${TOKEN}`] = () => ({
      status: 200,
      body: { ...catalog, products: [{ ...ham, orderedQuantity: 2 }, { ...tocino, orderedQuantity: 1.5 }] },
    });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).toContain("2 pack already ordered");
    expect(page).toContain("1.5 kg already ordered");
    expect(page).not.toContain("per delivery date");
  });

  test("the quantity boxes still accept zero and a small top-up: no min attribute above zero", async () => {
    const [ham, tocino] = catalog.products;
    routes[`GET /order/${TOKEN}`] = () => ({
      status: 200,
      body: { ...catalog, products: [ham, { ...tocino, minOrderQuantity: 5, orderedQuantity: 5 }] },
    });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).toMatch(/min="0"[^>]*id="qs13"/);
  });

  test("an unknown or blocked token shows only the inactive message with 404", async () => {
    const response = await showPriceList("nope", fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(404);
    expect(page).toContain("This link is no longer active.");
    expect(page).not.toContain("Nena");
  });

  test.each([["the price list", TOKEN], ["the page of an unknown link", "nope"]])("%s has county's tab icon, which cannot tell the order link", async (_, token) => {
    const page = await (await showPriceList(token, fakeFetch)).text();

    const links = [...page.matchAll(/<link\b[^>]*>/g)];
    expect(links.map(([tag]) => tag)).toEqual([`<link rel="icon" href="${ICON_PATH}" type="image/svg+xml">`]);
    // One path of our own origin: no scheme, no host, no token.
    expect(ICON_PATH).toMatch(/^\/[a-z.]+$/);
    const noReferrer = page.indexOf('<meta name="referrer" content="no-referrer">');
    expect(noReferrer).toBeGreaterThan(-1);
    expect(links[0].index).toBeGreaterThan(noReferrer);
  });

  test("an empty price list says to contact the supplier instead of the form", async () => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...catalog, products: [] } });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).toContain("No products available yet. Please contact your supplier.");
    expect(page).not.toContain("Place order");
  });

  test("escapes names from the API", async () => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...catalog, resellerName: "<script>x</script>" } });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).not.toContain("<script>x</script>");
    expect(page).toContain("&lt;script&gt;x&lt;/script&gt;");
  });
});

describe("ordering hours", () => {
  const CLOSED = "Ordering is closed. It opens Tue, 8 Dec at 8:00 AM.";
  // Monday 7 Dec 2026, 8:00 in Manila, is 00:00 in UTC; the next day's opening is Tuesday.
  const closed: CatalogView = { ...catalog, orderingOpen: false, opensAt: "2026-12-08T00:00:00Z", closesAt: null };

  test("while closed the page says when it opens in Manila time and the form is disabled", async () => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: closed });
    const response = await showPriceList(TOKEN, fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(200);
    expect(page).toContain(`<div class="banner closed" role="status">${CLOSED}</div>`);
    expect(page.match(/<input type="number"[^>]*\sdisabled[^>]*>/g)).toHaveLength(2);
    expect(page).toMatch(/<textarea id="note"[^>]*\sdisabled[^>]*>/);
    expect(page).toContain('<button class="primary" type="submit" disabled>Place order</button>');
    // The price list itself is still there.
    expect(page).toContain("Longganisa Hamonado");
    expect(page).toContain("₱320.00");
    expect(page).toContain("Delivery on Fri, 27 Nov");
  });

  test("while open there is no closed banner and nothing is disabled", async () => {
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).not.toContain("Ordering is closed");
    expect(page).not.toContain("banner closed");
    expect(page).not.toMatch(/<(input|textarea|button)[^>]*\sdisabled/);
    expect(page).not.toContain("Order by");
  });

  test("open with hours says when ordering closes today, in Manila time", async () => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...catalog, closesAt: "2026-12-02T09:00:00Z" } });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).toContain("Order by 5:00 PM today.");
    expect(page).not.toContain("Ordering is closed");
    expect(page).not.toMatch(/<(input|textarea|button)[^>]*\sdisabled/);
  });

  test("a placement refused as closed shows the price list closed, with what was typed and 422", async () => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: closed });
    routes[`POST /order/${TOKEN}/orders`] = () => ({
      status: 422,
      body: { status: 422, detail: "Ordering is closed", errors: {} },
    });
    const response = await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "2", qs13: "1.5", note: "before 7am" }), fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(422);
    expect(page).toContain("Ordering is closed. Your order was not placed.");
    expect(page).not.toContain("Please check your order and place it again.");
    expect(page).toContain(CLOSED);
    expect(page).toContain('id="qs11" name="qs11" value="2"');
    expect(page).toContain('id="qs13" name="qs13" value="1.5"');
    expect(page).toContain("before 7am</textarea>");
  });

  test("a placement refused as closed reads the price list once for the page, after the one that gave the units", async () => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: closed });
    routes[`POST /order/${TOKEN}/orders`] = () => ({
      status: 422,
      body: { status: 422, detail: "Ordering is closed", errors: {} },
    });
    await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "2" }), fakeFetch);

    expect(calls.filter((c) => c.key === `GET /order/${TOKEN}`)).toHaveLength(2);
  });

  test("a refusal with no field errors while the price list is open keeps the generic message", async () => {
    routes[`POST /order/${TOKEN}/orders`] = () => ({
      status: 422,
      body: { status: 422, detail: "Invalid input", errors: {} },
    });
    const response = await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "2" }), fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(422);
    expect(page).toContain("Please check your order and place it again.");
    expect(page).not.toContain("Ordering is closed");
  });

  // A web release rolls out before the API is migrated: the previous API sends none of the
  // ordering fields, and that must read as open, never as closed.
  const previousRelease = Object.fromEntries(
    Object.entries(catalog).filter(([key]) => !["orderingOpen", "opensAt", "closesAt"].includes(key)),
  );

  test("a price list from an API that sends no ordering fields is open and nothing is disabled", async () => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: previousRelease });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).not.toContain("Ordering is closed");
    expect(page).not.toContain("banner closed");
    expect(page).not.toMatch(/<(input|textarea|button)[^>]*\sdisabled/);
    expect(page).not.toContain("Order by");
    expect(page).toContain("Longganisa Hamonado");
  });

  test("a refusal with no field errors, from an API that sends no ordering fields, is not read as closed", async () => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: previousRelease });
    routes[`POST /order/${TOKEN}/orders`] = () => ({
      status: 422,
      body: { status: 422, detail: "Invalid input", errors: {} },
    });
    const page = await (await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "2" }), fakeFetch)).text();

    expect(page).toContain("Please check your order and place it again.");
    expect(page).not.toContain("Ordering is closed");
  });

  // Passes when written: a guard for the escaping of the business name on the closed page.
  test("a business name with markup on the closed page is escaped", async () => {
    routes[`GET /order/${TOKEN}`] = () => ({
      status: 200,
      body: { ...closed, businessName: "<img src=x onerror=alert(1)>", resellerName: "<b>Rosa</b>" },
    });
    const page = await (await showPriceList(TOKEN, fakeFetch)).text();

    expect(page).not.toContain("<img");
    expect(page).not.toContain("<b>Rosa</b>");
    expect(page).toContain("&lt;img src=x onerror=alert(1)&gt;");
  });
});

describe("placing an order", () => {
  test("posts the non-zero lines and redirects to the confirmation", async () => {
    routes[`POST /order/${TOKEN}/orders`] = () => ({ status: 201, body: order });
    const response = await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "10", qs13: "5", note: "before 7am" }), fakeFetch);

    expect(response.status).toBe(303);
    expect(response.headers.get("location")).toBe(`/order/${TOKEN}/orders/41`);
    expect(calls.at(-1)?.body).toEqual({
      lines: [
        { sellingUnitId: 11, quantity: 10 },
        { sellingUnitId: 13, quantity: 5 },
      ],
      note: "before 7am",
      idempotencyKey: KEY,
    });
  });

  test("sends a fractional quantity for a kg product", async () => {
    routes[`POST /order/${TOKEN}/orders`] = () => ({ status: 201, body: order });
    const response = await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "10", qs13: "1.5" }), fakeFetch);

    expect(response.status).toBe(303);
    expect(calls.at(-1)?.body).toEqual({
      lines: [
        { sellingUnitId: 11, quantity: 10 },
        { sellingUnitId: 13, quantity: 1.5 },
      ],
      idempotencyKey: KEY,
    });
  });

  test("sends a fraction of the business's own unit when the unit takes one, and marks it when it does not", async () => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...catalog, products: ownUnits } });
    routes[`POST /order/${TOKEN}/orders`] = () => ({ status: 201, body: order });
    const taken = await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "0.5", qs13: "2" }), fakeFetch);

    expect(taken.status).toBe(303);
    expect(calls.at(-1)?.body).toMatchObject({
      lines: [
        { sellingUnitId: 11, quantity: 0.5 },
        { sellingUnitId: 13, quantity: 2 },
      ],
    });
    const refused = await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "0.5", qs13: "2.5" }), fakeFetch);
    expect(refused.status).toBe(422);
    expect(await refused.text()).toContain('<a href="#qs13">Tocino, Tray: Enter a whole number from 0 to 9999.</a>');
  });

  test("a kg quantity with four decimals marks its row and is not sent", async () => {
    const response = await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "1", qs13: "1.2345" }), fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(422);
    expect(page).toContain('<a href="#qs13">Tocino, kg: Enter a number from 0 to 9999, with up to 3 decimals.</a>');
    expect(page).toContain('class="row bad" for="qs13"');
    expect(page).toContain('value="1.2345"');
    expect(calls.some((c) => c.key.startsWith("POST"))).toBe(false);
  });

  /** Guard: passes before the change too, because the typed value was already escaped. */
  test("markup typed as a quantity comes back escaped", async () => {
    const page = await (await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs13: '"><script>alert(1)</script>' }), fakeFetch)).text();

    expect(page).not.toContain("<script>alert(1)");
    expect(page).toContain("&lt;script&gt;alert(1)&lt;/script&gt;");
  });

  test("a replayed submission (200) lands on the same confirmation", async () => {
    routes[`POST /order/${TOKEN}/orders`] = () => ({ status: 200, body: order });
    const response = await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "10", qs13: "5" }), fakeFetch);

    expect(response.headers.get("location")).toBe(`/order/${TOKEN}/orders/41`);
  });

  test("all zero re-renders with the error and keeps the note", async () => {
    const response = await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "0", qs13: "0", note: "hello" }), fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(422);
    expect(page).toContain("Add at least one product.");
    expect(page).toContain(">hello</textarea>");
    expect(calls.some((c) => c.key.startsWith("POST"))).toBe(false);
  });

  test("a bad quantity marks its row and keeps what was typed", async () => {
    const page = await (await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "2.5", qs13: "4" }), fakeFetch)).text();

    expect(page).toContain('<a href="#qs11">Longganisa Hamonado, pack: Enter a whole number from 0 to 9999.</a>');
    expect(page).toContain('class="row bad" for="qs11"');
    expect(page).toContain('value="2.5"');
    expect(page).toContain('id="qs13" name="qs13" value="4"');
  });

  test("a product deactivated since render re-renders with its name and keeps quantities", async () => {
    routes[`POST /order/${TOKEN}/orders`] = () => ({
      status: 422,
      body: { status: 422, detail: "Check the submitted fields", errors: { "lines[1].sellingUnitId": "Tocino is no longer available" } },
    });
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...catalog, products: [catalog.products[0]] } });
    const page = await (await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "10", qs13: "5" }), fakeFetch)).text();

    expect(page).toContain("<p>Tocino is no longer available.</p>");
    expect(page).not.toContain("Check the submitted fields");
    expect(page).toContain('id="qs11" name="qs11" value="10"');
  });

  test("a field error on a row still listed links to that row", async () => {
    routes[`POST /order/${TOKEN}/orders`] = () => ({
      status: 422,
      body: { status: 422, detail: "Check the submitted fields", errors: { "lines[0].quantity": "must be less than or equal to 9999" } },
    });
    const page = await (await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "10" }), fakeFetch)).text();

    expect(page).toContain('<a href="#qs11">must be less than or equal to 9999.</a>');
    expect(page).toContain('class="row bad" for="qs11"');
  });

  // Passes when written: a guard for the escaping of names that now reach the page in a refusal.
  test("a minimum refusal naming a product with markup is escaped, linked to its row, with the quantities kept", async () => {
    const name = "<img src=x onerror=alert(1)>";
    const [ham, tocino] = catalog.products;
    const listed = { ...catalog, products: [ham, { ...tocino, name, minOrderQuantity: 5 }] };
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: listed });
    routes[`POST /order/${TOKEN}/orders`] = () => ({
      status: 422,
      body: {
        status: 422,
        detail: "Check the submitted fields",
        errors: { "lines[1].quantity": `${name} has a minimum of 5 kg per delivery date; this order brings you to 3 kg for 2026-11-27` },
      },
    });
    const response = await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "2", qs13: "3" }), fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(422);
    expect(page).not.toContain("<img");
    expect(page).toContain(
      '<a href="#qs13">&lt;img src=x onerror=alert(1)&gt; has a minimum of 5 kg per delivery date; this order brings you to 3 kg for 2026-11-27.</a>',
    );
    expect(page).toContain('class="row bad" for="qs13"');
    expect(page).toContain('id="qs11" name="qs11" value="2"');
    expect(page).toContain('id="qs13" name="qs13" value="3"');
  });

  // Plan PI11, O1 and O3. Passes when written: a refusal for stock takes the way a minimum's does.
  test("a refusal for stock is escaped, on each of its rows in their order, with the quantities kept", async () => {
    const name = "Tocino <img src=x onerror=alert(1)>";
    routes[`POST /order/${TOKEN}/orders`] = () => ({
      status: 422,
      body: {
        status: 422,
        detail: "Check the submitted fields",
        errors: { "lines[1].quantity": `Only 2.5 kg of ${name} left`, "lines[0].quantity": "Longganisa Hamonado is out of stock" },
      },
    });
    const response = await placeOrder(TOKEN, form({ idempotencyKey: KEY, qs11: "2", qs13: "3" }), fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(422);
    expect(page).toContain(
      '<p><a href="#qs11">Longganisa Hamonado is out of stock.</a></p><p><a href="#qs13">Only 2.5 kg of Tocino &lt;img src=x onerror=alert(1)&gt; left.</a></p>',
    );
    expect(page).not.toContain("<img");
    expect(page).toContain('class="row bad" for="qs11"');
    expect(page).toContain('class="row bad" for="qs13"');
    expect(page).toContain('id="qs11" name="qs11" value="2"');
    expect(page).toContain('id="qs13" name="qs13" value="3"');
  });

  test("a token blocked between render and submit shows the inactive page", async () => {
    const response = await placeOrder("blocked", form({ idempotencyKey: KEY, qs11: "1" }), fakeFetch);

    expect(response.status).toBe(404);
    expect(await response.text()).toContain("This link is no longer active.");
  });
});

// Plan PI9, W10 and plan PI10, WS1. Selling unit 3 is Longganisa's Pack while product 3 is Tocino, so
// a number read as the wrong kind of id orders the wrong thing.
const sold: CatalogView = {
  ...catalog,
  products: [
    {
      id: 1, name: "Longganisa", unit: "Pack", fractional: false, minOrderQuantity: 20, orderedQuantity: 5,
      sellingUnits: [
        { id: 3, unit: "Pack", fractional: false, contains: 1, price: 110 },
        { id: 7, unit: "Case", fractional: false, contains: 24, price: 2400 },
      ],
    },
    {
      id: 3, name: "Tocino", unit: "Kilo", fractional: true, minOrderQuantity: 0, orderedQuantity: 0,
      sellingUnits: [{ id: 5, unit: "Kilo", fractional: true, contains: 1, price: 320 }],
    },
  ],
};

describe("ordering by a selling unit", () => {
  const place = async (fields: Record<string, string>) => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: sold });
    routes[`POST /order/${TOKEN}/orders`] = () => ({ status: 201, body: order });
    const response = await placeOrder(TOKEN, form({ idempotencyKey: KEY, ...fields }), fakeFetch);
    const sent = calls.find((c) => c.key.startsWith("POST"))?.body as { lines: unknown } | undefined;
    return { response, lines: sent?.lines };
  };

  test("a quantity under qs7 is sent as selling unit 7, beside the product's other unit", async () => {
    const { response, lines } = await place({ qs3: "2", qs7: "1", qs5: "1.5" });

    expect(response.status).toBe(303);
    expect(lines).toEqual([
      { sellingUnitId: 3, quantity: 2 },
      { sellingUnitId: 7, quantity: 1 },
      { sellingUnitId: 5, quantity: 1.5 },
    ]);
  });

  test("a form from before selling units places nothing and comes back as the price list is now", async () => {
    const { response, lines } = await place({ q3: "5" });

    expect(response.status).toBe(422);
    expect(lines).toBeUndefined();
    const page = await response.text();
    expect(page).toContain("<p>Add at least one product.</p>");
    // Neither product 3, Tocino, nor selling unit 3, Longganisa's Pack, takes the 5.
    for (const row of ["qs3", "qs7", "qs5"]) expect(page).toContain(`name="${row}" value="0"`);
    expect(page).not.toContain('name="q3"');
  });
});

// Plan PI9, W11.
describe("the price list of a product sold by more than one unit", () => {
  const [longganisa, tocino] = sold.products;
  const [pack, kase] = longganisa.sellingUnits!;
  const list = async (products: CatalogView["products"]) => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...sold, products } });
    return (await showPriceList(TOKEN, fakeFetch)).text();
  };

  test("has the product once and a row for each unit, with what it holds, its price and its label", async () => {
    const page = await list([longganisa]);

    expect(page.match(/<b>Longganisa<\/b>/g)).toHaveLength(1);
    expect(page.match(/<label class="row/g)).toHaveLength(2);
    expect(page).toContain("Pack · ₱110.00");
    expect(page).toContain("Case of 24 Pack · ₱2,400.00");
    expect(page).toMatch(/id="qs3" name="qs3" value="0" data-price="110" aria-label="Quantity of Longganisa, Pack"/);
    expect(page).toMatch(/id="qs7" name="qs7" value="0" data-price="2400" aria-label="Quantity of Longganisa, Case"/);
    expect(page).not.toContain('name="q1"');
  });

  test("says the minimum and what is already ordered once, in the base unit", async () => {
    const page = await list([longganisa]);

    expect(page.match(/20 Pack per delivery date/g)).toHaveLength(1);
    expect(page.match(/5 Pack already ordered/g)).toHaveLength(1);
  });

  test("a product sold only by its base unit keeps its one row, under its name", async () => {
    const page = await list([{ ...tocino, minOrderQuantity: 2 }]);

    expect(page.match(/<label class="row/g)).toHaveLength(1);
    expect(page).toContain("<b>Tocino</b>");
    expect(page).toContain("Kilo · ₱320.00 · minimum 2 Kilo per delivery date");
    expect(page).toMatch(/inputmode="decimal"[^>]*step="0.001"[^>]*id="qs5"/);
    expect(page).toContain('aria-label="Quantity of Tocino, Kilo"');
  });

  test("a product sold by the case only says what the case holds", async () => {
    const page = await list([{ ...longganisa, sellingUnits: [kase] }]);

    expect(page.match(/<label class="row/g)).toHaveLength(1);
    expect(page).toContain("Case of 24 Pack · ₱2,400.00");
    expect(page).toContain("20 Pack per delivery date");
    expect(page).not.toContain('name="qs3"');
  });

  test("markup in a unit's or a product's name is shown as text, in the label too", async () => {
    const page = await list([{ ...longganisa, name: "<i>Ham</i>", unit: "<b>x</b>", sellingUnits: [pack, { ...kase, unit: '"><img src=x>' }] }]);

    expect(page).not.toMatch(/<i>Ham|<b>x<\/b>|<img/);
    expect(page).toContain("&quot;&gt;&lt;img src=x&gt; of 24 &lt;b&gt;x&lt;/b&gt;");
    expect(page).toContain('aria-label="Quantity of &lt;i&gt;Ham&lt;/i&gt;, &quot;&gt;&lt;img src=x&gt;"');
  });

  test("50 products sold by two units each stay within the page budget", async () => {
    const products = Array.from({ length: 50 }, (_, i) => ({
      ...longganisa,
      id: i + 1,
      name: `Product ${i + 1} with a longer name`,
      sellingUnits: [{ ...pack, id: 1000 + i }, { ...kase, id: 2000 + i }],
    }));

    expect(new TextEncoder().encode(await list(products)).length).toBeLessThan(50 * 1024);
  });

  test("50 products of two labelled variants each stay within the page budget", async () => {
    const products = Array.from({ length: 50 }, (_, i) => ({
      ...longganisa,
      id: i + 1,
      name: `Product ${i + 1} with a longer name`,
      sellingUnits: [{ ...pack, id: 1000 + i, variantId: 1000 + i, variantLabel: "Hamonado 250 g" }, { ...pack, id: 2000 + i, variantId: 2000 + i, variantLabel: "Hamonado 500 g" }],
    }));
    const page = await list(products);

    expect(page.match(/Hamonado 500 g · Pack/g)).toHaveLength(50);
    expect(new TextEncoder().encode(page).length).toBeLessThan(50 * 1024);
  });
});

describe("a refusal on a row of a selling unit", () => {
  const refused = async (fields: Record<string, string>, errors?: Record<string, string>, products = sold.products) => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...sold, products } });
    routes[`POST /order/${TOKEN}/orders`] = () => ({ status: 422, body: { status: 422, detail: "Check the submitted fields", errors } });
    const response = await placeOrder(TOKEN, form({ idempotencyKey: KEY, ...fields }), fakeFetch);
    expect(response.status).toBe(422);
    return response.text();
  };

  test("names the unit, links to its row and marks only that one, with what was typed kept", async () => {
    const page = await refused({ qs3: "2", qs7: "1.5" });

    expect(page).toContain('<a href="#qs7">Longganisa, Case: Enter a whole number from 0 to 9999.</a>');
    expect(page).toContain('class="row bad" for="qs7"');
    expect(page.match(/class="row bad"/g)).toHaveLength(1);
    expect(page).toContain('name="qs3" value="2"');
    expect(page).toContain('name="qs7" value="1.5"');
  });

  test("ties the API's message to the row of the line it is about", async () => {
    const page = await refused({ qs3: "0", qs5: "1", qs7: "1" }, { "lines[1].quantity": "Longganisa has a minimum of 48 Pack" });

    expect(page).toContain('<a href="#qs7">Longganisa has a minimum of 48 Pack.</a>');
    expect(page).toContain('class="row bad" for="qs7"');
  });

  test("a unit retired since the page was drawn has its message and no link", async () => {
    const [longganisa] = sold.products;
    const page = await refused(
      { qs7: "1" },
      { "lines[0].sellingUnitId": "Longganisa by the Case is no longer available" },
      [{ ...longganisa, sellingUnits: longganisa.sellingUnits!.slice(0, 1) }],
    );

    expect(page).toContain("<p>Longganisa by the Case is no longer available.</p>");
  });
});

// Plan PI10, W3.
describe("ordering several variants of a product", () => {
  const small = { id: 18, variantId: 2, variantLabel: "250 g", unit: "Pack", fractional: false, contains: 1, price: 60 };
  const large = { id: 28, variantId: 4, variantLabel: "500 g", unit: "Pack", fractional: false, contains: 1, price: 120 };
  const [longganisa, tocino] = sold.products;
  const listed = [{ ...longganisa, sellingUnits: [small, large] }, tocino];
  const place = async (fields: Record<string, string>, answer: ReturnType<Route>, products = listed) => {
    routes[`GET /order/${TOKEN}`] = () => ({ status: 200, body: { ...sold, products } });
    routes[`POST /order/${TOKEN}/orders`] = () => answer;
    return placeOrder(TOKEN, form({ idempotencyKey: KEY, ...fields }), fakeFetch);
  };
  const refused = (errors: Record<string, string>) => ({ status: 422, body: { status: 422, detail: "Check the submitted fields", errors } });

  test("sends a line for each row with a quantity", async () => {
    const response = await place({ qs18: "12", qs28: "7", qs5: "0" }, { status: 201, body: order });

    expect(response.status).toBe(303);
    expect(calls.at(-1)?.body).toMatchObject({
      lines: [
        { sellingUnitId: 18, quantity: 12 },
        { sellingUnitId: 28, quantity: 7 },
      ],
    });
  });

  test("a refusal on the second line links to the second variant's row and marks it alone", async () => {
    const page = await (await place({ qs18: "1", qs28: "2" }, refused({ "lines[1].quantity": "must be less than or equal to 9999" }))).text();

    expect(page).toContain('<a href="#qs28">must be less than or equal to 9999.</a>');
    expect(page).toMatch(/<fieldset>[^]*class="row bad" for="qs28"[^]*<\/fieldset>/);
    expect(page.match(/class="row bad"/g)).toHaveLength(1);
  });

  test("a quantity that does not read names the variant", async () => {
    const page = await (await place({ qs28: "1.5" }, { status: 201, body: order })).text();

    expect(page).toContain('<a href="#qs28">Longganisa · 500 g, Pack: Enter a whole number from 0 to 9999.</a>');
  });

  test("a minimum the variants are short of together marks the row of each", async () => {
    const short = "Longganisa has a minimum of 20 Pack per delivery date; this order brings you to 19 Pack for 2026-11-27";
    const page = await (await place({ qs18: "12", qs28: "7" }, refused({ "lines[0].quantity": short, "lines[1].quantity": short }))).text();

    for (const row of ["qs18", "qs28"]) {
      expect(page).toContain(`<a href="#${row}">${short}.</a>`);
      expect(page).toContain(`class="row bad" for="${row}"`);
    }
    expect(page).toContain('name="qs18" value="12"');
    expect(page).toContain('name="qs28" value="7"');
  });

  test("a variant retired since the page was drawn has its message and no link", async () => {
    const gone = refused({ "lines[1].sellingUnitId": "Longganisa 500 g is no longer available" });
    // The page reads the price list again after the refusal; by then the variant is off it.
    const page = await (await place({ qs18: "1", qs28: "2" }, gone, [{ ...longganisa, sellingUnits: [small] }, tocino])).text();

    expect(page).toContain("<p>Longganisa 500 g is no longer available.</p>");
    expect(page).toContain("<b>Longganisa · 250 g</b>");
    expect(page).toContain('name="qs18" value="1"');
  });
});

describe("confirmation and cancel", () => {
  test("confirmation shows number, lines, total, note and cancel while placed", async () => {
    const page = await (await showOrder(TOKEN, "41", fakeFetch)).text();

    expect(page).toContain("Order #1 placed");
    expect(page).toContain("₱2,800.00");
    expect(page).toContain("before 7am");
    expect(page).toContain("You can cancel it until then.");
    expect(page).toContain(`action="/order/${TOKEN}/orders/41/cancel"`);
  });

  // Plan PI10, W4.
  test("confirmation names the variant of each line, with markup in a label as text", async () => {
    const [ham, tocino] = order.lines;
    const lines = [{ ...ham, variantLabel: "500 g" }, { ...ham, sellingUnitId: 12, variantLabel: "<img src=x>" }, { ...tocino, variantLabel: "" }];
    routes[`GET /order/${TOKEN}/orders/41`] = () => ({ status: 200, body: { ...order, lines } });
    const page = await (await showOrder(TOKEN, "41", fakeFetch)).text();

    expect(page).toContain("<td>Longganisa Hamonado · 500 g</td>");
    expect(page).toContain("<td>Longganisa Hamonado · &lt;img src=x&gt;</td>");
    expect(page).toContain("<td>Tocino</td>");
    expect(page).not.toContain("<img");
  });

  test("a unit with markup on a confirmation is shown as text", async () => {
    const [ham] = order.lines;
    routes[`GET /order/${TOKEN}/orders/41`] = () => ({ status: 200, body: { ...order, lines: [{ ...ham, unit: "</span><img src=x>" }] } });
    const page = await (await showOrder(TOKEN, "41", fakeFetch)).text();

    expect(page).toContain('10 <span class="unit">&lt;/span&gt;&lt;img src=x&gt;</span> × ₱120.00');
    expect(page).not.toContain("<img");
  });

  test("a confirmed order has no cancel", async () => {
    routes[`GET /order/${TOKEN}/orders/41`] = () => ({ status: 200, body: { ...order, status: "confirmed" } });
    const page = await (await showOrder(TOKEN, "41", fakeFetch)).text();

    expect(page).not.toContain("/cancel");
    expect(page).toContain("Confirmed");
  });

  test("a non-numeric order id is a 404", async () => {
    expect((await showOrder(TOKEN, "abc", fakeFetch)).status).toBe(404);
  });

  test("cancel without the script asks on a page first", async () => {
    const response = await cancelOrder(TOKEN, "41", form({ back: "order" }), fakeFetch);
    const page = await response.text();

    expect(response.status).toBe(200);
    expect(page).toContain("Cancel order #1?");
    expect(page).toContain('name="confirmed" value="yes"');
    expect(calls.some((c) => c.key.startsWith("POST"))).toBe(false);
  });

  test("confirmed cancel posts and goes back where it came from", async () => {
    routes[`POST /order/${TOKEN}/orders/41/cancel`] = () => ({ status: 200, body: { ...order, status: "cancelled" } });

    const fromList = await cancelOrder(TOKEN, "41", form({ back: "list", confirmed: "yes" }), fakeFetch);
    expect(fromList.headers.get("location")).toBe(`/order/${TOKEN}`);

    const fromOrder = await cancelOrder(TOKEN, "41", form({ back: "order", confirmed: "yes" }), fakeFetch);
    expect(fromOrder.headers.get("location")).toBe(`/order/${TOKEN}/orders/41`);
  });

  test("cancelling an order the supplier confirmed says so", async () => {
    routes[`POST /order/${TOKEN}/orders/41/cancel`] = () => ({ status: 409, body: { status: 409, detail: "Order is now confirmed" } });
    routes[`GET /order/${TOKEN}/orders/41`] = () => ({ status: 200, body: { ...order, status: "confirmed" } });
    const response = await cancelOrder(TOKEN, "41", form({ back: "order", confirmed: "yes" }), fakeFetch);

    expect(response.status).toBe(409);
    expect(await response.text()).toContain("Order #1 is confirmed. Contact your supplier to change it.");
  });
});
