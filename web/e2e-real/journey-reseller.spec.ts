// The reseller's whole journey from the link she was sent: price list, an empty order, an order,
// a cancelled one, a cancel that comes too late, a quote she accepts, a short delivery she reports
// and sees answered, and the two ways the link can refuse. Every page has JavaScript off, as any
// phone's browser might. The owner's side is set up through the API: these screens are hers, and
// they land in web/journey-screens/reseller/.
import { expect, test, type Page } from "@playwright/test";
import { createJourney } from "./journey";
import { ownerApi, resellerPage } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "journey-reseller-owner";
const BUSINESS = "Nena's Longganisa";
const journey = createJourney("reseller");

let page: Page;
let link = "";
let otherLink = "";
let resellerId = 0;
let tocinoId = 0;
let firstOrderUrl = "";

/** The numeric id at the end of an order page's address, as the owner API knows the order. */
const idOf = (url: string) => url.split("/").pop()!;

/** Today in Manila plus some days, as `YYYY-MM-DD`: the last day a quote can be accepted. */
function manilaDayAfter(days: number): string {
  const at = new Date(Date.now() + days * 86_400_000);
  return new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Manila" }).format(at);
}

test("set-up: the owner's business, products and two resellers (no pictures)", async () => {
  const all = [1, 2, 3, 4, 5, 6, 7];
  expect((await ownerApi(OWNER, "/tenants", { method: "POST", body: { name: BUSINESS, cutoff: "16:00", deliveryDays: all } })).status).toBe(201);
  const hamonado = await ownerApi(OWNER, "/products", { method: "POST", body: { name: "Longganisa Hamonado", unit: "pack", price: 120 } });
  const tocino = await ownerApi(OWNER, "/products", { method: "POST", body: { name: "Tocino", unit: "kg", price: 320 } });
  tocinoId = tocino.body.id;
  const rosa = await ownerApi(OWNER, "/resellers", { method: "POST", body: { name: "Aling Rosa", mobile: "0917 123 4567" } });
  const bert = await ownerApi(OWNER, "/resellers", { method: "POST", body: { name: "Ka Bert", mobile: "0917 000 1111" } });
  expect([hamonado.status, tocino.status, rosa.status, bert.status]).toEqual([201, 201, 201, 201]);
  resellerId = rosa.body.id;
  link = rosa.body.orderLink;
  otherLink = bert.body.orderLink;
});

test("J2.1 opens the link", async ({ browser }) => {
  page = await resellerPage(browser);
  await journey.step("The price list opens from her link", page, async () => {
    await page.goto(link);
    await expect(page.getByRole("heading", { name: BUSINESS })).toBeVisible();
    await expect(page.getByText("Ordering as Aling Rosa")).toBeVisible();
    await expect(page.getByText(/^Delivery on \w{3}, \d{1,2} \w{3}$/)).toBeVisible();
    await expect(page.getByText("Your recent orders")).toHaveCount(0);
    expect(await page.context().cookies()).toEqual([]);
  });
});

test("J2.2 sends an empty order", async () => {
  await journey.step("An empty order asks for at least one product", page, async () => {
    await page.getByRole("button", { name: "Place order" }).click();
    await expect(page.getByRole("alert")).toHaveText("Add at least one product.");
  });
});

test("J2.3 places an order", async () => {
  await journey.step("Quantities typed in", page, async () => {
    await page.getByLabel("Quantity of Longganisa Hamonado").fill("10");
    await page.getByLabel("Quantity of Tocino").fill("2");
    await page.getByLabel("Note for your supplier (optional)").fill("before 7am");
  });

  await journey.step("Order 1 placed with its total", page, async () => {
    await page.getByRole("button", { name: "Place order" }).click();
    await expect(page.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
    await expect(page.getByRole("cell", { name: "₱1,840.00" }).last()).toBeVisible();
    await expect(page.getByText("before 7am")).toBeVisible();
    firstOrderUrl = page.url();
  });

  await journey.step("Back on the price list, order 1 is under recent orders", page, async () => {
    await page.getByRole("link", { name: "Back to price list" }).click();
    await expect(page.getByText("Your recent orders")).toBeVisible();
    await expect(page.getByRole("link", { name: /^#1 · / })).toBeVisible();
  });
});

test("J2.4 changes her mind", async () => {
  await journey.step("Order 2 placed", page, async () => {
    await page.getByLabel("Quantity of Longganisa Hamonado").fill("3");
    await page.getByRole("button", { name: "Place order" }).click();
    await expect(page.getByRole("heading", { name: "Order #2 placed" })).toBeVisible();
    await expect(page.getByText("You can cancel it until then.")).toBeVisible();
  });

  await journey.step("The cancel question", page, async () => {
    await page.getByRole("button", { name: "Cancel order" }).click();
    await expect(page.getByRole("heading", { name: "Cancel order #2?" })).toBeVisible();
  });

  await journey.step("Order 2 cancelled", page, async () => {
    await page.getByRole("button", { name: "Cancel order" }).click();
    await expect(page.getByRole("heading", { name: "Order #2 cancelled" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Cancel order" })).toHaveCount(0);
  });
});

test("J2.5 is too late to cancel", async () => {
  await journey.step("Order 3 placed", page, async () => {
    await page.getByRole("link", { name: "Back to price list" }).click();
    await page.getByLabel("Quantity of Longganisa Hamonado").fill("4");
    await page.getByRole("button", { name: "Place order" }).click();
    await expect(page.getByRole("heading", { name: "Order #3 placed" })).toBeVisible();
  });

  await journey.step("The supplier confirms while her page is still open, and she asks to cancel", page, async () => {
    const confirmed = await ownerApi(OWNER, `/orders/${idOf(page.url())}/confirm`, { method: "POST" });
    expect(confirmed.status).toBe(200);
    await page.getByRole("button", { name: "Cancel order" }).click();
    await expect(page.getByRole("heading", { name: "Cancel order #3?" })).toBeVisible();
  });

  await journey.step("The cancel is refused: contact your supplier", page, async () => {
    await page.getByRole("button", { name: "Cancel order" }).click();
    await expect(page.getByRole("alert")).toHaveText("Order #3 is confirmed. Contact your supplier to change it.");
  });
});

test("J2.6 accepts a quote", async () => {
  const quote = await ownerApi(OWNER, "/quotes", {
    method: "POST",
    body: { resellerId, lines: [{ productId: tocinoId, quantity: 1 }], note: "Holiday price", expiresOn: manilaDayAfter(7) },
  });
  expect(quote.status).toBe(201);
  expect((await ownerApi(OWNER, `/quotes/${quote.body.id}/send`, { method: "POST" })).status).toBe(200);

  await journey.step("The price list offers the quote", page, async () => {
    await page.goto(link);
    await expect(page.getByText("Quotes for you")).toBeVisible();
    await expect(page.getByRole("link", { name: /^#Q1 · ₱320\.00 · accept by / })).toBeVisible();
  });

  await journey.step("The quote page", page, async () => {
    await page.getByRole("link", { name: /^#Q1 · / }).click();
    await expect(page.getByRole("heading", { name: "Quote #Q1" })).toBeVisible();
    await expect(page.getByText("Holiday price")).toBeVisible();
    await expect(page.getByRole("button", { name: "Accept and place order" })).toBeVisible();
  });

  await journey.step("Accepting places order 4", page, async () => {
    await page.getByRole("button", { name: "Accept and place order" }).click();
    await expect(page.getByRole("heading", { name: "Order #4 placed" })).toBeVisible();
    await expect(page.getByRole("cell", { name: "₱320.00" }).last()).toBeVisible();
  });

  await journey.step("The accepted quote is no longer offered", page, async () => {
    await page.goto(link);
    await expect(page.getByText("Quotes for you")).toHaveCount(0);
    await expect(page.getByRole("link", { name: /^#4 · / })).toBeVisible();
  });
});

test("J2.7 reports a short delivery and sees it answered", async () => {
  const orderId = idOf(firstOrderUrl);
  expect((await ownerApi(OWNER, `/orders/${orderId}/confirm`, { method: "POST" })).status).toBe(200);
  expect((await ownerApi(OWNER, `/orders/${orderId}/deliver`, { method: "POST", body: { paid: false } })).status).toBe(200);

  await journey.step("Order 1 delivered, with a way to report a problem", page, async () => {
    await page.goto(firstOrderUrl);
    await expect(page.getByRole("link", { name: "Report a problem with this delivery" })).toBeVisible();
  });

  await journey.step("The report form: 8 of 10 packs received", page, async () => {
    await page.getByRole("link", { name: "Report a problem with this delivery" }).click();
    await page.getByLabel("Received quantity of Longganisa Hamonado").fill("8");
    await page.getByLabel("Note for your supplier (optional)").fill("2 packs were crushed");
  });

  await journey.step("The report is open, waiting for her supplier", page, async () => {
    await page.getByRole("button", { name: "Send report" }).click();
    await expect(page.getByRole("heading", { name: "Delivery report for order #1" })).toBeVisible();
    await expect(page.getByText("Open", { exact: true })).toBeVisible();
    await expect(page.getByText("Waiting for your supplier")).toBeVisible();
    await expect(page.getByRole("cell", { name: "8 of 10 pack" })).toBeVisible();
  });

  expect((await ownerApi(OWNER, `/orders/${orderId}/discrepancy/approve`, { method: "POST", body: { note: "Sorry about that" } })).status).toBe(200);

  await journey.step("The supplier approved the report", page, async () => {
    await page.reload();
    await expect(page.getByText("Approved", { exact: true })).toBeVisible();
    await expect(page.getByText("Your supplier approved this")).toBeVisible();
    await expect(page.getByText("Sorry about that")).toBeVisible();
  });
});

test("J2.8 cannot see another reseller's order", async () => {
  const other = await resellerPage(page.context().browser()!);
  await journey.step("Another reseller's link cannot open order 1", other, async () => {
    const response = await other.goto(`${otherLink}/orders/${idOf(firstOrderUrl)}`);
    expect(response?.status()).toBe(404);
    await expect(other.getByText("This link is no longer active.")).toBeVisible();
    await expect(other.getByText("Aling Rosa")).toHaveCount(0);
  });
  await other.context().close();
});

test("J2.9 is blocked", async () => {
  expect((await ownerApi(OWNER, `/resellers/${resellerId}/block`, { method: "POST" })).status).toBe(200);

  await journey.step("Blocked, her link answers like one that never existed", page, async () => {
    const response = await page.goto(link);
    expect(response?.status()).toBe(404);
    await expect(page.getByText("This link is no longer active.")).toBeVisible();
    await expect(page.getByText(BUSINESS)).toHaveCount(0);
    await expect(page.getByText("Longganisa Hamonado")).toHaveCount(0);
  });

  journey.expectScreens();
});
