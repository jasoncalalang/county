// The demo script of functional spec section 10, against e2e/fake-api.mjs. The Google step is
// replaced by a minted Auth.js session cookie; everything after sign-in is the real web app.
import { randomUUID } from "node:crypto";
import { readFile } from "node:fs/promises";
import { expect, test, type APIRequestContext, type Browser, type Locator, type Page, type Response } from "@playwright/test";
import { encode } from "next-auth/jwt";
import { contrast } from "../lib/contrast.fixtures";
import { E2E_AUTH_SECRET } from "../playwright.config";
import { expectCountyIcons } from "./icons";

test.skip(Boolean(process.env.E2E_BASE_URL), "needs the fake API");
test.describe.configure({ mode: "serial" });

const API = "http://127.0.0.1:3199/api";
const shots = process.env.E2E_SCREENSHOTS;

async function signedIn(browser: Browser, baseURL: string, width = 1280): Promise<Page> {
  const salt = "authjs.session-token";
  const value = await encode({
    salt,
    secret: E2E_AUTH_SECRET,
    token: { sub: "e2e", name: "E2E", idToken: "e2e-id-token", expiresAt: Math.floor(Date.now() / 1000) + 3600 },
  });
  const context = await browser.newContext({ viewport: { width, height: 900 } });
  await context.addCookies([{ name: salt, value, url: baseURL, httpOnly: true, sameSite: "Lax" }]);
  return context.newPage();
}

async function shot(page: Page, name: string) {
  if (shots) await page.screenshot({ path: `${shots}/${name}.png`, fullPage: true });
}

const deliverDialog = (page: Page, number: number) => page.getByRole("dialog", { name: `Deliver order #${number}?` });
const paymentDialog = (page: Page, number: number) => page.getByRole("dialog", { name: `Record payment for order #${number}` });

let link = "";

test.beforeAll(async ({ request }) => {
  await request.post(`${API}/__reset`);
});

// A page that is left open keeps its renderer and polls every 30 seconds: hundreds of them take all the memory
// there is, and then a later test waits longer than it may.
test.afterEach(async ({ browser }) => {
  await Promise.all(browser.contexts().map((context) => context.close()));
});

test("signed out, the dashboard sends you to sign in", async ({ page }) => {
  await page.goto("/orders");
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole("button", { name: "Continue with Google" })).toBeVisible();
  await shot(page, "01-sign-in");
});

test("1-3: set up the business, add products and a reseller", async ({ browser, baseURL }) => {
  const page = await signedIn(browser, baseURL!);
  await page.goto("/");
  await expect(page).toHaveURL(/\/setup$/);
  await expect(page.getByRole("heading", { name: "Set up your business" })).toBeVisible();
  await shot(page, "02-setup");
  await page.getByLabel("Business name").fill("Nena's Longganisa");
  await page.getByRole("button", { name: "Create business" }).click();
  await expect(page).toHaveURL(/\/orders/);
  await expect(page.getByRole("heading", { name: "No orders yet" })).toBeVisible();

  await page.getByRole("link", { name: "Products" }).click();
  await expect(page.getByRole("heading", { name: "No products yet" })).toBeVisible();
  for (const [name, unit, price] of [
    ["Longganisa Hamonado", "pack", "120"],
    ["Longganisa Recado", "pack", "110"],
    ["Tocino", "kg", "320"],
  ]) {
    await page.getByRole("button", { name: "Add product" }).first().click();
    const dialog = page.getByRole("dialog", { name: "Add product" });
    await dialog.getByLabel("Name").fill(name);
    await dialog.getByLabel("Unit").selectOption(unit);
    await dialog.getByLabel("Price").fill(price);
    await dialog.getByRole("button", { name: "Add", exact: true }).click();
    await expect(page.getByRole("cell", { name })).toBeVisible();
  }
  await shot(page, "03-products");

  await page.getByRole("link", { name: "Resellers" }).click();
  await page.getByRole("button", { name: "Add reseller" }).first().click();
  const add = page.getByRole("dialog", { name: "Add reseller" });
  await add.getByLabel("Name").fill("Aling Rosa");
  await add.getByLabel("Mobile number").fill("12345");
  await add.getByRole("button", { name: "Add", exact: true }).click();
  await expect(add.getByText("Enter a Philippine mobile number")).toBeVisible();
  await add.getByLabel("Mobile number").fill("0917 123 4567");
  await add.getByRole("button", { name: "Add", exact: true }).click();
  const reveal = page.getByRole("dialog", { name: "Send this link to Aling Rosa" });
  await expect(reveal.getByText("Anyone with the link can order as Aling Rosa.")).toBeVisible();
  link = (await reveal.locator("div", { hasText: "/order/" }).last().textContent())!.trim();
  expect(link).toMatch(/\/order\/[A-Za-z0-9_-]{22}$/);
  await shot(page, "04-link-reveal");
  await reveal.getByRole("button", { name: "Done" }).click();
  await expect(page.getByRole("cell", { name: "0917 123 4567" })).toBeVisible();
  await expect(page.getByText("Invited").first()).toBeVisible();
});

test("4-6: the reseller orders from the link, and a resubmit is the same order", async ({ browser }) => {
  const context = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  await page.goto(link);
  await expect(page.getByRole("heading", { name: "Nena's Longganisa" })).toBeVisible();
  await expect(page.getByText("Ordering as Aling Rosa")).toBeVisible();
  await expect(page.getByText(/^Delivery on \w{3}, \d{1,2} \w{3}$/)).toBeVisible();
  await expect(page.getByRole("spinbutton")).toHaveCount(3);
  await expect(page.getByText("Your recent orders")).toHaveCount(0);
  expect(await context.cookies()).toEqual([]);

  await page.getByLabel("Quantity of Longganisa Hamonado").fill("10");
  await page.getByLabel("Quantity of Tocino").fill("5");
  await page.getByLabel("Note for your supplier (optional)").fill("before 7am");
  await expect(page.getByText("Total ₱2,800.00")).toBeVisible();
  await shot(page, "05-order-page");
  const sent = await page.evaluate(() =>
    Object.fromEntries(new FormData(document.getElementById("order") as HTMLFormElement) as unknown as [string, string][]),
  );
  await page.getByRole("button", { name: "Place order" }).click();

  await expect(page.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "₱2,800.00" }).last()).toBeVisible();
  await shot(page, "06-confirmation");

  // Step 6 posts the same rendered form again, as Back and resubmit does when the browser
  // restores the page from its back/forward cache. Playwright's Chromium runs without that
  // cache, so the browser half of this step is not covered here.
  const again = await page.request.post(link, { form: sent, maxRedirects: 0 });
  expect(again.status()).toBe(303);
  expect(again.headers().location).toBe(new URL(page.url()).pathname);
  await context.close();
});

test("7-10: the wholesaler confirms, delivers, records the payment and blocks", async ({ browser, baseURL }) => {
  const page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  const nav = page.getByRole("navigation", { name: "Dashboard" });
  await expect(nav.getByRole("link", { name: "Orders, 1 to confirm" })).toBeVisible();
  const row = page.getByRole("row", { name: /#1/ });
  await expect(row).toHaveCount(1);
  await expect(row.getByText("Aling Rosa")).toBeVisible();
  await expect(row.getByText("10 pack Longganisa Hamonado, 5 kg Tocino")).toBeVisible();
  await expect(row.getByText("Placed")).toBeVisible();
  await expect(page.getByText("1 order · ₱2,800.00")).toBeVisible();
  await shot(page, "07-orders");
  await row.getByRole("button", { name: "Confirm" }).click();
  await expect(row.getByText("Confirmed")).toBeVisible();
  await expect(page.getByRole("status").getByText("Order #1 confirmed")).toBeVisible();
  await expect(nav.getByRole("link", { name: "Orders", exact: true })).toBeVisible();

  await page.getByRole("link", { name: "Production run" }).click();
  await expect(page.getByRole("row", { name: /Longganisa Hamonado pack 10 1/ })).toBeVisible();
  await expect(page.getByRole("row", { name: /Tocino kg 5 1/ })).toBeVisible();
  await expect(page.getByText("not yet confirmed")).toHaveCount(0);
  await shot(page, "08-production-run");

  await page.getByRole("link", { name: "Orders", exact: true }).click();
  await row.getByRole("button", { name: "Deliver" }).click();
  await deliverDialog(page, 1).getByRole("button", { name: "Deliver", exact: true }).click();
  await expect(row.getByText("Unpaid")).toBeVisible();
  await row.getByRole("button", { name: "Record payment" }).click();
  await paymentDialog(page, 1).getByLabel("Paid by").selectOption("Cash");
  await paymentDialog(page, 1).getByRole("button", { name: "Record payment" }).click();
  await expect(row.getByText("Paid", { exact: true })).toBeVisible();

  await page.getByRole("link", { name: "#1" }).first().click();
  await expect(page.getByRole("heading", { name: "Order #1" })).toBeVisible();
  await expect(page.getByText("before 7am")).toBeVisible();
  await expect(page.getByText(/^Placed \w{3} .+ by Aling Rosa$/)).toBeVisible();
  await expect(page.getByText(/^Confirmed \w{3} .+ by E2E$/)).toBeVisible();
  await expect(page.getByText(/^Delivered \w{3} .+ by E2E$/)).toBeVisible();
  await shot(page, "09-order-detail");

  await page.getByRole("link", { name: "Resellers" }).click();
  const rosa = page.getByRole("row", { name: /Aling Rosa/ });
  await expect(rosa.getByText("Active")).toBeVisible();
  await rosa.getByRole("button", { name: "Block" }).click();
  await page.getByRole("dialog", { name: "Block Aling Rosa?" }).getByRole("button", { name: "Block" }).click();
  await expect(rosa.getByText("Blocked")).toBeVisible();

  const reseller = await browser.newPage();
  const blocked = await reseller.goto(link);
  expect(blocked?.status()).toBe(404);
  await expect(reseller.getByText("This link is no longer active.")).toBeVisible();
  await expect(reseller.getByText("Nena")).toHaveCount(0);

  await rosa.getByRole("button", { name: "Unblock" }).click();
  await expect(rosa.getByText("Active")).toBeVisible();
  await reseller.goto(link);
  await expect(reseller.getByText("Ordering as Aling Rosa")).toBeVisible();
});

test("settings preview the delivery date as the fields change", async ({ browser, baseURL }) => {
  const page = await signedIn(browser, baseURL!);
  await page.goto("/settings");
  const preview = page.getByText(/^An order placed now would be delivered on \w{3}, \d{1,2} \w{3}\.$/);
  await expect(preview).toBeVisible();
  // The ordering hours below have a Closed days group with the same weekday labels.
  const delivery = page.getByRole("group", { name: "Delivery days" });
  for (const day of ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat"]) await delivery.getByLabel(day).uncheck();
  await expect(preview).toHaveCount(0);
  await delivery.getByLabel("Sun").check();
  await expect(page.getByText(/^An order placed now would be delivered on Sun, \d{1,2} \w{3}\.$/)).toBeVisible();
  await shot(page, "10-settings");
});

test("the order page works with JavaScript off, including cancel", async ({ browser }) => {
  const context = await browser.newContext({ javaScriptEnabled: false, viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  await page.goto(link);

  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("alert")).toHaveText("Add at least one product.");

  await page.getByLabel("Quantity of Longganisa Recado").fill("20");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: "Order #2 placed" })).toBeVisible();
  await expect(page.getByText("You can cancel it until then.")).toBeVisible();

  await page.getByRole("button", { name: "Cancel order" }).click();
  await expect(page.getByRole("heading", { name: "Cancel order #2?" })).toBeVisible();
  await page.getByRole("button", { name: "Cancel order" }).click();
  await expect(page.getByRole("heading", { name: "Order #2 cancelled" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Cancel order" })).toHaveCount(0);

  await page.getByRole("link", { name: "Back to price list" }).click();
  await expect(page.getByText("Your recent orders")).toBeVisible();
  await context.close();
});

test("the order page stays under 50 KB", async ({ request }) => {
  const response = await request.get(link);
  expect((await response.body()).length).toBeLessThan(50 * 1024);
});

let quoteUrl = "";

test("quotes: the wholesaler drafts, checks and sends a quote", async ({ browser, baseURL }) => {
  const page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  await page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Quotes" }).click();
  await expect(page.getByRole("heading", { name: "No quotes yet" })).toBeVisible();
  await page.getByRole("link", { name: "New quote" }).first().click();

  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByText("Choose a reseller")).toHaveCount(2);
  await expect(page.getByText("Add at least one product")).toBeVisible();

  await page.getByLabel("Reseller", { exact: true }).selectOption({ label: "Aling Rosa" });
  await page.getByLabel("Quantity of Longganisa Hamonado").fill("10");
  await page.getByLabel("Quantity of Tocino").fill("2");
  await page.getByLabel("Note for the reseller (optional)").fill("Holiday price");
  await shot(page, "11-new-quote");
  await page.getByRole("button", { name: "Save draft" }).click();

  await expect(page).toHaveURL(/\/quotes\/\d+$/);
  await expect(page.getByRole("heading", { name: "Quote #Q1" })).toBeVisible();
  await expect(page.getByText("Draft", { exact: true })).toBeVisible();
  await expect(page.getByRole("cell", { name: "₱1,840.00" })).toBeVisible();
  await expect(page.getByRole("blockquote")).toHaveText("Holiday price");
  await page.getByRole("button", { name: "Send" }).click();

  const share = page.getByRole("dialog", { name: "Send quote #Q1 to Aling Rosa" });
  quoteUrl = (await share.locator("div", { hasText: "/quotes/" }).last().textContent())!.trim();
  expect(quoteUrl).toBe(`${link}/quotes/${new URL(page.url()).pathname.split("/").pop()}`);
  await shot(page, "12-quote-sent");
  await share.getByRole("button", { name: "Done" }).click();
  await expect(page.getByText("Sent", { exact: true })).toBeVisible();
});

test("quotes: the reseller accepts from the link, with JavaScript off", async ({ browser }) => {
  const context = await browser.newContext({ javaScriptEnabled: false, viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  await page.goto(link);
  await expect(page.getByText("Quotes for you")).toBeVisible();
  await page.getByRole("link", { name: /^#Q1 · ₱1,840\.00 · accept by / }).click();
  await expect(page).toHaveURL(quoteUrl);
  await expect(page.getByRole("heading", { name: "Quote #Q1" })).toBeVisible();
  await expect(page.getByText("Holiday price")).toBeVisible();
  await shot(page, "13-reseller-quote");

  await page.getByRole("button", { name: "Accept and place order" }).click();
  await expect(page.getByRole("heading", { name: "Order #3 placed" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "₱1,840.00" }).last()).toBeVisible();

  await page.goto(quoteUrl);
  await expect(page.getByText("You accepted this quote.")).toBeVisible();
  await expect(page.getByRole("button", { name: "Accept and place order" })).toHaveCount(0);
  await page.goto(link);
  await expect(page.getByText("Quotes for you")).toHaveCount(0);
  await context.close();
});

test("quotes: the wholesaler sees the acceptance and its order; a declined quote", async ({ browser, baseURL }) => {
  const page = await signedIn(browser, baseURL!);
  await page.goto("/quotes");
  const row = page.getByRole("row", { name: /#Q1/ });
  await expect(row.getByText("Accepted")).toBeVisible();
  await row.getByRole("link", { name: "#Q1" }).click();
  await page.getByRole("link", { name: "View order" }).click();
  await expect(page.getByRole("heading", { name: "Order #3" })).toBeVisible();

  await page.goto("/quotes/new");
  await page.getByLabel("Reseller", { exact: true }).selectOption({ label: "Aling Rosa" });
  await page.getByLabel("Quantity of Tocino").fill("1");
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByRole("heading", { name: "Quote #Q2" })).toBeVisible();
  await page.getByRole("button", { name: "Send" }).click();
  const second = (await page.getByRole("dialog").locator("div", { hasText: "/quotes/" }).last().textContent())!.trim();

  const reseller = await browser.newPage();
  reseller.on("dialog", (dialog) => dialog.accept());
  await reseller.goto(second);
  await reseller.getByRole("button", { name: "Decline" }).click();
  await expect(reseller.getByText("You declined this quote.")).toBeVisible();

  await page.goto("/quotes?status=declined");
  await expect(page.getByRole("row", { name: /#Q2/ }).getByText("Declined")).toBeVisible();
  await expect(page.getByRole("row", { name: /#Q1/ })).toHaveCount(0);
  await shot(page, "14-quotes");
});

test("fractional quantities: kg takes 1.5, a pack does not, and the total rounds half up", async ({ browser, request }) => {
  // 99.99 x 0.333 = 33.29667, which is 33.30 half up.
  const added = await request.post(`${API}/products`, {
    headers: { authorization: "Bearer e2e" },
    data: { name: "Ube Halaya", unitId: (await unitIds(request)).kg, price: 99.99 },
  });
  expect(added.status()).toBe(201);

  const live = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const withScript = await live.newPage();
  await withScript.goto(link);
  await withScript.getByLabel("Quantity of Ube Halaya").fill("0.333");
  await expect(withScript.getByText("Total ₱33.30")).toBeVisible();
  await withScript.getByLabel("Quantity of Tocino").fill("1.5");
  await expect(withScript.getByText("Total ₱513.30")).toBeVisible();
  await live.close();

  const context = await browser.newContext({ javaScriptEnabled: false, viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  await page.goto(link);
  // The browser stops a half pack before it is sent, so the server's answer is read by posting
  // the rendered form directly, as a client that skips the browser's check would.
  const pack = (await page.getByLabel("Quantity of Longganisa Hamonado").getAttribute("name"))!;
  const key = await page.locator('input[name="idempotencyKey"]').inputValue();
  const refused = await page.request.post(link, { form: { idempotencyKey: key, [pack]: "1.5" } });
  expect(refused.status()).toBe(422);
  expect(await refused.text()).toContain("Enter a whole number from 0 to 9999.");

  await page.getByLabel("Quantity of Tocino").fill("1.5");
  await page.getByLabel("Quantity of Ube Halaya").fill("0.333");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: /^Order #\d+ placed$/ })).toBeVisible();
  await expect(page.getByRole("cell", { name: "1.5 kg × ₱320.00" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "₱480.00" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "0.333 kg × ₱99.99" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "₱33.30" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "₱513.30" })).toBeVisible();
  await context.close();
});

/** The fake API numbers products, resellers and orders from one counter, so id and number differ. */
async function orderIdOf(request: APIRequestContext, number: number): Promise<number> {
  const response = await request.get(`${API}/orders`, { headers: { authorization: "Bearer e2e" } });
  const found = ((await response.json()).items as { id: number; number: number }[]).find((o) => o.number === number);
  expect(found).toBeDefined();
  return found!.id;
}

test("short delivery: the reseller reports 8 of 10 received, with JavaScript off", async ({ browser, request }) => {
  // Order #1 was delivered above: 10 pack of Longganisa Hamonado at 120.00.
  const id = await orderIdOf(request, 1);
  const context = await browser.newContext({ javaScriptEnabled: false, viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  await page.goto(`${link}/orders/${id}`);
  await page.getByRole("link", { name: "Report a problem with this delivery" }).click();
  await expect(page).toHaveURL(`${link}/orders/${id}/discrepancy`);
  await expect(page.getByRole("heading", { name: "Report a problem with order #1" })).toBeVisible();
  await expect(page.getByLabel("Received quantity of Longganisa Hamonado")).toHaveValue("10");
  await expect(page.getByLabel("Received quantity of Tocino")).toHaveValue("5");
  await shot(page, "15-report-form");

  await page.getByRole("button", { name: "Send report" }).click();
  await expect(page.getByRole("alert")).toContainText("Change at least one received quantity to report a problem.");

  await page.getByLabel("Received quantity of Longganisa Hamonado").fill("8");
  await page.getByLabel("Note for your supplier (optional)").fill("2 packs were crushed");
  await page.getByRole("button", { name: "Send report" }).click();

  await expect(page).toHaveURL(`${link}/orders/${id}/discrepancy`);
  await expect(page.getByRole("heading", { name: "Delivery report for order #1" })).toBeVisible();
  await expect(page.getByText("Open", { exact: true })).toBeVisible();
  await expect(page.getByRole("cell", { name: "8 of 10 pack" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "₱240.00 short" })).toBeVisible();
  await expect(page.getByText("2 packs were crushed")).toBeVisible();
  await expect(page.getByText("Waiting for your supplier")).toBeVisible();
  await expect(page.getByRole("button", { name: "Approve" })).toHaveCount(0);
  await shot(page, "16-report-sent");

  await page.goto(`${link}/orders/${id}`);
  await expect(page.getByRole("link", { name: "View report" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Report a problem with this delivery" })).toHaveCount(0);
  await context.close();
});

test("short delivery: the wholesaler sees the open report, opens the order and approves it", async ({ browser, baseURL }) => {
  const signedOut = await browser.newPage();
  await signedOut.goto("/discrepancies");
  await expect(signedOut).toHaveURL(/\/$/);

  const page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  await page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Delivery reports" }).click();
  await expect(page).toHaveURL(/\/discrepancies$/);
  await expect(page.getByRole("heading", { name: "Delivery reports" })).toBeVisible();
  const row = page.getByRole("row", { name: /#1/ });
  await expect(row.getByText("Aling Rosa")).toBeVisible();
  await expect(row.getByText("₱240.00 short")).toBeVisible();
  await shot(page, "17-delivery-reports");

  await row.getByRole("link", { name: "#1" }).click();
  await expect(page.getByRole("heading", { name: "Order #1" })).toBeVisible();
  const report = page.getByRole("region", { name: "Delivery report" });
  await expect(report.getByText("Open", { exact: true })).toBeVisible();
  await expect(report.getByRole("cell", { name: "8 of 10 pack" })).toBeVisible();
  await expect(report.getByRole("cell", { name: "₱240.00 short" })).toBeVisible();
  await expect(report.getByText("2 packs were crushed")).toBeVisible();
  await expect(report.getByText(/^The reseller reported this /)).toBeVisible();
  await shot(page, "18-report-on-order");

  await report.getByRole("button", { name: "Approve" }).click();
  const dialog = page.getByRole("dialog", { name: "Approve this report?" });
  await dialog.getByLabel("Note for the reseller (optional)").fill("Sorry about that");
  await dialog.getByRole("button", { name: "Approve report" }).click();
  await expect(report.getByText("Approved", { exact: true })).toBeVisible();
  await expect(report.getByText("Sorry about that")).toBeVisible();
  await expect(report.getByText(/^You approved this /)).toBeVisible();
  await expect(report.getByRole("button", { name: "Approve" })).toHaveCount(0);
  await expect(report.getByRole("button", { name: "Decline" })).toHaveCount(0);

  await page.goto("/discrepancies");
  await expect(page.getByRole("heading", { name: "No open reports" })).toBeVisible();
});

test("short delivery: the reseller sees Approved", async ({ browser, request }) => {
  const id = await orderIdOf(request, 1);
  const context = await browser.newContext({ javaScriptEnabled: false, viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  await page.goto(`${link}/orders/${id}`);
  await expect(page.getByText("Approved", { exact: true })).toBeVisible();
  await page.getByRole("link", { name: "View report" }).click();
  await expect(page.getByText("Approved", { exact: true })).toBeVisible();
  await expect(page.getByText("Your supplier approved this")).toBeVisible();
  await expect(page.getByText("Sorry about that")).toBeVisible();
  await expect(page.getByRole("button", { name: "Approve" })).toHaveCount(0);
  await shot(page, "19-report-approved");
  await context.close();
});

test("short delivery: the wholesaler files a report from the order and the reseller declines it", async ({ browser, baseURL, request }) => {
  // Order #3 came from the accepted quote: 10 pack at 120.00 and 2 kg of Tocino at 320.00.
  const id = await orderIdOf(request, 3);
  const as = { headers: { authorization: "Bearer e2e" } };
  expect((await request.post(`${API}/orders/${id}/confirm`, as)).status()).toBe(200);
  expect((await request.post(`${API}/orders/${id}/deliver`, { ...as, data: { paid: false } })).status()).toBe(200);

  const page = await signedIn(browser, baseURL!);
  await page.goto(`/orders/${id}`);
  await page.getByRole("button", { name: "Report a short delivery" }).click();
  const dialog = page.getByRole("dialog", { name: "Report a short delivery" });
  await expect(dialog.getByLabel("Received quantity of Tocino")).toHaveValue("2");
  await dialog.getByRole("button", { name: "File report" }).click();
  await expect(dialog.getByText("Change at least one received quantity to report a problem.")).toBeVisible();
  await dialog.getByLabel("Received quantity of Tocino").fill("1.5");
  await dialog.getByLabel("Note for the reseller (optional)").fill("Scale showed 1.5 kg");
  await shot(page, "20-file-report");
  await dialog.getByRole("button", { name: "File report" }).click();

  const report = page.getByRole("region", { name: "Delivery report" });
  await expect(report.getByText("Open", { exact: true })).toBeVisible();
  await expect(report.getByRole("cell", { name: "1.5 of 2 kg" })).toBeVisible();
  await expect(report.getByRole("cell", { name: "₱160.00 short" })).toBeVisible();
  await expect(report.getByText("Scale showed 1.5 kg")).toBeVisible();
  await expect(report.getByText(/^You reported this /)).toBeVisible();
  await expect(report.getByText("Waiting for the reseller to answer.")).toBeVisible();
  await expect(report.getByRole("button", { name: "Approve" })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Report a short delivery" })).toHaveCount(0);

  const context = await browser.newContext({ javaScriptEnabled: false, viewport: { width: 390, height: 844 } });
  const reseller = await context.newPage();
  await reseller.goto(`${link}/orders/${id}`);
  await reseller.getByRole("link", { name: "View report" }).click();
  await expect(reseller.getByRole("heading", { name: "Delivery report for order #3" })).toBeVisible();
  await expect(reseller.getByText("Your supplier reported this")).toBeVisible();
  await expect(reseller.getByText("Scale showed 1.5 kg")).toBeVisible();
  await reseller.getByRole("button", { name: "Decline" }).click();
  await expect(reseller.getByRole("heading", { name: "Decline this report?" })).toBeVisible();
  await reseller.getByLabel("Note for your supplier (optional)").fill("Please weigh it again");
  await reseller.getByRole("button", { name: "Decline report" }).click();
  await expect(reseller.getByText("Declined", { exact: true })).toBeVisible();
  await expect(reseller.getByText("Please weigh it again")).toBeVisible();
  await expect(reseller.getByText("You declined this")).toBeVisible();
  await context.close();

  await page.reload();
  await expect(report.getByText("Declined", { exact: true })).toBeVisible();
  await expect(report.getByText("Please weigh it again")).toBeVisible();
  await expect(report.getByText(/^The reseller declined this /)).toBeVisible();
});

/** The calendar date of an instant in Manila as the resellers page words it, such as `26 Feb 2027`. */
function manilaDay(instant: Date): string {
  const parts = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", year: "numeric", timeZone: "Asia/Manila" }).formatToParts(instant);
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
  return `${get("day")} ${get("month")} ${get("year")}`;
}

test("link expiry: the owner sees when a link expires, an expired one is marked, and reissuing gives 90 days", async ({ browser, baseURL, request }) => {
  const inNinetyDays = manilaDay(new Date(Date.now() + 90 * 86_400_000));
  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  await page.getByRole("button", { name: "Add reseller" }).first().click();
  const add = page.getByRole("dialog", { name: "Add reseller" });
  await add.getByLabel("Name").fill("Ka Bert");
  await add.getByLabel("Mobile number").fill("0918 765 4321");
  await add.getByRole("button", { name: "Add", exact: true }).click();
  const reveal = page.getByRole("dialog", { name: "Send this link to Ka Bert" });
  await expect(reveal.getByText(`Link expires ${inNinetyDays}`)).toBeVisible();
  const oldLink = (await reveal.locator("div", { hasText: "/order/" }).last().textContent())!.trim();
  await reveal.getByRole("button", { name: "Done" }).click();

  const bert = page.getByRole("row", { name: /Ka Bert/ });
  await expect(bert.getByText(`Link expires ${inNinetyDays}`)).toBeVisible();
  await expect(bert.getByRole("button", { name: "Link", exact: true })).toBeVisible();

  // Ninety days pass: the fake API moves this link's expiry into the past.
  const token = oldLink.split("/").pop();
  expect((await request.post(`${API}/__expire/${token}`)).status()).toBe(204);
  await page.reload();
  await expect(bert.getByText(`Link expired ${manilaDay(new Date())}`)).toBeVisible();
  await expect(bert.getByRole("button", { name: "Link", exact: true })).toHaveCount(0);
  const gone = await (await browser.newPage()).goto(oldLink);
  expect(gone?.status()).toBe(404);

  await bert.getByRole("button", { name: "Reissue link" }).click();
  await page.getByRole("dialog", { name: "Reissue the link for Ka Bert?" }).getByRole("button", { name: "Reissue" }).click();
  const fresh = page.getByRole("dialog", { name: "Send this link to Ka Bert" });
  await expect(fresh.getByText(`Link expires ${inNinetyDays}`)).toBeVisible();
  const newLink = (await fresh.locator("div", { hasText: "/order/" }).last().textContent())!.trim();
  expect(newLink).not.toBe(oldLink);
  await fresh.getByRole("button", { name: "Done" }).click();
  await expect(bert.getByText(`Link expires ${inNinetyDays}`)).toBeVisible();
  await expect(bert.getByRole("button", { name: "Link", exact: true })).toBeVisible();

  const orderPage = await browser.newPage();
  await orderPage.goto(newLink);
  await expect(orderPage.getByText("Ordering as Ka Bert")).toBeVisible();
});

// Price tiers (PI1). Each test starts from a reset fake API and adds the business, products and
// resellers it needs through the API, so these tests do not depend on the ones above.
type Seed = { products?: [name: string, unit: "pack" | "kg" | "pc", price: number][]; resellers?: [name: string, mobile: string][] };

const OWNER = { authorization: "Bearer e2e-id-token" };

/** The ids of the units every business starts with, by their names. */
async function unitIds(request: APIRequestContext): Promise<Record<string, number>> {
  const units = (await (await request.get(`${API}/units`, { headers: OWNER })).json()) as { id: number; name: string }[];
  return Object.fromEntries(units.map(({ id, name }) => [name, id]));
}

async function freshBusiness(request: APIRequestContext, { products = [], resellers = [] }: Seed = {}): Promise<string[]> {
  const headers = OWNER;
  await request.post(`${API}/__reset`);
  await request.post(`${API}/tenants`, { headers, data: { name: "Nena's Longganisa", cutoff: "16:00", deliveryDays: [1, 2, 3, 4, 5, 6, 7] } });
  const units = await unitIds(request);
  for (const [name, unit, price] of products) await request.post(`${API}/products`, { headers, data: { name, unitId: units[unit], price, active: true } });
  const links: string[] = [];
  for (const [name, mobile] of resellers) {
    const added = await request.post(`${API}/resellers`, { headers, data: { name, mobile } });
    links.push((await added.json()).orderLink);
  }
  return links;
}

test("price tiers: signed out, both screens send you to sign in", async ({ page }) => {
  for (const path of ["/price-tiers", "/price-tiers/1"]) {
    await page.goto(path);
    await expect(page).toHaveURL(/\/$/);
    await expect(page.getByRole("button", { name: "Continue with Google" })).toBeVisible();
  }
});

test("price tiers: add, refuse a duplicate and a blank name, rename, and show markup as text", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await page.getByRole("link", { name: "Price tiers", exact: true }).click();
  await expect(page).toHaveURL(/\/price-tiers$/);
  await expect(page.getByRole("heading", { name: "Price tiers", level: 1 })).toBeVisible();
  await page.getByRole("link", { name: "← Products", exact: true }).click();
  await expect(page).toHaveURL(/\/products$/);
  await page.getByRole("link", { name: "Price tiers", exact: true }).click();
  await expect(page.getByRole("heading", { name: "No price tiers yet" })).toBeVisible();
  await expect(page.getByText("Add a tier to give some resellers their own prices.")).toBeVisible();

  const addTier = async (name: string) => {
    await page.getByRole("button", { name: "Add price tier" }).first().click();
    const dialog = page.getByRole("dialog", { name: "Add price tier" });
    await dialog.getByLabel("Name").fill(name);
    await dialog.getByRole("button", { name: "Add", exact: true }).click();
    return dialog;
  };

  await addTier("Wholesale");
  await expect(page.getByRole("dialog")).toHaveCount(0);
  const wholesale = page.getByRole("row", { name: /Wholesale/ });
  await expect(wholesale.getByText("No resellers")).toBeVisible();
  await expect(wholesale.getByText("Active", { exact: true })).toBeVisible();
  await expect(page.getByRole("heading", { name: "No price tiers yet" })).toHaveCount(0);

  const duplicate = await addTier("wholesale");
  await expect(duplicate.getByText("An active price tier already has this name.")).toBeVisible();
  await duplicate.getByRole("button", { name: "Cancel" }).click();
  await expect(page.getByRole("row", { name: /wholesale/i })).toHaveCount(1);

  const blank = await addTier("   ");
  await expect(blank.getByText("Use 1 to 80 characters.")).toBeVisible();
  await blank.getByRole("button", { name: "Cancel" }).click();
  await expect(page.getByRole("row")).toHaveCount(2);

  await wholesale.getByRole("button", { name: "Wholesale" }).click();
  // The cards hold an editor too (hidden at this width), so the table scopes the locators.
  const table = page.getByRole("table");
  await table.getByLabel("Name of Wholesale").fill("Suki");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("row", { name: /Suki/ })).toBeVisible();
  await expect(page.getByRole("row", { name: /Wholesale/ })).toHaveCount(0);

  await addTier("<i>VIP</i>");
  await expect(page.getByRole("cell", { name: "<i>VIP</i>" })).toBeVisible();
  await expect(page.locator("main i")).toHaveCount(0);
});

test("tier prices: set a price, refuse bad ones without a request, clear it, and a tier that is not there", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, {
    products: [
      ["Longganisa Hamonado", "pack", 120],
      ["Tocino", "kg", 320],
    ],
  });
  await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Suki" } });
  const page = await signedIn(browser, baseURL!);
  const sent: string[] = [];
  page.on("request", (r) => {
    if (r.url().includes("/api/price-tiers/") || r.url().includes("/tier-prices/")) sent.push(`${r.method()} ${new URL(r.url()).pathname}`);
  });

  await page.goto("/price-tiers");
  await page.getByRole("row", { name: /Suki/ }).getByRole("link", { name: "Prices" }).click();
  await expect(page).toHaveURL(/\/price-tiers\/\d+$/);
  await expect(page.getByRole("heading", { name: "Suki", level: 1 })).toBeVisible();
  await expect(page.getByRole("link", { name: "← Price tiers" })).toBeVisible();
  const table = page.getByRole("table");
  const hamonado = table.getByRole("row", { name: /Longganisa Hamonado/ });
  await expect(hamonado.getByRole("cell", { name: "₱120.00" })).toBeVisible();
  await expect(hamonado.getByRole("button", { name: "Base price" })).toBeVisible();
  const tocino = table.getByRole("row", { name: /Tocino/ });
  await expect(tocino.getByRole("cell", { name: "₱320.00" })).toBeVisible();
  await expect(tocino.getByRole("button", { name: "Clear" })).toHaveCount(0);

  sent.length = 0;
  await tocino.getByRole("button", { name: "Base price" }).click();
  for (const bad of ["0", "10000000000"]) {
    await table.getByLabel("Tier price of Tocino").fill(bad);
    await table.getByRole("button", { name: "Save" }).click();
    await expect(table.getByText("Enter a price above ₱0.00, or use Clear.")).toBeVisible();
  }
  expect(sent).toEqual([]);

  await table.getByLabel("Tier price of Tocino").fill("300");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(table.getByRole("button", { name: "₱300.00" })).toBeVisible();
  await expect(table.getByRole("row", { name: /Tocino/ }).getByRole("cell", { name: "₱320.00" })).toBeVisible();
  expect(sent).toHaveLength(1);
  expect(sent[0]).toMatch(/^PUT \/api\/products\/\d+\/selling-units\/\d+\/tier-prices\/\d+$/);

  await table.getByRole("row", { name: /Tocino/ }).getByRole("button", { name: "Clear" }).click();
  await expect(table.getByRole("row", { name: /Tocino/ }).getByRole("button", { name: "Base price" })).toBeVisible();
  await expect(table.getByRole("button", { name: "Clear" })).toHaveCount(0);
  expect(sent[1]).toMatch(/^DELETE \/api\/products\/\d+\/selling-units\/\d+\/tier-prices\/\d+$/);

  sent.length = 0;
  await page.goto("/price-tiers/abc");
  await expect(page.getByRole("heading", { name: "Price tier not found" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Go to price tiers" })).toBeVisible();
  expect(sent).toEqual([]);
  await page.goto("/price-tiers/99999");
  await expect(page.getByRole("heading", { name: "Price tier not found" })).toBeVisible();
  expect(sent).toEqual(["GET /api/price-tiers/99999/prices"]);
});

test("price tier assignment: choose a tier, the reseller's price list follows, and back to base prices", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, {
    products: [
      ["Longganisa Hamonado", "pack", 120],
      ["Tocino", "kg", 320],
    ],
    resellers: [["Aling Rosa", "0917 123 4567"]],
  });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  const row = page.getByRole("row", { name: /Aling Rosa/ });
  await expect(row.getByRole("cell", { name: "Base prices" })).toBeVisible();

  await row.getByRole("button", { name: "Price tier", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Price tier for Aling Rosa" });
  await expect(dialog.getByText("No price tiers yet.")).toBeVisible();
  await expect(dialog.getByRole("link", { name: "Price tiers" })).toBeVisible();
  await dialog.getByRole("button", { name: "Cancel" }).click();

  const suki = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Suki" } })).json();
  await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Wholesale" } });
  const products = (await (await request.get(`${API}/products`, { headers: OWNER })).json()).items;
  const tocino = products.find((p: { name: string }) => p.name === "Tocino");
  await putTierPrice(request, tocino.id, suki.id, 300);

  await page.reload();
  await row.getByRole("button", { name: "Price tier", exact: true }).click();
  const choose = page.getByRole("dialog", { name: "Price tier for Aling Rosa" });
  const select = choose.getByLabel("Price tier", { exact: true });
  await expect(select.locator("option")).toHaveText(["Base prices", "Suki", "Wholesale"]);
  await expect(choose.getByRole("button", { name: "Save" })).toBeDisabled();
  await select.selectOption({ label: "Suki" });
  await choose.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await expect(row.getByRole("cell", { name: "Suki" })).toBeVisible();

  const phone = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const orderPage = await phone.newPage();
  await orderPage.goto(link);
  await expect(orderPage.locator("label", { hasText: "Tocino" })).toContainText("kg · ₱300.00");
  await expect(orderPage.locator("label", { hasText: "Longganisa Hamonado" })).toContainText("pack · ₱120.00");

  await row.getByRole("button", { name: "Price tier", exact: true }).click();
  await page.getByRole("dialog", { name: "Price tier for Aling Rosa" }).getByLabel("Price tier", { exact: true }).selectOption({ label: "Base prices" });
  await page.getByRole("dialog", { name: "Price tier for Aling Rosa" }).getByRole("button", { name: "Save" }).click();
  await expect(row.getByRole("cell", { name: "Base prices" })).toBeVisible();
  await orderPage.reload();
  await expect(orderPage.locator("label", { hasText: "Tocino" })).toContainText("kg · ₱320.00");
  await phone.close();
});

test("price tier retire: resellers keep its prices, nobody new can be given it, and its name is free again", async ({ browser, baseURL, request }) => {
  const [rosaLink] = await freshBusiness(request, {
    products: [
      ["Longganisa Hamonado", "pack", 120],
      ["Tocino", "kg", 320],
    ],
    resellers: [
      ["Aling Rosa", "0917 123 4567"],
      ["Ka Bert", "0918 765 4321"],
    ],
  });
  const suki = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Suki" } })).json();
  await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Wholesale" } });
  const products = (await (await request.get(`${API}/products`, { headers: OWNER })).json()).items;
  const tocino = products.find((p: { name: string }) => p.name === "Tocino");
  await putTierPrice(request, tocino.id, suki.id, 300);
  const resellers = (await (await request.get(`${API}/resellers`, { headers: OWNER })).json()).items;
  const rosa = resellers.find((r: { name: string }) => r.name === "Aling Rosa");
  await request.put(`${API}/resellers/${rosa.id}/price-tier`, { headers: OWNER, data: { priceTierId: suki.id } });

  const page = await signedIn(browser, baseURL!);
  await page.goto("/price-tiers");
  const table = page.getByRole("table");
  const row = table.getByRole("row", { name: /Suki/ });
  await expect(row.getByText("1 reseller", { exact: true })).toBeVisible();

  await row.getByRole("button", { name: "Retire" }).click();
  const question = page.getByRole("dialog", { name: "Retire Suki?" });
  await expect(question.getByText("1 reseller keeps its prices until you move them.")).toBeVisible();
  await expect(question.getByText("It can no longer be given to a reseller.")).toBeVisible();
  await question.getByRole("button", { name: "Keep" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await expect(row.getByText("Active", { exact: true })).toBeVisible();

  await row.getByRole("button", { name: "Retire" }).click();
  await page.getByRole("dialog", { name: "Retire Suki?" }).getByRole("button", { name: "Retire" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await expect(row.getByText("Retired", { exact: true })).toBeVisible();
  await expect(row.getByRole("button")).toHaveCount(0);
  await expect(row.getByRole("link", { name: "Prices" })).toBeVisible();
  await expect(row.getByText("1 reseller", { exact: true })).toBeVisible();

  await row.getByRole("link", { name: "Prices" }).click();
  await expect(page.getByText("Retired. Resellers already on it keep these prices until you move them.")).toBeVisible();
  await expect(page.getByRole("button", { name: "₱300.00" })).toBeVisible();

  await page.goto("/resellers");
  const rosaRow = page.getByRole("row", { name: /Aling Rosa/ });
  await expect(rosaRow.getByRole("cell", { name: "Suki (retired)" })).toBeVisible();
  await rosaRow.getByRole("button", { name: "Price tier", exact: true }).click();
  const rosaDialog = page.getByRole("dialog", { name: "Price tier for Aling Rosa" });
  await expect(rosaDialog.getByLabel("Price tier", { exact: true }).locator("option")).toHaveText(["Base prices", "Wholesale", "Suki (retired)"]);
  await expect(rosaDialog.getByRole("option", { name: "Suki (retired)" })).toBeDisabled();
  await rosaDialog.getByRole("button", { name: "Cancel" }).click();

  const phone = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const orderPage = await phone.newPage();
  await orderPage.goto(rosaLink);
  await expect(orderPage.locator("label", { hasText: "Tocino" })).toContainText("kg · ₱300.00");
  await phone.close();

  await page.getByRole("row", { name: /Ka Bert/ }).getByRole("button", { name: "Price tier", exact: true }).click();
  const bertDialog = page.getByRole("dialog", { name: "Price tier for Ka Bert" });
  await expect(bertDialog.getByLabel("Price tier", { exact: true }).locator("option")).toHaveText(["Base prices", "Wholesale"]);
  await bertDialog.getByRole("button", { name: "Cancel" }).click();

  await page.goto("/price-tiers");
  await page.getByRole("button", { name: "Add price tier" }).first().click();
  const add = page.getByRole("dialog", { name: "Add price tier" });
  await add.getByLabel("Name").fill("Suki");
  await add.getByRole("button", { name: "Add", exact: true }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await expect(page.getByRole("table").getByRole("row", { name: /Suki/ })).toHaveCount(2);
});

test("price tiers on a 390 px phone: cards, no table, no sideways scroll, a price set from its card", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, {
    products: [
      ["Longganisa Hamonado", "pack", 120],
      ["Tocino", "kg", 320],
    ],
    resellers: [["Aling Rosa", "0917 123 4567"]],
  });
  const suki = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Suki" } })).json();
  const page = await signedIn(browser, baseURL!, 390);

  for (const path of ["/price-tiers", `/price-tiers/${suki.id}`, "/resellers"]) {
    await page.goto(path);
    await expect(page.locator("main ul li").first()).toBeVisible();
    await expect(page.getByRole("table")).toHaveCount(0);
    const fits = await page.evaluate(() => document.documentElement.scrollWidth <= document.documentElement.clientWidth);
    expect(fits, `${path} scrolls sideways`).toBe(true);
  }

  await page.goto(`/price-tiers/${suki.id}`);
  const cards = page.locator("main ul");
  const tocino = cards.getByRole("listitem").filter({ hasText: "Tocino" });
  await tocino.getByRole("button", { name: "Base price" }).click();
  await cards.getByLabel("Tier price of Tocino").fill("300");
  await cards.getByRole("button", { name: "Save" }).click();
  await expect(tocino.getByRole("button", { name: "₱300.00" })).toBeVisible();
  const fits = await page.evaluate(() => document.documentElement.scrollWidth <= document.documentElement.clientWidth);
  expect(fits, "the editor scrolls sideways with a price set").toBe(true);
});

test("tier prices: the API's 422 on a price shows under the field", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: [["Tocino", "kg", 320]] });
  const suki = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Suki" } })).json();
  const products = (await (await request.get(`${API}/products`, { headers: OWNER })).json()).items;
  await putTierPrice(request, products[0].id, suki.id, 300);
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/price-tiers/${suki.id}`);
  const table = page.getByRole("table");

  // A price the screen accepts but the API refuses is shown under the field, not as a toast.
  await table.getByRole("button", { name: "₱300.00" }).click();
  await page.route("**/api/products/*/selling-units/*/tier-prices/*", (route) =>
    route.request().method() === "PUT"
      ? route.fulfill({
          status: 422,
          contentType: "application/problem+json",
          body: JSON.stringify({ status: 422, errors: { price: "must be greater than 0" } }),
        })
      : route.continue(),
  );
  await table.getByLabel("Tier price of Tocino").fill("250");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(table.getByText("must be greater than 0")).toBeVisible();
  await expect(table.getByLabel("Tier price of Tocino")).toHaveAttribute("aria-invalid", "true");
});

test("tier prices: an edit starts from the price that is set, and from nothing when none is", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, {
    products: [
      ["Longganisa Hamonado", "pack", 120],
      ["Tocino", "kg", 320],
    ],
  });
  const suki = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Suki" } })).json();
  const products = (await (await request.get(`${API}/products`, { headers: OWNER })).json()).items;
  const tocino = products.find((p: { name: string }) => p.name === "Tocino");
  await putTierPrice(request, tocino.id, suki.id, 300.5);
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/price-tiers/${suki.id}`);
  const table = page.getByRole("table");

  await table.getByRole("button", { name: "₱300.50" }).click();
  await expect(table.getByLabel("Tier price of Tocino")).toHaveValue("300.50");
  await table.getByRole("button", { name: "Cancel" }).click();

  await table.getByRole("row", { name: /Longganisa Hamonado/ }).getByRole("button", { name: "Base price" }).click();
  await expect(table.getByLabel("Tier price of Longganisa Hamonado")).toHaveValue("");
});

test("price tier assignment: a tier retired behind the dialog's back is refused, and the select goes back to what the reseller has", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { resellers: [["Aling Rosa", "0917 123 4567"]] });
  const wholesale = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Wholesale" } })).json();
  const suki = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Suki" } })).json();
  const [rosa] = (await (await request.get(`${API}/resellers`, { headers: OWNER })).json()).items;
  await request.put(`${API}/resellers/${rosa.id}/price-tier`, { headers: OWNER, data: { priceTierId: wholesale.id } });

  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  await page.getByRole("row", { name: /Aling Rosa/ }).getByRole("button", { name: "Price tier", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Price tier for Aling Rosa" });
  const select = dialog.getByLabel("Price tier", { exact: true });
  await expect(select.locator("option")).toHaveText(["Base prices", "Wholesale", "Suki"]);

  // Another tab retires Suki while the dialog is open.
  await request.put(`${API}/price-tiers/${suki.id}`, { headers: OWNER, data: { name: "Suki", active: false } });
  await select.selectOption({ label: "Suki" });
  await dialog.getByRole("button", { name: "Save" }).click();

  await expect(dialog.getByText("Price tier is not active")).toBeVisible();
  await expect(select.locator("option")).toHaveText(["Base prices", "Wholesale"]);
  await expect(select.locator("option:checked")).toHaveText("Wholesale");
  await expect(dialog.getByRole("button", { name: "Save" })).toBeDisabled();
});

test("price tier assignment: with every tier retired the dialog says so", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { resellers: [["Aling Rosa", "0917 123 4567"]] });
  const suki = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Suki" } })).json();
  await request.put(`${API}/price-tiers/${suki.id}`, { headers: OWNER, data: { name: "Suki", active: false } });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  await page.getByRole("row", { name: /Aling Rosa/ }).getByRole("button", { name: "Price tier", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Price tier for Aling Rosa" });
  await expect(dialog.getByText("No active price tiers.")).toBeVisible();
  await expect(dialog.getByText("No price tiers yet.")).toHaveCount(0);
  await expect(dialog.getByRole("link", { name: "Price tiers" })).toBeVisible();
});

test("price tier assignment: the reseller's row keeps its last order", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, { products: [["Tocino", "kg", 320]], resellers: [["Aling Rosa", "0917 123 4567"]] });
  await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Suki" } });
  const phone = await browser.newPage();
  await phone.goto(link);
  await phone.getByLabel("Quantity of Tocino").fill("1");
  await phone.getByRole("button", { name: "Place order" }).click();
  await expect(phone.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();

  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  const row = page.getByRole("row", { name: /Aling Rosa/ });
  await expect(row.getByText(/^\w{3}, \d{1,2} \w{3}$/)).toBeVisible();
  await row.getByRole("button", { name: "Price tier", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Price tier for Aling Rosa" });
  await dialog.getByLabel("Price tier", { exact: true }).selectOption({ label: "Suki" });
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(row.getByRole("cell", { name: "Suki" })).toBeVisible();
  await expect(row.getByText("No orders yet")).toHaveCount(0);
  await expect(row.getByText(/^\w{3}, \d{1,2} \w{3}$/)).toBeVisible();
});

test("tier prices: pressing Enter twice while a save is running sends one request", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: [["Tocino", "kg", 320]] });
  const suki = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Suki" } })).json();
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/price-tiers/${suki.id}`);
  const table = page.getByRole("table");

  // The API answers slowly, so the second Enter lands while the first save is still running.
  let puts = 0;
  await page.route("**/api/products/*/selling-units/*/tier-prices/*", async (route) => {
    if (route.request().method() === "PUT") {
      puts += 1;
      await new Promise((done) => setTimeout(done, 600));
    }
    await route.continue();
  });
  await table.getByRole("button", { name: "Base price" }).click();
  const input = table.getByLabel("Tier price of Tocino");
  await input.fill("300");
  await input.press("Enter");
  await input.press("Enter");
  await expect(table.getByRole("button", { name: "₱300.00" })).toBeVisible();
  expect(puts).toBe(1);
});

// Phone layout (PI3, UI1). Every page is measured at 390 px. "Fits" is the page not scrolling
// sideways; "in view" is a control's right edge inside the 390 px screen. Each test starts from a
// reset fake API and seeds it through the API.
const PHONE = 390;

async function productIdOf(request: APIRequestContext, name: string): Promise<number> {
  const products = (await (await request.get(`${API}/products`, { headers: OWNER })).json()).items as { id: number; name: string }[];
  return products.find((p) => p.name === name)!.id;
}

/** The selling unit of the product's base unit, which an order's line names. */
async function baseUnitOf(request: APIRequestContext, name: string): Promise<number> {
  const { items } = await (await request.get(`${API}/products`, { headers: OWNER })).json();
  return items.find((product: { name: string }) => product.name === name).sellingUnits[0].id;
}

/** Sets the price of a product's base unit on a tier. */
async function putTierPrice(request: APIRequestContext, productId: number, tierId: number, price: number) {
  const { items } = await (await request.get(`${API}/products`, { headers: OWNER })).json();
  const base = items.find((product: { id: number }) => product.id === productId).sellingUnits[0].id;
  return request.put(`${API}/products/${productId}/selling-units/${base}/tier-prices/${tierId}`, { headers: OWNER, data: { price } });
}

type Lines = [productName: string, quantity: number][];
const ORDINARY_LINES: Lines = [
  ["Longganisa Hamonado", 10],
  ["Tocino", 150],
];

/** The API under a reseller's order link. */
const resellerApi = (link: string) => link.replace("/order/", "/api/order/");

async function lineBodies(request: APIRequestContext, lines: Lines) {
  return Promise.all(lines.map(async ([name, quantity]) => ({ sellingUnitId: await baseUnitOf(request, name), quantity })));
}

/** An order placed through the reseller's link, as her order page does. */
async function placeOrder(request: APIRequestContext, link: string, lines: Lines, note = ""): Promise<number> {
  const placed = await request.post(`${resellerApi(link)}/orders`, {
    data: { idempotencyKey: randomUUID(), lines: await lineBodies(request, lines), note },
  });
  expect(placed.status()).toBe(201);
  return (await placed.json()).id;
}

/** Ordinary data: two products, Aling Rosa, and one order of 10 pack and 150 kg placed through her link. */
async function ordinaryPhoneBusiness(request: APIRequestContext, note = ""): Promise<{ link: string; orderId: number }> {
  const [link] = await freshBusiness(request, {
    products: [
      ["Longganisa Hamonado", "pack", 120],
      ["Tocino", "kg", 320],
    ],
    resellers: [["Aling Rosa", "0917 123 4567"]],
  });
  return { link, orderId: await placeOrder(request, link, ORDINARY_LINES, note) };
}

async function confirmOrder(request: APIRequestContext, orderId: number) {
  expect((await request.post(`${API}/orders/${orderId}/confirm`, { headers: OWNER })).status()).toBe(200);
}

/** Fails with the page's width when the page scrolls sideways. */
async function expectFits(page: Page, what: string) {
  const { scrollWidth, clientWidth } = await page.evaluate(() => ({
    scrollWidth: document.documentElement.scrollWidth,
    clientWidth: document.documentElement.clientWidth,
  }));
  expect(scrollWidth, `${what} is ${scrollWidth} px wide on a ${clientWidth} px screen`).toBeLessThanOrEqual(clientWidth);
}

/** Fails when any part of the control is outside the screen. */
async function expectInView(control: Locator, what: string) {
  const box = await control.boundingBox();
  expect(box, `${what} is not on the page`).not.toBeNull();
  expect(box!.x, `${what} starts at ${box!.x}`).toBeGreaterThanOrEqual(0);
  expect(box!.x + box!.width, `${what} ends at ${box!.x + box!.width}`).toBeLessThanOrEqual(PHONE);
}

/** The first match that is on screen. Below 900 px a list is in the page twice: a table that is hidden, and cards. */
const visibleText = (page: Page, text: string) => page.getByText(text).filter({ visible: true }).first();

test("phone: Orders fits 390 px, with an order and on a date with none", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!, PHONE);

  await page.goto("/orders");
  await expect(page.getByRole("listitem").filter({ hasText: "#1 · Aling Rosa" })).toBeVisible();
  await expectFits(page, "Orders with an order");

  await page.goto("/orders?date=2020-01-01");
  await expect(page.getByRole("heading", { name: /^No orders for / })).toBeVisible();
  await expectFits(page, "Orders on a date with none");
});

test("phone: Production run fits 390 px, with a confirmed order and on a date with none", async ({ browser, baseURL, request }) => {
  const { orderId } = await ordinaryPhoneBusiness(request);
  await confirmOrder(request, orderId);
  const page = await signedIn(browser, baseURL!, PHONE);

  await page.goto("/production-run");
  await expect(page.getByRole("row", { name: /Tocino kg 150 1/ })).toBeVisible();
  await expectFits(page, "Production run with a confirmed order");

  await page.goto("/production-run?date=2020-01-01");
  await expect(page.getByRole("heading", { name: /^Nothing to make for / })).toBeVisible();
  await expectFits(page, "Production run on a date with none");
});

test("phone: the delivery date picker keeps both arrows, the date and the date input in view", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!, PHONE);

  // The month is matched by its first three letters: en-GB spells September "Sep" or "Sept" by ICU version.
  const date = (p: Page) => p.getByText(/^Wed, 30 Sep/);
  for (const path of ["/orders?date=2026-09-30", "/production-run?date=2026-09-30"]) {
    await page.goto(path);
    const previous = page.getByRole("button", { name: "Previous delivery day" });
    const next = page.getByRole("button", { name: "Next delivery day" });
    await expect(date(page)).toBeVisible();
    await expectInView(previous, `${path}: the previous arrow`);
    await expectInView(next, `${path}: the next arrow`);
    await expectInView(date(page), `${path}: the date`);
    await expectInView(page.getByLabel("Choose a delivery date"), `${path}: the date input`);
    expect((await previous.boundingBox())!.y, `${path}: the arrows are on different lines`).toBe((await next.boundingBox())!.y);
    const label = await page.getByText("Delivery date", { exact: true }).boundingBox();
    expect(label!.height, `${path}: the label "Delivery date" is ${label!.height} px tall`).toBeLessThanOrEqual(44);
  }
});

async function deliverOrder(request: APIRequestContext, orderId: number) {
  const delivered = await request.post(`${API}/orders/${orderId}/deliver`, { headers: OWNER, data: { paid: false } });
  expect(delivered.status()).toBe(200);
}

type Received = [productName: string, received: number][];

/** A short-delivery report, filed by the owner, or by the reseller when her order link is given. */
async function fileReport(request: APIRequestContext, orderId: number, received: Received, note: string, link?: string) {
  const lines = await Promise.all(
    received.map(async ([name, receivedQuantity]) => ({ sellingUnitId: await baseUnitOf(request, name), receivedQuantity })),
  );
  const filed = link
    ? await request.post(`${resellerApi(link)}/orders/${orderId}/discrepancy`, { data: { idempotencyKey: randomUUID(), note, lines } })
    : await request.post(`${API}/orders/${orderId}/discrepancy`, { headers: OWNER, data: { idempotencyKey: randomUUID(), note, lines } });
  expect(filed.status()).toBe(201);
}

/** A draft quote for the first reseller. */
async function draftQuote(request: APIRequestContext, lines: Lines = ORDINARY_LINES): Promise<number> {
  const resellers = (await (await request.get(`${API}/resellers`, { headers: OWNER })).json()).items as { id: number }[];
  const made = await request.post(`${API}/quotes`, {
    headers: OWNER,
    data: { resellerId: resellers[0].id, expiresOn: "2099-12-31", lines: await lineBodies(request, lines) },
  });
  expect(made.status()).toBe(201);
  return (await made.json()).id;
}

test("phone: Order detail and Quote detail fit 390 px with ordinary data", async ({ browser, baseURL, request }) => {
  const { orderId } = await ordinaryPhoneBusiness(request);
  await confirmOrder(request, orderId);
  const page = await signedIn(browser, baseURL!, PHONE);

  await page.goto(`/orders/${orderId}`);
  await expect(page.getByRole("columnheader", { name: "Line total" })).toBeVisible();
  await expectFits(page, "Order detail, confirmed");

  await deliverOrder(request, orderId);
  await page.goto(`/orders/${orderId}`);
  await page.getByRole("button", { name: "Report a short delivery" }).click();
  await expect(page.getByRole("dialog", { name: "Report a short delivery" })).toBeVisible();
  await expectFits(page, "Order detail, delivered, with the report form open");

  await fileReport(request, orderId, [["Longganisa Hamonado", 8]], "2 packs were crushed");
  await page.goto(`/orders/${orderId}`);
  await expect(page.getByRole("region", { name: "Delivery report" })).toBeVisible();
  await expectFits(page, "Order detail, delivered, with a report filed");

  await page.goto(`/quotes/${await draftQuote(request)}`);
  await expect(page.getByRole("columnheader", { name: "Line total" })).toBeVisible();
  await expectFits(page, "Quote detail, a draft");
});

test("phone: the Line total column is in view and the lines table needs no scrolling", async ({ browser, baseURL, request }) => {
  const { orderId } = await ordinaryPhoneBusiness(request);
  await confirmOrder(request, orderId);
  const quoteId = await draftQuote(request);
  const page = await signedIn(browser, baseURL!, PHONE);

  for (const path of [`/orders/${orderId}`, `/quotes/${quoteId}`]) {
    await page.goto(path);
    const total = page.getByRole("columnheader", { name: "Line total" });
    await expect(total).toBeVisible();
    await expectInView(total, `${path}: the Line total header`);
    await expectInView(page.getByRole("cell", { name: "₱48,000.00" }).first(), `${path}: the 150 kg line total`);

    // The table's wrapper is the backstop for what does not fit; with ordinary data it stays unused.
    const wrapper = page.getByRole("table").first().locator("xpath=..");
    const scrolls = await wrapper.evaluate((el) => ({ scrollWidth: el.scrollWidth, clientWidth: el.clientWidth }));
    expect(scrolls.scrollWidth, `${path}: the lines table scrolls inside its box`).toBeLessThanOrEqual(scrolls.clientWidth);

    // Wrapping text mid-word must not be what makes the table fit.
    const wrap = await page.getByRole("table").first().getByRole("cell").first().evaluate((el) => getComputedStyle(el).overflowWrap);
    expect(wrap, `${path}: a lines-table cell breaks words with overflow-wrap`).toBe("normal");
  }
});

/** Text a person can type that has no place to wrap, as long as the API accepts. */
const unbroken = (letter: string, length: number) => letter.repeat(length);

test("phone: a reseller's notes without a space do not widen Order detail or Delivery reports", async ({ browser, baseURL, request }) => {
  const orderNote = unbroken("N", 500);
  const reportNote = unbroken("R", 500);
  const { link, orderId } = await ordinaryPhoneBusiness(request, orderNote);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  await fileReport(request, orderId, [["Longganisa Hamonado", 8]], reportNote, link);
  const page = await signedIn(browser, baseURL!, PHONE);

  await page.goto(`/orders/${orderId}`);
  await expect(page.getByText(orderNote)).toBeVisible();
  await expect(page.getByText(reportNote)).toBeVisible();
  await expectFits(page, "Order detail with a 500-character order note and report note");
  await expectInView(page.getByRole("button", { name: "Record payment" }), "Order detail: Record payment");

  await page.goto("/discrepancies");
  await expect(page.getByRole("heading", { name: "Delivery reports", level: 1 })).toBeVisible();
  await expect(visibleText(page, "Aling Rosa")).toBeVisible();
  await expectFits(page, "Delivery reports with a report on that order");
});

test("phone: names of 80 characters without a space and the largest price do not widen any dashboard page", async ({ browser, baseURL, request }) => {
  const product = unbroken("P", 80);
  const reseller = unbroken("R", 80);
  const tier = unbroken("T", 80);
  const [link] = await freshBusiness(request, {
    products: [[product, "pack", 9999999999.99]],
    resellers: [[reseller, "0917 123 4567"]],
  });
  const tierId = ((await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: tier } })).json()) as { id: number }).id;
  const productId = await productIdOf(request, product);
  expect((await putTierPrice(request, productId, tierId, 9999999999.5)).status()).toBe(200);

  // One order stays confirmed for the production run; the other is delivered and short, for the report.
  const confirmed = await placeOrder(request, link, [[product, 1]]);
  const reported = await placeOrder(request, link, [[product, 1]]);
  await confirmOrder(request, confirmed);
  await confirmOrder(request, reported);
  await deliverOrder(request, reported);
  await fileReport(request, reported, [[product, 0]], "Nothing arrived");
  const resellerId = ((await (await request.get(`${API}/resellers`, { headers: OWNER })).json()).items as { id: number }[])[0].id;
  expect((await request.put(`${API}/resellers/${resellerId}/price-tier`, { headers: OWNER, data: { priceTierId: tierId } })).status()).toBe(200);
  const quoteId = await draftQuote(request, [[product, 1]]);
  const page = await signedIn(browser, baseURL!, PHONE);

  const seen = (text: string) => visibleText(page, text);
  const pages: [path: string, ready: Locator][] = [
    ["/orders", seen(reseller)],
    [`/orders/${reported}`, page.getByRole("columnheader", { name: "Line total" })],
    ["/production-run", page.getByRole("columnheader", { name: "Quantity" })],
    ["/quotes", seen(reseller)],
    ["/quotes/new", seen(product)],
    [`/quotes/${quoteId}`, page.getByRole("columnheader", { name: "Line total" })],
    ["/discrepancies", seen(reseller)],
    ["/resellers", seen(reseller)],
    ["/products", seen(product)],
    ["/price-tiers", seen(tier)],
    [`/price-tiers/${tierId}`, seen(product)],
  ];
  for (const [path, ready] of pages) {
    await page.goto(path);
    await expect(ready, `${path} did not show`).toBeVisible();
    await expectFits(page, path);
  }
});

test("phone: Quotes, New quote and Delivery reports fit 390 px with ordinary data", async ({ browser, baseURL, request }) => {
  const { orderId } = await ordinaryPhoneBusiness(request);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  await fileReport(request, orderId, [["Longganisa Hamonado", 8]], "2 packs were crushed");
  await draftQuote(request);
  const page = await signedIn(browser, baseURL!, PHONE);

  for (const [path, text] of [
    ["/quotes", "Aling Rosa"],
    ["/quotes/new", "Longganisa Hamonado"],
    ["/discrepancies", "Aling Rosa"],
  ]) {
    await page.goto(path);
    await expect(visibleText(page, text), `${path} did not show`).toBeVisible();
    await expectFits(page, path);
  }
});

test("phone: the printout of the production run keeps its padding and does not scroll", async ({ browser, baseURL, request }) => {
  const { orderId } = await ordinaryPhoneBusiness(request);
  await confirmOrder(request, orderId);
  const page = await signedIn(browser, baseURL!, PHONE);

  await page.goto("/production-run");
  await expect(page.getByRole("cell", { name: "Tocino" })).toBeVisible();
  // A4 is narrower than 900 px, so a phone rule that is not limited to screens would match the printout.
  await page.emulateMedia({ media: "print" });
  const cell = page.getByRole("cell", { name: "Tocino" });
  const padding = await cell.evaluate((el) => `${getComputedStyle(el).paddingLeft} ${getComputedStyle(el).paddingRight}`);
  expect(padding, "a production run cell in print has the phone padding").toBe("12px 12px");
  const overflow = await page.getByRole("table").first().locator("xpath=..").evaluate((el) => getComputedStyle(el).overflowX);
  expect(overflow, "the production run's table wrapper clips in print").toBe("visible");
});

test("minimum order: the owner sets one on Products, the reseller sees it, an order under it is refused and one at it is placed", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, {
    products: [["Longganisa Hamonado", "pack", 120]],
    resellers: [["Aling Rosa", "0917 123 4567"]],
  });
  // The orders below are tallied by delivery date, which the fake works out from Manila's date:
  // pin it to 10:00 on a Wednesday so a run cannot cross midnight between two orders.
  expect((await request.post(`${API}/__now`, { data: { at: "2026-12-02T02:00:00Z" } })).status()).toBe(204);
  const owner = await signedIn(browser, baseURL!);
  await owner.goto("/products");

  // Added with a minimum: a fourth decimal is refused under the field, with nothing sent.
  await owner.getByRole("button", { name: "Add product" }).first().click();
  const dialog = owner.getByRole("dialog", { name: "Add product" });
  await dialog.getByLabel("Name").fill("Tocino");
  await dialog.getByLabel("Unit").selectOption("kg");
  await dialog.getByLabel("Price").fill("320");
  await dialog.getByLabel("Minimum per delivery date").fill("1.2345");
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  await expect(dialog.getByText("Enter a number from 0 to 9999, with up to 3 decimals")).toBeVisible();
  await dialog.getByLabel("Minimum per delivery date").fill("5");
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  // The cards hold an editor too (hidden at this width), so the table scopes the locators.
  const table = owner.getByRole("table");
  await expect(table.getByRole("row", { name: /Tocino/ }).getByRole("button", { name: "5 kg" })).toBeVisible();

  // Set from its row: no minimum reads "None", a fraction of a pack is refused, a whole number is saved.
  const hamonado = table.getByRole("row", { name: /Longganisa Hamonado/ });
  await hamonado.getByRole("button", { name: "None" }).click();
  await table.getByLabel("Minimum of Longganisa Hamonado").fill("2.5");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(table.getByText("Enter a whole number from 0 to 9999")).toBeVisible();
  await table.getByLabel("Minimum of Longganisa Hamonado").fill("12");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(hamonado.getByRole("button", { name: "12 pack" })).toBeVisible();

  // Saving another field keeps the minimum, and it is still there after a reload.
  await hamonado.getByRole("button", { name: "₱120.00" }).click();
  await table.getByLabel("Price of Longganisa Hamonado").fill("125");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(hamonado.getByRole("button", { name: "₱125.00" })).toBeVisible();
  await owner.reload();
  await expect(owner.getByRole("table").getByRole("row", { name: /Longganisa Hamonado/ }).getByRole("button", { name: "12 pack" })).toBeVisible();

  const context = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  await page.goto(link);
  await expect(page.getByText("Delivery on Thu, 3 Dec")).toBeVisible();
  await expect(page.getByText("kg · ₱320.00 · minimum 5 kg per delivery date")).toBeVisible();
  await expect(page.getByText("pack · ₱125.00 · minimum 12 pack per delivery date")).toBeVisible();
  await expect(page.getByText("already ordered")).toHaveCount(0);

  // Under the minimum: refused with the reason, the typed quantity kept, and no order made.
  await page.getByLabel("Quantity of Tocino").fill("3");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("alert")).toContainText(/Tocino has a minimum of 5 kg per delivery date; this order brings you to 3 kg for 2026-12-03\./);
  await expect(page.getByLabel("Quantity of Tocino")).toHaveValue("3");
  expect((await (await request.get(`${API}/orders`, { headers: OWNER })).json()).items).toEqual([]);

  // At the minimum: placed. Then the price list says what is ordered, and a small top-up goes through.
  await page.getByLabel("Quantity of Tocino").fill("5");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await page.goto(link);
  await expect(page.getByText("5 kg already ordered")).toBeVisible();
  await page.getByLabel("Quantity of Tocino").fill("0.5");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: "Order #2 placed" })).toBeVisible();
  await page.goto(link);
  await expect(page.getByText("5.5 kg already ordered")).toBeVisible();
  await context.close();
});

test("ordering hours: the owner sets hours and closed days on Settings, and the reseller's page follows the clock", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, {
    products: [["Longganisa Hamonado", "pack", 120]],
    resellers: [["Aling Rosa", "0917 123 4567"]],
  });
  // Wednesday 2 Dec 2026, 10:00 in Manila. The fake reads this instant until the next reset.
  const pin = async (at: string) => expect((await request.post(`${API}/__now`, { data: { at } })).status()).toBe(204);
  await pin("2026-12-02T02:00:00Z");
  const owner = await signedIn(browser, baseURL!);
  await owner.goto("/settings");
  const hours = owner.getByRole("region", { name: "Ordering hours" });
  await expect(hours.getByText("Open all day, every day")).toBeVisible();

  // A start without an end, and an end that is not after the start, are refused under the field.
  await hours.getByLabel("Opens at").fill("08:00");
  await hours.getByRole("button", { name: "Save hours" }).click();
  await expect(hours.getByText("Enter both a start and an end time, or neither")).toBeVisible();
  await hours.getByLabel("Closes at").fill("07:00");
  await hours.getByRole("button", { name: "Save hours" }).click();
  await expect(hours.getByText("Use an end time after the start time")).toBeVisible();
  await expect(hours.getByText("Open all day, every day")).toBeVisible();

  // Closing every day is refused; closing the weekend is saved and shown.
  await hours.getByLabel("Closes at").fill("17:00");
  const closed = hours.getByRole("group", { name: "Closed days" });
  for (const day of ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]) await closed.getByLabel(day).check();
  await hours.getByRole("button", { name: "Save hours" }).click();
  await expect(hours.getByText("Leave at least one day open")).toBeVisible();
  for (const day of ["Mon", "Tue", "Wed", "Thu", "Fri"]) await closed.getByLabel(day).uncheck();
  await hours.getByRole("button", { name: "Save hours" }).click();
  await expect(hours.getByText("Open 8:00 AM to 5:00 PM, closed Sat, Sun")).toBeVisible();
  await expect(hours.getByText("Saved")).toBeVisible();

  // A reload shows what was saved, and saving the delivery settings keeps it.
  await owner.reload();
  await expect(owner.getByRole("region", { name: "Ordering hours" }).getByText("Open 8:00 AM to 5:00 PM, closed Sat, Sun")).toBeVisible();
  await expect(owner.getByLabel("Opens at")).toHaveValue("08:00");
  await expect(owner.getByLabel("Closes at")).toHaveValue("17:00");
  await expect(owner.getByRole("group", { name: "Closed days" }).getByLabel("Sat")).toBeChecked();
  await expect(owner.getByRole("group", { name: "Closed days" }).getByLabel("Mon")).not.toBeChecked();
  await owner.getByRole("button", { name: "Save", exact: true }).click();
  await expect(owner.getByText("Saved", { exact: true }).first()).toBeVisible();
  await owner.reload();
  await expect(owner.getByText("Open 8:00 AM to 5:00 PM, closed Sat, Sun")).toBeVisible();

  const context = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  // Inside the hours: open, and it says when ordering closes today.
  await page.goto(link);
  await expect(page.getByText("Order by 5:00 PM today.")).toBeVisible();
  await expect(page.getByText("Ordering is closed")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Place order" })).toBeEnabled();

  // After the end: closed until tomorrow at the start, the form is disabled, and a direct post is refused.
  await pin("2026-12-02T10:00:00Z");
  await page.goto(link);
  await expect(page.getByText("Ordering is closed. It opens Thu, 3 Dec at 8:00 AM.")).toBeVisible();
  await expect(page.getByRole("button", { name: "Place order" })).toBeDisabled();
  await expect(page.getByLabel("Quantity of Longganisa Hamonado")).toBeDisabled();
  await expect(page.getByLabel("Note for your supplier (optional)")).toBeDisabled();
  await expect(page.getByText("Longganisa Hamonado")).toBeVisible();
  const token = link.split("/order/")[1];
  const direct = await request.post(`${API}/order/${token}/orders`, {
    data: { lines: await lineBodies(request, [["Longganisa Hamonado", 1]]), idempotencyKey: randomUUID() },
  });
  expect(direct.status()).toBe(422);
  expect((await direct.json()).detail).toBe("Ordering is closed");

  // On a closed day: Saturday evening opens on Monday.
  await pin("2026-12-05T10:00:00Z");
  await page.goto(link);
  await expect(page.getByText("Ordering is closed. It opens Mon, 7 Dec at 8:00 AM.")).toBeVisible();

  // The page was open when the form was loaded; ordering closed before it was sent.
  await pin("2026-12-02T08:59:00Z");
  await page.goto(link);
  await expect(page.getByRole("button", { name: "Place order" })).toBeEnabled();
  await page.getByLabel("Quantity of Longganisa Hamonado").fill("2");
  await pin("2026-12-02T10:00:00Z");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("alert")).toContainText("Ordering is closed. Your order was not placed.");
  await expect(page.getByText("Ordering is closed. It opens Thu, 3 Dec at 8:00 AM.")).toBeVisible();
  await expect(page.getByLabel("Quantity of Longganisa Hamonado")).toHaveValue("2");
  expect((await (await request.get(`${API}/orders`, { headers: OWNER })).json()).items).toEqual([]);

  // Reopened fully, the same page takes the order.
  await owner.getByLabel("Opens at").fill("");
  await owner.getByLabel("Closes at").fill("");
  for (const day of ["Sat", "Sun"]) await owner.getByRole("group", { name: "Closed days" }).getByLabel(day).uncheck();
  await owner.getByRole("button", { name: "Save hours" }).click();
  await expect(owner.getByText("Open all day, every day")).toBeVisible();
  await page.goto(link);
  await page.getByLabel("Quantity of Longganisa Hamonado").fill("2");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await context.close();
});

// A quote's last day is judged by the clock a test pins (E2E1), as the API judges it by its Clock.
// 2099-06-14T16:00:00Z is 00:00 on 15 June 2099 in Manila: a day this far ahead does not go stale.
const MIDNIGHT_15_JUNE_2099 = "2099-06-14T16:00:00Z";
const QUOTE_SEED: Seed = { products: [["Longganisa Hamonado", "pack", 120]], resellers: [["Aling Rosa", "0917 123 4567"]] };

/** A new quote for the first reseller, for one pack, that expires on the given day. */
async function quoteExpiringOn(request: APIRequestContext, expiresOn: string) {
  const resellers = (await (await request.get(`${API}/resellers`, { headers: OWNER })).json()).items as { id: number }[];
  return request.post(`${API}/quotes`, {
    headers: OWNER,
    data: { resellerId: resellers[0].id, expiresOn, lines: await lineBodies(request, [["Longganisa Hamonado", 1]]) },
  });
}

test("quote clock: a new quote's last day is judged by the pinned clock", async ({ request }) => {
  await freshBusiness(request, QUOTE_SEED);
  expect((await request.post(`${API}/__now`, { data: { at: MIDNIGHT_15_JUNE_2099 } })).status()).toBe(204);

  const yesterday = await quoteExpiringOn(request, "2099-06-14");
  expect(yesterday.status()).toBe(422);
  expect((await yesterday.json()).errors).toEqual({ expiresOn: "Choose today or a later day" });

  const today = await quoteExpiringOn(request, "2099-06-15");
  expect(today.status()).toBe(201);
  const sent = await request.post(`${API}/quotes/${(await today.json()).id}/send`, { headers: OWNER });
  expect(sent.status()).toBe(200);
  expect((await sent.json()).status).toBe("sent");
});

test("quote clock: a sent quote expires by the pinned clock", async ({ request }) => {
  const [link] = await freshBusiness(request, QUOTE_SEED);
  const pin = async (at: string) => expect((await request.post(`${API}/__now`, { data: { at } })).status()).toBe(204);
  await pin(MIDNIGHT_15_JUNE_2099);
  const made = await quoteExpiringOn(request, "2099-06-15");
  expect(made.status()).toBe(201);
  const id = (await made.json()).id;
  expect((await request.post(`${API}/quotes/${id}/send`, { headers: OWNER })).status()).toBe(200);

  // 00:00 on 16 June 2099 in Manila: the day after its last day.
  await pin("2099-06-15T16:00:00Z");
  expect((await (await request.get(`${API}/quotes/${id}`, { headers: OWNER })).json()).status).toBe("expired");
  const accepted = await request.post(`${resellerApi(link)}/quotes/${id}/accept`, { data: { idempotencyKey: randomUUID() } });
  expect(accepted.status()).toBe(409);
  expect((await accepted.json()).detail).toBe("Quote is now expired");
});

// Search and paging (PI4). The fake API answers pages as the real one does: 50 rows unless asked for
// fewer, a cursor while rows remain, and q as a case-insensitive substring of the name.
const NAMES = Array.from({ length: 51 }, (_, i) => `Item ${String(i + 1).padStart(2, "0")}`);

test("products: a page is 50 rows, Load more reads the 51st, and an inline save keeps all 51", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: NAMES.map((name, i) => [name, "pack", 10 + i]) });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  // The cards hold the same rows (hidden at this width), so the table scopes the locators.
  const table = page.getByRole("table");
  await expect(table.getByRole("row")).toHaveCount(51); // the header and 50 products
  await expect(table.getByRole("cell", { name: "Item 50" })).toBeVisible();
  await expect(table.getByRole("cell", { name: "Item 51" })).toHaveCount(0);

  await page.getByRole("button", { name: "Load more" }).click();
  await expect(table.getByRole("cell", { name: "Item 51" })).toBeVisible();
  await expect(table.getByRole("row")).toHaveCount(52);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);

  await table.getByRole("row", { name: /Item 51/ }).getByRole("button", { name: "₱60.00" }).click();
  await table.getByLabel("Price of Item 51").fill("65");
  await table.getByLabel("Price of Item 51").press("Enter");
  await expect(table.getByRole("row", { name: /Item 51/ }).getByRole("button", { name: "₱65.00" })).toBeVisible();
  // The save reloads the rows the page holds, and does not fall back to the first 50.
  await expect(table.getByRole("row")).toHaveCount(52);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);
});

test("products: after Load more, a search and Clear start again from one page of 50", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: NAMES.map((name, i) => [name, "pack", 10 + i]) });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  const table = page.getByRole("table");
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(table.getByRole("row")).toHaveCount(52);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);

  const search = page.getByRole("search");
  await search.getByLabel("Search products").fill("Item 5");
  await search.getByRole("button", { name: "Search" }).click();
  await expect(table.getByRole("row")).toHaveCount(3); // Item 50 and Item 51
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);

  // The 100 rows asked for before the search are forgotten: the full list is 50 rows and Load more.
  await search.getByRole("button", { name: "Clear" }).click();
  await expect(table.getByRole("row")).toHaveCount(51);
  await expect(table.getByRole("cell", { name: "Item 51" })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Load more" })).toBeVisible();
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(table.getByRole("row")).toHaveCount(52);
});

test("products: search by name keeps the address, shows markup as text, and Clear brings the list back", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, {
    products: [
      ["Tocino", "kg", 320],
      ["Pork TOCINO", "kg", 340],
      ["Longganisa Hamonado", "pack", 120],
    ],
  });
  const page = await signedIn(browser, baseURL!);
  page.on("dialog", () => {
    throw new Error("the search text ran as script");
  });
  await page.goto("/products");
  const table = page.getByRole("table");
  await expect(table.getByRole("row")).toHaveCount(4);

  const search = page.getByRole("search");
  const asked = page.waitForRequest((r) => r.url().includes("/api/products?") && new URL(r.url()).searchParams.get("q") === "toc");
  await search.getByLabel("Search products").fill("toc");
  await search.getByRole("button", { name: "Search" }).click();
  await asked;
  await expect(table.getByRole("row")).toHaveCount(3);
  await expect(table.getByRole("cell", { name: "Pork TOCINO" })).toBeVisible();
  await expect(table.getByRole("cell", { name: "Longganisa Hamonado" })).toHaveCount(0);
  await expect(page).toHaveURL(/\/products$/);

  const markup = "<img src=x onerror=alert(1)>";
  await search.getByLabel("Search products").fill(markup);
  await search.getByLabel("Search products").press("Enter");
  await expect(page.getByText(`No products match “${markup}”.`)).toBeVisible();
  await expect(page.locator("img[src='x']")).toHaveCount(0);
  await expect(page).toHaveURL(/\/products$/);

  await search.getByRole("button", { name: "Clear" }).click();
  await expect(table.getByRole("row")).toHaveCount(4);
  await expect(search.getByLabel("Search products")).toHaveValue("");
  await expect(page).toHaveURL(/\/products$/);
});

// A list answer that is slow or lost. The page must describe the rows it holds under the search
// they were read for, never under the one just typed (UI design 6.6 and 6.7: "No products yet" is
// for a list with nothing in it).
function listRequests(path: "products" | "resellers" | "orders" | "quotes") {
  return new RegExp(`/api/${path}\\?`);
}

/** Holds each list request for `path` until `release` is called. */
async function holdList(page: Page, path: "products" | "resellers" | "orders" | "quotes") {
  let arrive!: () => void;
  let open!: () => void;
  const arrived = new Promise<void>((resolve) => (arrive = resolve));
  const gate = new Promise<void>((resolve) => (open = resolve));
  await page.route(listRequests(path), async (route) => {
    arrive();
    await gate;
    await route.continue();
  });
  return { arrived, release: open };
}

/** Fails each list request for `path` until `stopFailing` is called. */
async function failList(page: Page, path: "products" | "resellers" | "orders" | "quotes") {
  await page.route(listRequests(path), (route) => route.abort());
  return () => page.unroute(listRequests(path));
}

async function search(page: Page, label: string, text: string) {
  const box = page.getByRole("search");
  await box.getByLabel(label).fill(text);
  await box.getByRole("button", { name: "Search" }).click();
}

test("products: Clear after a search with no match, while the list reloads or fails, never says there are no products", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: [["Tocino", "kg", 320], ["Ham", "kg", 400]] });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  const table = page.getByRole("table");
  await search(page, "Search products", "zzz");
  await expect(page.getByText("No products match “zzz”.")).toBeVisible();

  const held = await holdList(page, "products");
  await page.getByRole("search").getByRole("button", { name: "Clear" }).click();
  await held.arrived;
  await expect(page.getByText("No products yet")).toHaveCount(0);
  await expect(page.getByRole("search")).toBeVisible();
  held.release();
  await expect(table.getByRole("row")).toHaveCount(3);
  await page.unroute(listRequests("products"));

  await search(page, "Search products", "zzz");
  await expect(page.getByText("No products match “zzz”.")).toBeVisible();
  const stopFailing = await failList(page, "products");
  await page.getByRole("search").getByRole("button", { name: "Clear" }).click();
  await expect(page.getByText("Could not load products, try again")).toBeVisible();
  await expect(page.getByText("No products yet")).toHaveCount(0);
  await expect(page.getByRole("search")).toBeVisible();
  await stopFailing();
  await search(page, "Search products", "toc");
  await expect(table.getByRole("cell", { name: "Tocino" })).toBeVisible();
});

test("products: from a search with no match, a new search is not answered in the old words", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: [["Tocino", "kg", 320], ["Ham", "kg", 400]] });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await search(page, "Search products", "zzz");
  await expect(page.getByText("No products match “zzz”.")).toBeVisible();

  const held = await holdList(page, "products");
  await search(page, "Search products", "toc");
  await held.arrived;
  await expect(page.getByText(/No products match/)).toHaveCount(0);
  held.release();
  await expect(page.getByRole("table").getByRole("cell", { name: "Tocino" })).toBeVisible();
  await expect(page.getByText(/No products match/)).toHaveCount(0);
});

test("products: a search that fails does not leave the rows of the last search on screen", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: [["Tocino", "kg", 320], ["Ham", "kg", 400]] });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  const table = page.getByRole("table");
  await expect(table.getByRole("cell", { name: "Ham" })).toBeVisible();

  const stopFailing = await failList(page, "products");
  await search(page, "Search products", "toc");
  await expect(page.getByText("Could not load products, try again")).toBeVisible();
  await expect(page.getByRole("cell", { name: "Ham" })).toHaveCount(0);
  await expect(page.getByRole("search")).toBeVisible();
  await stopFailing();
  await search(page, "Search products", "toc");
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(table.getByRole("cell", { name: "Tocino" })).toBeVisible();
  await expect(table.getByRole("cell", { name: "Ham" })).toHaveCount(0);
});

test("resellers: Clear after a search with no match, while the list reloads or fails, never says there are no resellers", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { resellers: [["Aling Rosa", "0917 123 4567"], ["Mila", "0917 123 4568"]] });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  const table = page.getByRole("table");
  await search(page, "Search resellers", "zzz");
  await expect(page.getByText("No resellers match “zzz”.")).toBeVisible();

  const held = await holdList(page, "resellers");
  await page.getByRole("search").getByRole("button", { name: "Clear" }).click();
  await held.arrived;
  await expect(page.getByText("No resellers yet")).toHaveCount(0);
  await expect(page.getByRole("search")).toBeVisible();
  held.release();
  await expect(table.getByRole("row")).toHaveCount(3);
  await page.unroute(listRequests("resellers"));

  await search(page, "Search resellers", "zzz");
  await expect(page.getByText("No resellers match “zzz”.")).toBeVisible();
  const stopFailing = await failList(page, "resellers");
  await page.getByRole("search").getByRole("button", { name: "Clear" }).click();
  await expect(page.getByText("Could not load resellers, try again")).toBeVisible();
  await expect(page.getByText("No resellers yet")).toHaveCount(0);
  await expect(page.getByRole("search")).toBeVisible();
  await stopFailing();
  await search(page, "Search resellers", "rosa");
  await expect(table.getByRole("cell", { name: "Aling Rosa" })).toBeVisible();
});

const pad = (n: number, width = 2) => String(n).padStart(width, "0");
const RESELLERS: [string, string][] = Array.from({ length: 51 }, (_, i) => [`Reseller ${pad(i + 1)}`, `0917 000 0${pad(i + 1, 3)}`]);
const ITEMS: [name: string, unit: "pack", price: number][] = NAMES.map((name, i) => [name, "pack", 10 + i]);

test("resellers: a page is 50 rows, Load more reads the 51st, a search finds by name, and adding one reveals its link", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { resellers: [["Aling Rosa", "0917 123 4567"], ...RESELLERS.slice(0, 50)] });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  const table = page.getByRole("table");
  await expect(table.getByRole("row")).toHaveCount(51); // the header and 50 resellers, by name
  await expect(table.getByRole("cell", { name: "Aling Rosa" })).toBeVisible();
  await expect(table.getByRole("cell", { name: "Reseller 50" })).toHaveCount(0);
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(table.getByRole("cell", { name: "Reseller 50" })).toBeVisible();
  await expect(table.getByRole("row")).toHaveCount(52);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);

  const search = page.getByRole("search");
  await search.getByLabel("Search resellers").fill("ROSA");
  await search.getByRole("button", { name: "Search" }).click();
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(table.getByRole("cell", { name: "Aling Rosa" })).toBeVisible();
  // A mobile number is not searched, so it finds nobody.
  await search.getByLabel("Search resellers").fill("0917 123 4567");
  await search.getByRole("button", { name: "Search" }).click();
  await expect(page.getByText("No resellers match “0917 123 4567”.")).toBeVisible();
  await search.getByRole("button", { name: "Clear" }).click();
  await expect(table.getByRole("row")).toHaveCount(51);
  await expect(page).toHaveURL(/\/resellers$/);

  await page.getByRole("button", { name: "Add reseller" }).first().click();
  const add = page.getByRole("dialog", { name: "Add reseller" });
  await add.getByLabel("Name").fill("Zeny");
  await add.getByLabel("Mobile number").fill("0918 765 4321");
  await add.getByRole("button", { name: "Add", exact: true }).click();
  const reveal = page.getByRole("dialog", { name: "Send this link to Zeny" });
  await expect(reveal.getByText("Anyone with the link can order as Zeny.")).toBeVisible();
  await expect(reveal.locator("div", { hasText: "/order/" }).last()).toHaveText(/\/order\/[A-Za-z0-9_-]{22}$/);
});

test("the other readers see past the first page: New quote, Order detail, Quote detail and Price tiers", async ({ browser, baseURL, request }) => {
  const links = await freshBusiness(request, { products: ITEMS, resellers: RESELLERS });
  expect((await request.post(`${API}/__now`, { data: { at: "2026-12-02T02:00:00Z" } })).status()).toBe(204);
  const last = RESELLERS[50];
  const found = await (await request.get(`${API}/resellers?q=${encodeURIComponent(last[0])}`, { headers: OWNER })).json();
  const reseller = found.items[0];
  const products = (await (await request.get(`${API}/products?limit=200`, { headers: OWNER })).json()).items as { sellingUnits: { id: number }[] }[];
  const token = links[50].split("/").pop();
  const placed = await request.post(`${API}/order/${token}/orders`, {
    data: { lines: [{ sellingUnitId: products[0].sellingUnits[0].id, quantity: 2 }], note: "", idempotencyKey: randomUUID() },
  });
  expect(placed.status()).toBe(201);
  const order = await placed.json();
  const quote = await (
    await request.post(`${API}/quotes`, {
      headers: OWNER,
      data: { resellerId: reseller.id, expiresOn: "2026-12-20", lines: [{ sellingUnitId: products[1].sellingUnits[0].id, quantity: 3 }] },
    })
  ).json();
  const tier = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Suki" } })).json();
  expect((await request.put(`${API}/resellers/${reseller.id}/price-tier`, { headers: OWNER, data: { priceTierId: tier.id } })).status()).toBe(200);

  const page = await signedIn(browser, baseURL!);
  await page.goto("/quotes/new");
  await expect(page.getByLabel("Quantity of Item 51")).toBeVisible();
  await expect(page.getByLabel("Reseller", { exact: true }).locator("option")).toHaveCount(52); // choose, and 51 resellers
  await expect(page.getByLabel("Reseller", { exact: true }).locator("option", { hasText: "Reseller 51" })).toHaveCount(1);

  await page.goto(`/orders/${order.id}`);
  await expect(page.getByText("0917 000 0051")).toBeVisible();
  await page.goto(`/quotes/${quote.id}`);
  await expect(page.getByText("0917 000 0051")).toBeVisible();

  await page.goto("/price-tiers");
  await expect(page.getByRole("row", { name: /Suki/ }).getByText("1 reseller", { exact: true })).toBeVisible();
});

test("an API from before paging: Products and Resellers show every row with no search and no Load more, and Order detail shows the mobile", async ({ browser, baseURL, request }) => {
  const links = await freshBusiness(request, { products: ITEMS, resellers: RESELLERS });
  expect((await request.post(`${API}/__now`, { data: { at: "2026-12-02T02:00:00Z" } })).status()).toBe(204);
  const products = (await (await request.get(`${API}/products?limit=200`, { headers: OWNER })).json()).items as { sellingUnits: { id: number }[] }[];
  const placed = await request.post(`${API}/order/${links[50].split("/").pop()}/orders`, {
    data: { lines: [{ sellingUnitId: products[0].sellingUnits[0].id, quantity: 2 }], note: "", idempotencyKey: randomUUID() },
  });
  expect(placed.status()).toBe(201);
  const order = await placed.json();
  // From here the fake answers as the older API does: a bare array whatever is asked.
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  expect(Array.isArray(await (await request.get(`${API}/products?limit=1&q=zzz`, { headers: OWNER })).json())).toBe(true);

  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  const table = page.getByRole("table");
  await expect(table.getByRole("row")).toHaveCount(52); // the header and all 51
  await expect(table.getByRole("cell", { name: "Item 51" })).toBeVisible();
  await expect(page.getByRole("search")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);

  await page.goto("/resellers");
  await expect(table.getByRole("row")).toHaveCount(52);
  await expect(table.getByRole("cell", { name: "Reseller 51" })).toBeVisible();
  await expect(page.getByRole("search")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);

  await page.goto(`/orders/${order.id}`);
  await expect(page.getByText("0917 000 0051")).toBeVisible();
});

// Orders, paged and searched (PI4). The chips, the summary line, the navigation count, the date
// Orders opens on and the Production run footer come from GET /orders/counts, not from the rows.
const ONE_LINE: Lines = [["Longganisa Hamonado", 1]];
/** 51 placed orders for one delivery date: #1 to #50 by Aling Rosa, #51 by Mang Tomas. Answers the date. */
async function fiftyOneOrders(request: APIRequestContext): Promise<string> {
  const [rosa, tomas] = await freshBusiness(request, {
    products: [["Longganisa Hamonado", "pack", 120]],
    resellers: [
      ["Aling Rosa", "0917 123 4567"],
      ["Mang Tomas", "0917 765 4321"],
    ],
  });
  for (let i = 0; i < 50; i += 1) await placeOrder(request, rosa, ONE_LINE);
  const last = await placeOrder(request, tomas, ONE_LINE);
  return (await (await request.get(`${API}/orders/${last}`, { headers: OWNER })).json()).deliveryDate;
}

/** The table row of one order, by its number's link. */
const orderRow = (page: Page, number: number) =>
  page.getByRole("table").getByRole("row").filter({ has: page.getByRole("link", { name: `#${number}`, exact: true }) });

test("orders: a page is 50 rows under All 51, Load more reads the 51st, and a Confirm keeps all 51", async ({ browser, baseURL, request }) => {
  const date = await fiftyOneOrders(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/orders?date=${date}`);
  const table = page.getByRole("table");
  await expect(table.getByRole("row")).toHaveCount(51); // the header and 50 orders, placed ones newest first
  await expect(page.getByRole("button", { name: "All 51" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Placed 51" })).toBeVisible();
  await expect(orderRow(page, 51)).toHaveCount(1);
  await expect(orderRow(page, 1)).toHaveCount(0);

  await page.getByRole("button", { name: "Load more" }).click();
  await expect(table.getByRole("row")).toHaveCount(52);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);

  await orderRow(page, 1).getByRole("button", { name: "Confirm" }).click();
  await expect(page.getByRole("status").getByText("Order #1 confirmed")).toBeVisible();
  // The save reloads the rows the page holds, and does not fall back to the first 50.
  await expect(page.getByRole("button", { name: "Confirmed 1" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Placed 50" })).toBeVisible();
  await expect(table.getByRole("row")).toHaveCount(52);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);
  await expect(page.getByText("51 orders · ₱6,120.00")).toBeVisible();
});

test("orders: the Placed chip asks the API for placed orders; a search by reseller or number narrows the rows and not the chips", async ({ browser, baseURL, request }) => {
  const date = await fiftyOneOrders(request);
  await confirmOrder(request, await orderIdOf(request, 51));
  await confirmOrder(request, await orderIdOf(request, 50));
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/orders?date=${date}`);
  const table = page.getByRole("table");
  await expect(page.getByRole("button", { name: "All 51" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Placed 49" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Confirmed 2" })).toBeVisible();
  await expect(table.getByRole("row")).toHaveCount(51); // the header and 50: placed first, then confirmed

  const asked = page.waitForRequest((r) => r.url().includes("/api/orders?") && new URL(r.url()).searchParams.get("status") === "placed");
  await page.getByRole("button", { name: "Placed 49" }).click();
  await asked;
  await expect(page).toHaveURL(/status=placed/);
  await expect(table.getByRole("row")).toHaveCount(50); // the header and 49 placed
  await expect(orderRow(page, 51)).toHaveCount(0);

  await page.getByRole("button", { name: "All 51" }).click();
  await expect(orderRow(page, 51)).toHaveCount(1);
  await search(page, "Search orders", "TOMAS");
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(orderRow(page, 51)).toHaveCount(1);
  await expect(page.getByRole("button", { name: "All 51" })).toBeVisible(); // a search does not change the chips
  await expect(page.getByRole("button", { name: "Placed 49" })).toBeVisible();

  await search(page, "Search orders", "#7");
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(orderRow(page, 7)).toHaveCount(1);
  await expect(page.getByRole("button", { name: "All 51" })).toBeVisible();

  await search(page, "Search orders", "zzz");
  await expect(page.getByText("No orders match “zzz”.")).toBeVisible();
  await expect(page.getByRole("button", { name: "All 51" })).toBeVisible();
  await expect(page.getByRole("search")).toBeVisible();

  await page.getByRole("search").getByRole("button", { name: "Clear" }).click();
  await expect(table.getByRole("row")).toHaveCount(51);
});

test("orders: the navigation count, the date Orders opens on and the Production run footer come from the counts, not from lists", async ({ browser, baseURL, request }) => {
  const [rosa] = await freshBusiness(request, {
    products: [["Longganisa Hamonado", "pack", 120]],
    resellers: [["Aling Rosa", "0917 123 4567"]],
  });
  const pin = (at: string) => request.post(`${API}/__now`, { data: { at } });
  const dateOf = async (id: number) => (await (await request.get(`${API}/orders/${id}`, { headers: OWNER })).json()).deliveryDate as string;
  // An earlier order, delivered: its date is the earliest, but it is not open.
  await pin("2026-11-30T02:00:00Z");
  const early = await placeOrder(request, rosa, ONE_LINE);
  await confirmOrder(request, early);
  await deliverOrder(request, early);
  const earlyDate = await dateOf(early);
  await pin("2026-12-02T02:00:00Z");
  let last = 0;
  for (let i = 0; i < 51; i += 1) last = await placeOrder(request, rosa, ONE_LINE);
  const date = await dateOf(last);
  expect(date).not.toBe(earlyDate);
  await confirmOrder(request, last);
  await confirmOrder(request, last - 1);

  const page = await signedIn(browser, baseURL!);
  const requests: string[] = [];
  page.on("request", (r) => {
    if (r.url().includes("/api/orders")) requests.push(r.url());
  });
  await page.goto(`/production-run?date=${date}`);
  await expect(page.getByRole("link", { name: "Orders, 49 to confirm" })).toBeVisible();
  await expect(page.getByText("49 orders are not yet confirmed and are not included.")).toBeVisible();
  await expect(page.getByText("2 confirmed orders · ₱240.00")).toBeVisible();
  // Counts, for every date and for this one; no list of orders at all.
  expect(requests.some((u) => /\/api\/orders\/counts$/.test(u))).toBe(true);
  expect(requests.some((u) => new URL(u).pathname === "/api/orders/counts" && new URL(u).searchParams.get("date") === date)).toBe(true);
  expect(requests.filter((u) => new URL(u).pathname === "/api/orders")).toEqual([]);

  requests.length = 0;
  await page.goto("/orders");
  // It opens on the earliest date with an open order, which is not the earliest date there is.
  await expect(page.getByText("51 orders · ₱6,120.00")).toBeVisible();
  await expect(page.getByRole("table").getByRole("row")).toHaveCount(51);
  expect(requests.some((u) => /\/api\/orders\/counts$/.test(u))).toBe(true);
  const lists = requests.filter((u) => new URL(u).pathname === "/api/orders").map((u) => new URL(u).searchParams);
  expect(lists.length).toBeGreaterThan(0);
  expect(lists.every((p) => p.get("date") === date)).toBe(true);
});

/** 51 quotes by number: #Q1 to #Q50 for Aling Rosa, #Q51 for Mang Tomas; the last two are sent, the rest drafts. */
async function fiftyOneQuotes(request: APIRequestContext) {
  await freshBusiness(request, {
    products: [["Longganisa Hamonado", "pack", 120]],
    resellers: [
      ["Aling Rosa", "0917 123 4567"],
      ["Mang Tomas", "0917 765 4321"],
    ],
  });
  const [rosa, tomas] = ((await (await request.get(`${API}/resellers?q=a`, { headers: OWNER })).json()).items as { id: number; name: string }[]).sort((a, b) => a.name.localeCompare(b.name));
  const lines = await lineBodies(request, ONE_LINE);
  const ids: number[] = [];
  for (let i = 0; i < 51; i += 1) {
    const made = await request.post(`${API}/quotes`, { headers: OWNER, data: { resellerId: (i === 50 ? tomas : rosa).id, expiresOn: "2099-12-31", lines } });
    expect(made.status()).toBe(201);
    ids.push((await made.json()).id);
  }
  for (const id of ids.slice(-2)) expect((await request.post(`${API}/quotes/${id}/send`, { headers: OWNER })).status()).toBe(200);
}

const quoteRow = (page: Page, number: number) =>
  page.getByRole("table").getByRole("row").filter({ has: page.getByRole("link", { name: `#Q${number}`, exact: true }) });

test("quotes: a page is 50 rows under All 51, a chip asks the API, a search finds by reseller or number, and Load more reads the 51st", async ({ browser, baseURL, request }) => {
  await fiftyOneQuotes(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/quotes");
  const table = page.getByRole("table");
  await expect(table.getByRole("row")).toHaveCount(51); // the header and 50 quotes, newest first
  await expect(page.getByRole("button", { name: "All 51" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Draft 49" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Sent 2" })).toBeVisible();
  await expect(quoteRow(page, 51)).toHaveCount(1);
  await expect(quoteRow(page, 1)).toHaveCount(0);

  await page.getByRole("button", { name: "Load more" }).click();
  await expect(table.getByRole("row")).toHaveCount(52);
  await expect(quoteRow(page, 1)).toHaveCount(1);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);

  const asked = page.waitForRequest((r) => r.url().includes("/api/quotes?") && new URL(r.url()).searchParams.get("status") === "sent");
  await page.getByRole("button", { name: "Sent 2" }).click();
  await asked;
  await expect(page).toHaveURL(/status=sent/);
  await expect(table.getByRole("row")).toHaveCount(3);

  await page.getByRole("button", { name: "All 51" }).click();
  await search(page, "Search quotes", "TOMAS");
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(quoteRow(page, 51)).toHaveCount(1);
  await expect(page.getByRole("button", { name: "All 51" })).toBeVisible(); // a search does not change the chips

  await search(page, "Search quotes", "#Q7");
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(quoteRow(page, 7)).toHaveCount(1);

  await search(page, "Search quotes", "zzz");
  await expect(page.getByText("No quotes match “zzz”.")).toBeVisible();
  await expect(page.getByRole("search")).toBeVisible();
  await page.getByRole("search").getByRole("button", { name: "Clear" }).click();
  await expect(table.getByRole("row")).toHaveCount(51);
});

// Guards for version skew (plan A13): a web build newer than the API it meets, for as long as a
// deploy takes. They pass as written; they fix the behaviour in place. "Less is shown, nothing wrong."
test("an API from before paging: Orders and Quotes show every row and no numbers, no summary, navigation count or footer, and no error", async ({ browser, baseURL, request }) => {
  const date = await fiftyOneOrders(request);
  await confirmOrder(request, await orderIdOf(request, 51));
  await confirmOrder(request, await orderIdOf(request, 50));
  const rosa = ((await (await request.get(`${API}/resellers?q=rosa`, { headers: OWNER })).json()).items as { id: number }[])[0];
  const lines = await lineBodies(request, ONE_LINE);
  for (let i = 0; i < 51; i += 1) {
    expect((await request.post(`${API}/quotes`, { headers: OWNER, data: { resellerId: rosa.id, expiresOn: "2099-12-31", lines } })).status()).toBe(201);
  }
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  expect((await request.get(`${API}/orders/counts`, { headers: OWNER })).status()).toBe(404);

  const page = await signedIn(browser, baseURL!);
  const table = page.getByRole("table");
  const noNumbers = async (names: string[]) => {
    for (const name of names) await expect(page.getByRole("button", { name, exact: true })).toBeVisible();
    await expect(page.getByRole("group", { name: "Filter by status" }).locator("span")).toHaveCount(0);
  };

  // With no date in the address the page opens on the settings preview's date, as it does when the counts fail.
  await page.goto("/orders");
  await expect(table.getByRole("row")).toHaveCount(52); // the header and all 51, in the older API's order
  await noNumbers(["All", "Placed", "Confirmed", "Delivered", "Cancelled"]);
  await expect(page.getByText(/orders? · ₱/)).toHaveCount(0);
  await expect(page.getByRole("search")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);
  await expect(page.getByRole("link", { name: "Orders", exact: true })).toBeVisible(); // no "to confirm" count
  await expect(page.getByText(/Could not/)).toHaveCount(0);

  await page.goto("/quotes");
  await expect(table.getByRole("row")).toHaveCount(52);
  await noNumbers(["All", "Draft", "Sent", "Accepted", "Declined", "Expired", "Cancelled"]);
  await expect(page.getByRole("search")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);
  await expect(page.getByText(/Could not/)).toHaveCount(0);

  await page.goto(`/production-run?date=${date}`);
  await expect(page.getByRole("row", { name: /Longganisa Hamonado pack 2 2/ })).toBeVisible();
  await expect(page.getByText(/confirmed orders? ·/)).toHaveCount(0);
  await expect(page.getByText(/Could not/)).toHaveCount(0);
});

test("an API that turns older while a search is on: the box goes with its text, and does not come back over rows it still filters", async ({ browser, baseURL, request }) => {
  const date = await fiftyOneOrders(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/orders?date=${date}`);
  const table = page.getByRole("table");
  await search(page, "Search orders", "tomas");
  await expect(table.getByRole("row")).toHaveCount(2);

  // The deploy reaches the API: the same search again is answered with every order.
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  await page.getByRole("search").getByRole("button", { name: "Search" }).click();
  await expect(table.getByRole("row")).toHaveCount(52);
  await expect(page.getByRole("search")).toHaveCount(0);
  await expect(page.getByText(/No orders match/)).toHaveCount(0);

  // The API pages again. A chip reads the rows again; the box returns empty, over rows nothing filters.
  expect((await request.post(`${API}/__paged`)).status()).toBe(204);
  await page.getByRole("button", { name: "Placed" }).click();
  await expect(page.getByRole("search").getByLabel("Search orders")).toHaveValue("");
  await expect(table.getByRole("row")).toHaveCount(51); // the header and a page of 50, not the one row of "tomas"
  await expect(page.getByRole("button", { name: "Load more" })).toBeVisible();
});

// A status chip asks the API for its rows. The chips and the summary line come from the counts, so
// they stay on screen and usable while those rows load, and when the request fails (UI design 6.3:
// a fetch never clears what is on screen).
test("orders: a status chip keeps the chips and the summary on screen while its rows load, and when they fail", async ({ browser, baseURL, request }) => {
  const [rosa] = await freshBusiness(request, { products: [["Longganisa Hamonado", "pack", 120]], resellers: [["Aling Rosa", "0917 123 4567"]] });
  const first = await placeOrder(request, rosa, ONE_LINE);
  await placeOrder(request, rosa, ONE_LINE);
  await placeOrder(request, rosa, ONE_LINE);
  await confirmOrder(request, first);
  const date = (await (await request.get(`${API}/orders/${first}`, { headers: OWNER })).json()).deliveryDate;
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/orders?date=${date}`);
  const table = page.getByRole("table");
  const all = page.getByRole("button", { name: "All 3" });
  const summary = page.getByText("3 orders · ₱360.00");
  await expect(all).toBeVisible();
  await expect(page.getByRole("button", { name: "Placed 2" })).toBeVisible();
  await expect(summary).toBeVisible();
  await expect(table.getByRole("row")).toHaveCount(4);

  const held = await holdList(page, "orders");
  await page.getByRole("button", { name: "Confirmed 1" }).click();
  await held.arrived;
  await expect(page.getByRole("button", { name: "Confirmed 1" })).toHaveAttribute("aria-pressed", "true");
  await expect(all).toBeVisible();
  await expect(summary).toBeVisible();
  held.release();
  await expect(table.getByRole("row")).toHaveCount(2);

  const stopFailing = await failList(page, "orders");
  await page.getByRole("button", { name: "Placed 2" }).click();
  await expect(page.getByRole("button", { name: "Placed 2" })).toHaveAttribute("aria-pressed", "true");
  await expect(all).toBeVisible();
  await expect(summary).toBeVisible();
  await stopFailing();
  await all.click();
  await expect(table.getByRole("row")).toHaveCount(4);
});

test("quotes: a status chip keeps the chips on screen while its rows load, and when they fail", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  await draftQuote(request);
  const sent = await draftQuote(request);
  await draftQuote(request);
  expect((await request.post(`${API}/quotes/${sent}/send`, { headers: OWNER })).status()).toBe(200);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/quotes");
  const table = page.getByRole("table");
  const all = page.getByRole("button", { name: "All 3" });
  await expect(all).toBeVisible();
  await expect(page.getByRole("button", { name: "Sent 1" })).toBeVisible();
  await expect(table.getByRole("row")).toHaveCount(4);

  const held = await holdList(page, "quotes");
  await page.getByRole("button", { name: "Sent 1" }).click();
  await held.arrived;
  await expect(page.getByRole("button", { name: "Sent 1" })).toHaveAttribute("aria-pressed", "true");
  await expect(all).toBeVisible();
  held.release();
  await expect(table.getByRole("row")).toHaveCount(2);

  const stopFailing = await failList(page, "quotes");
  await page.getByRole("button", { name: "Draft 2" }).click();
  await expect(page.getByRole("button", { name: "Draft 2" })).toHaveAttribute("aria-pressed", "true");
  await expect(all).toBeVisible();
  await stopFailing();
  await all.click();
  await expect(table.getByRole("row")).toHaveCount(4);
});

// Staff and roles (PI5, ADR 0022). The fake API answers as a staff member of the business after
// POST /__role, refusing the owner-only operations with 403 as the API does. The dashboard hides what
// the API refuses, so a staff member is never shown a control that fails.
const STAFF_SEED: Seed = {
  products: [
    ["Longganisa Hamonado", "pack", 120],
    ["Tocino", "kg", 320],
  ],
  resellers: [["Aling Rosa", "0917 123 4567"]],
};

/** Every 403 the page's own requests meet, and every request to the owner-only reads. */
function watch(page: Page) {
  const refused: string[] = [];
  const asked: string[] = [];
  page.on("request", (r) => {
    const path = new URL(r.url()).pathname;
    if (/^\/api\/(settings|price-tiers)/.test(path)) asked.push(`${r.method()} ${path}`);
  });
  page.on("response", (r) => {
    if (r.status() === 403) refused.push(`${r.request().method()} ${new URL(r.url()).pathname}`);
  });
  return { refused, asked };
}

test("staff: no Price tiers or Settings link, and Products and Resellers offer only what staff may do", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const { refused } = watch(page);

  await page.goto("/orders");
  const nav = page.getByRole("navigation", { name: "Dashboard" });
  for (const name of ["Orders", "Notifications", "Quotes", "Delivery reports", "Production run", "Resellers", "Products", "Stock"]) {
    await expect(nav.getByRole("link", { name, exact: true })).toBeVisible();
  }
  await expect(nav.getByRole("link", { name: "Price tiers" })).toHaveCount(0);
  await expect(nav.getByRole("link", { name: "Settings" })).toHaveCount(0);

  // Products: the price list is there, with no way to add or change a product.
  await nav.getByRole("link", { name: "Products", exact: true }).click();
  const table = page.getByRole("table");
  await expect(table.getByRole("cell", { name: "Longganisa Hamonado" })).toBeVisible();
  await expect(table.getByRole("cell", { name: "₱120.00" })).toBeVisible();
  await expect(table.getByRole("cell", { name: "₱320.00" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Add product" })).toHaveCount(0);
  await expect(page.getByRole("link", { name: "Price tiers" })).toHaveCount(0);
  await expect(table.getByRole("button")).toHaveCount(0);
  await expect(table.getByRole("switch")).toHaveCount(0);

  // Resellers: add, copy and reissue a link stay; block, unblock and a price tier do not.
  await nav.getByRole("link", { name: "Resellers", exact: true }).click();
  const row = table.getByRole("row", { name: /Aling Rosa/ });
  await expect(row).toBeVisible();
  await expect(page.getByRole("button", { name: "Add reseller" }).first()).toBeVisible();
  await expect(row.getByRole("button", { name: "Reissue", exact: true })).toBeVisible();
  for (const name of ["Block", "Unblock", "Price tier"]) await expect(row.getByRole("button", { name, exact: true })).toHaveCount(0);
  await row.getByRole("button", { name: "Link", exact: true }).click();
  const reveal = page.getByRole("dialog", { name: "Send this link to Aling Rosa" });
  await expect(reveal.getByRole("button", { name: "Copy link" })).toBeVisible();
  await reveal.getByRole("button", { name: "Done" }).click();
  await row.getByRole("button", { name: "Reissue", exact: true }).click();
  await page.getByRole("dialog", { name: "Reissue the link for Aling Rosa?" }).getByRole("button", { name: "Reissue" }).click();
  await expect(page.getByRole("dialog", { name: "Send this link to Aling Rosa" })).toBeVisible();

  expect(refused).toEqual([]);
});

test("staff: Settings, Price tiers and the tier editor say only the owner can open them, and ask the API for nothing", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const { refused, asked } = watch(page);

  for (const path of ["/settings", "/price-tiers", "/price-tiers/1"]) {
    await page.goto(path);
    await expect(page.getByText("Only the owner can open this page")).toBeVisible();
    await expect(page.getByRole("link", { name: "Orders", exact: true })).toBeVisible();
  }
  await expect(page.getByRole("button", { name: "Save" })).toHaveCount(0);
  expect(asked).toEqual([]);
  expect(refused).toEqual([]);
});

test("staff: when the business is taken away, the open tab is on the set-up screen within one poll", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  await page.clock.install();
  await page.goto("/orders");
  await expect(page.getByText("Nena's Longganisa", { exact: true })).toBeVisible();

  // The owner removes this person: the API now answers /me with no business.
  expect((await request.post(`${API}/__role`, { data: { role: "none" } })).status()).toBe(204);
  await page.clock.runFor(31_000);
  await expect(page).toHaveURL(/\/setup$/);
  await expect(page.getByRole("heading", { name: "Set up your business" })).toBeVisible();
});

// A guard for version skew (plan A21): a web build newer than the API it meets sees /me with no role,
// and reads every member of a business as its owner. It passes as written.
test("an API from before staff sends no role: every owner screen and control is there", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  expect(await (await request.get(`${API}/me`, { headers: OWNER })).json()).not.toHaveProperty("role");
  const page = await signedIn(browser, baseURL!);

  await page.goto("/orders");
  const nav = page.getByRole("navigation", { name: "Dashboard" });
  await expect(nav.getByRole("link", { name: "Stock", exact: true })).toBeVisible();
  await expect(nav.getByRole("link", { name: "Settings" })).toBeVisible();

  await page.goto("/products");
  await expect(page.getByRole("link", { name: "Price tiers", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "Add product" })).toBeVisible();
  await expect(page.getByRole("table").getByRole("switch").first()).toBeVisible();
  await page.goto("/resellers");
  const row = page.getByRole("table").getByRole("row", { name: /Aling Rosa/ });
  for (const name of ["Block", "Price tier"]) await expect(row.getByRole("button", { name, exact: true })).toBeVisible();
  await page.goto("/price-tiers");
  await expect(page.getByRole("heading", { name: "Price tiers", level: 1 })).toBeVisible();
  await expect(page.getByText("Only the owner can open this page")).toHaveCount(0);
  await page.goto("/settings");
  await expect(page.getByRole("heading", { name: "Settings", level: 1 })).toBeVisible();
  await expect(page.getByText("Only the owner can open this page")).toHaveCount(0);
});

// The Staff screen (PI5 PR B, E4). The fake API holds the people who joined and the invitations sent.
test("the Staff screen: the owner invites an address, copies the line to send, cancels it, and removes a member through the dialog", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const seeded = await request.post(`${API}/__staff`, {
    data: {
      members: [{ displayName: "Ramon Cruz", email: "ramon.cruz@gmail.com" }],
      invitations: [{ email: "old.invite@gmail.com", expiresAt: "2026-01-01T00:00:00Z" }],
    },
  });
  expect(seeded.status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  await page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Staff", exact: true }).click();
  await expect(page).toHaveURL(/\/staff$/);
  await expect(page.getByRole("heading", { name: "Staff", level: 1 })).toBeVisible();

  // Who joined, and an invitation that ran out, which stays until the owner cancels it.
  const member = page.getByRole("row", { name: /Ramon Cruz/ });
  await expect(member.getByRole("cell", { name: "ramon.cruz@gmail.com" })).toBeVisible();
  const old = page.getByRole("row", { name: /old\.invite@gmail\.com/ });
  await expect(old.getByText("Expired")).toBeVisible();

  // An address that does not check is refused on the page, with one message and no call.
  const calls: string[] = [];
  page.on("request", (r) => r.method() === "POST" && calls.push(new URL(r.url()).pathname));
  await page.getByLabel("Email address").fill("maria");
  await page.getByRole("button", { name: "Invite", exact: true }).click();
  await expect(page.getByText("Enter an email address such as maria@gmail.com")).toBeVisible();
  expect(calls).toEqual([]);

  // A good one: the line to send, with the address as the API folded it, and a pending row.
  await page.getByLabel("Email address").fill("  Maria.Cruz@Gmail.com ");
  await page.getByRole("button", { name: "Invite", exact: true }).click();
  await expect(page.getByText(`Ask them to open ${baseURL} and sign in with Google as maria.cruz@gmail.com. The invitation lasts 7 days.`)).toBeVisible();
  await expect(page.getByRole("button", { name: "Copy" })).toBeVisible();
  const pending = page.getByRole("row", { name: /maria\.cruz@gmail\.com/ });
  await expect(pending.getByText("Expires")).toBeVisible();
  await expect(page.getByText("Enter an email address such as maria@gmail.com")).toHaveCount(0);

  // The same address again renews the one invitation.
  await page.getByLabel("Email address").fill("maria.cruz@gmail.com");
  await page.getByRole("button", { name: "Invite", exact: true }).click();
  await expect(page.getByRole("row", { name: /maria\.cruz@gmail\.com/ })).toHaveCount(1);

  // Cancel it behind the dialog: Keep leaves it, Cancel invitation removes it.
  await pending.getByRole("button", { name: "Cancel invitation" }).click();
  const cancel = page.getByRole("dialog", { name: "Cancel the invitation for maria.cruz@gmail.com?" });
  await cancel.getByRole("button", { name: "Keep" }).click();
  await expect(pending).toBeVisible();
  await pending.getByRole("button", { name: "Cancel invitation" }).click();
  await cancel.getByRole("button", { name: "Cancel invitation" }).click();
  await expect(page.getByRole("row", { name: /maria\.cruz@gmail\.com/ })).toHaveCount(0);
  await expect(page.getByText("Invitation cancelled")).toBeVisible();

  // Remove the member behind the dialog, which says their links keep working until reissued.
  await member.getByRole("button", { name: "Remove" }).click();
  const remove = page.getByRole("dialog", { name: "Remove Ramon Cruz?" });
  await expect(remove.getByText("Their access ends now. Links they saw still work until you reissue them. Cancel any invitation still open for them.")).toBeVisible();
  await remove.getByRole("button", { name: "Keep" }).click();
  await expect(member).toBeVisible();
  await member.getByRole("button", { name: "Remove" }).click();
  await remove.getByRole("button", { name: "Remove" }).click();
  await expect(page.getByRole("row", { name: /Ramon Cruz/ })).toHaveCount(0);
  await expect(page.getByText("Ramon Cruz removed")).toBeVisible();
  await expect(page.getByText("No staff yet")).toBeVisible();
});

test("the Staff screen: staff have no Staff link, and /staff says only the owner can open it and asks the API for nothing", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const asked: string[] = [];
  page.on("request", (r) => /^\/api\/(staff|invitations)/.test(new URL(r.url()).pathname) && asked.push(r.url()));

  await page.goto("/orders");
  await expect(page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Orders", exact: true })).toBeVisible();
  await expect(page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Staff" })).toHaveCount(0);
  await page.goto("/staff");
  await expect(page.getByText("Only the owner can open this page")).toBeVisible();
  await expect(page.getByLabel("Email address")).toHaveCount(0);
  expect(asked).toEqual([]);
});

test("the Staff screen: signed out, /staff sends you to sign in", async ({ page }) => {
  await page.goto("/staff");
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole("button", { name: "Continue with Google" })).toBeVisible();
});

// The set-up screen for someone who was invited (PI5 PR B, E5 and E6). The fake API holds the
// invitations the signed-in person can accept; a business named like markup must show as text.
const MARKUP = "<img src=x onerror=alert(1)>";

test("set-up: a signed-in user with no business and one invitation sees who is signed in, the invitation and the form, and Join lands on Orders as staff", async ({ browser, baseURL, request }) => {
  await request.post(`${API}/__reset`);
  expect((await request.post(`${API}/__invitations`, { data: { email: "maria.cruz@gmail.com", invitations: [{ businessName: MARKUP }] } })).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const alerts: string[] = [];
  page.on("dialog", (dialog) => {
    alerts.push(dialog.message());
    void dialog.dismiss();
  });

  await page.goto("/");
  await expect(page).toHaveURL(/\/setup$/);
  await expect(page.getByText("Signed in as maria.cruz@gmail.com")).toBeVisible();
  await expect(page.getByRole("button", { name: "Sign out" })).toBeVisible();
  await expect(page.getByText(`${MARKUP} invited you to join as staff`)).toBeVisible();
  await expect(page.locator("img[src='x']")).toHaveCount(0);
  await expect(page.getByRole("heading", { name: "Set up your business" })).toBeVisible();

  await page.getByRole("button", { name: "Join", exact: true }).click();
  await expect(page).toHaveURL(/\/orders/);
  const nav = page.getByRole("navigation", { name: "Dashboard" });
  await expect(nav.getByRole("link", { name: "Orders", exact: true })).toBeVisible();
  for (const name of ["Price tiers", "Settings", "Staff"]) await expect(nav.getByRole("link", { name })).toHaveCount(0);
  await expect(page.getByText(MARKUP, { exact: true })).toBeVisible();
  await nav.getByRole("link", { name: "Products", exact: true }).click();
  await expect(page.getByRole("heading", { name: "Products", level: 1 })).toBeVisible();
  await expect(page.getByRole("link", { name: "Price tiers" })).toHaveCount(0);
  expect(alerts).toEqual([]);
});

test("set-up: a Join refused with 409 because the person has a business by now goes to Orders", async ({ browser, baseURL, request }) => {
  await request.post(`${API}/__reset`);
  await request.post(`${API}/__invitations`, { data: { email: "maria.cruz@gmail.com", invitations: [{ businessName: "Nena's Longganisa" }] } });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/setup");
  await expect(page.getByRole("button", { name: "Join", exact: true })).toBeVisible();

  // Another tab made this person the owner of a business while this one was open.
  await request.post(`${API}/tenants`, { headers: OWNER, data: { name: "Maria's", cutoff: "16:00", deliveryDays: [1, 2, 3] } });
  await page.getByRole("button", { name: "Join", exact: true }).click();
  await expect(page).toHaveURL(/\/orders/);
});

test("set-up: a Join for an invitation that is gone says so and drops the card", async ({ browser, baseURL, request }) => {
  await request.post(`${API}/__reset`);
  await request.post(`${API}/__invitations`, { data: { email: "maria.cruz@gmail.com", invitations: [{ businessName: "Nena's Longganisa" }] } });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/setup");
  await expect(page.getByText("Nena's Longganisa invited you to join as staff")).toBeVisible();

  // The owner cancelled it meanwhile.
  await request.post(`${API}/__reset`);
  await page.getByRole("button", { name: "Join", exact: true }).click();
  await expect(page.getByText("This invitation is no longer open")).toBeVisible();
  await expect(page.getByText("invited you to join as staff")).toHaveCount(0);
  await expect(page.getByRole("heading", { name: "Set up your business" })).toBeVisible();
});

// A guard for version skew (plan A21): a web build newer than the API it meets, which has no
// staff and no invitations. It passes as written.
test("an API from before staff: no Staff link, and the set-up screen shows no invitation and no error", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  let page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  const nav = page.getByRole("navigation", { name: "Dashboard" });
  await expect(nav.getByRole("link", { name: "Settings" })).toBeVisible();
  await expect(nav.getByRole("link", { name: "Staff" })).toHaveCount(0);

  await request.post(`${API}/__reset`);
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  page = await signedIn(browser, baseURL!);
  await page.goto("/setup");
  await expect(page.getByRole("heading", { name: "Set up your business" })).toBeVisible();
  await expect(page.getByText("invited you to join as staff")).toHaveCount(0);
  await expect(page.getByText(/Could not|try again/)).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Create business" })).toBeVisible();
});

// The Audit log screen (PI6, E1 to E3). The fake API holds the entries a test seeds, oldest first.
const SETTINGS_ENTRY = { action: "settings_changed", at: "2026-12-22T06:05:00Z", changes: [{ field: "cutoff", from: "16:00", to: "15:00" }] };

async function seedAudit(request: APIRequestContext) {
  await freshBusiness(request, STAFF_SEED);
  const seeded = await request.post(`${API}/__audit`, {
    data: {
      entries: [
        ...Array.from({ length: 49 }, () => SETTINGS_ENTRY),
        {
          action: "product_updated",
          at: "2026-12-23T01:30:00Z",
          actorName: "Ramon Cruz",
          actorRole: "staff",
          productName: MARKUP,
          changes: [{ field: "price", from: "120.00", to: "130.00" }],
        },
        { action: "staff_removed", at: "2026-12-23T02:45:00Z", staffName: "Ramon Cruz" },
      ],
    },
  });
  expect(seeded.status()).toBe(204);
}

test("the Audit log: the owner sees who changed what and when, newest first, fifty at a time, by area", async ({ browser, baseURL, request }) => {
  await seedAudit(request);
  const page = await signedIn(browser, baseURL!);
  const alerts: string[] = [];
  page.on("dialog", (dialog) => {
    alerts.push(dialog.message());
    void dialog.dismiss();
  });
  const asked: URL[] = [];
  page.on("request", (r) => new URL(r.url()).pathname === "/api/audit-log" && asked.push(new URL(r.url())));

  await page.goto("/orders");
  await page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Audit log" }).click();
  await expect(page).toHaveURL(/\/audit-log$/);
  await expect(page.getByRole("heading", { name: "Audit log", level: 1 })).toBeVisible();

  // Newest first: who, when in Manila, and what, with each changed field on its own line.
  const rows = page.getByRole("table").locator("tbody tr");
  await expect(rows).toHaveCount(50);
  // Who: the name beside the role the API computed, which a person cannot choose; the role alone
  // when there is no name.
  const who = (row: number) => rows.nth(row).locator("td").nth(1);
  await expect(who(0)).toHaveText("Owner");
  await expect(rows.nth(0)).toContainText("23 Dec");
  await expect(rows.nth(0)).toContainText("10:45");
  await expect(rows.nth(0)).toContainText("Removed staff member Ramon Cruz");
  await expect(who(1)).toHaveText("Ramon Cruz (staff)");
  await expect(rows.nth(1)).toContainText(`Changed product ${MARKUP}`);
  await expect(rows.nth(1)).toContainText("Price: ₱120.00 → ₱130.00");
  await expect(rows.nth(2)).toContainText("Changed the business settings");
  await expect(rows.nth(2)).toContainText("Cut-off time: 4:00 PM → 3:00 PM");
  await expect(page.locator("img[src='x']")).toHaveCount(0);

  // The fifty-first is behind Load more.
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(rows).toHaveCount(51);
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);

  // A chip asks the API for its area only.
  await page.getByRole("group", { name: "Filter by area" }).getByRole("button", { name: "Staff", exact: true }).click();
  await expect(page).toHaveURL(/\/audit-log\?area=staff$/);
  await expect(rows).toHaveCount(1);
  await expect(rows.nth(0)).toContainText("Removed staff member Ramon Cruz");
  expect(asked.at(-1)?.searchParams.get("area")).toBe("staff");
  await page.getByRole("group", { name: "Filter by area" }).getByRole("button", { name: "All", exact: true }).click();
  await expect(page).toHaveURL(/\/audit-log$/);
  await expect(rows).toHaveCount(50);
  expect(asked.at(-1)?.searchParams.has("area")).toBe(false);
  expect(alerts).toEqual([]);

  // On a phone the page does not scroll sideways.
  const phone = await signedIn(browser, baseURL!, 390);
  await phone.goto("/audit-log");
  await expect(phone.getByRole("table").locator("tbody tr")).toHaveCount(50);
  await expectFits(phone, "the Audit log");
  await phone.context().close();
});

test("the Audit log: an empty log says so", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/audit-log");
  await expect(page.getByText("No changes recorded yet.")).toBeVisible();
  await expect(page.getByRole("table")).toHaveCount(0);
});

test("the Audit log: staff have no link, and /audit-log says only the owner can open it and asks the API for nothing", async ({ browser, baseURL, request }) => {
  await seedAudit(request);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  expect((await request.get(`${API}/audit-log`, { headers: OWNER })).status()).toBe(403);
  const page = await signedIn(browser, baseURL!);
  const asked: string[] = [];
  page.on("request", (r) => new URL(r.url()).pathname.startsWith("/api/audit-log") && asked.push(r.url()));

  await page.goto("/orders");
  const nav = page.getByRole("navigation", { name: "Dashboard" });
  await expect(nav.getByRole("link", { name: "Orders", exact: true })).toBeVisible();
  await expect(nav.getByRole("link", { name: "Audit log" })).toHaveCount(0);
  await page.goto("/audit-log");
  await expect(page.getByText("Only the owner can open this page")).toBeVisible();
  await expect(page.getByRole("table")).toHaveCount(0);
  expect(asked).toEqual([]);
});

test("the Audit log: signed out, /audit-log sends you to sign in", async ({ page }) => {
  await page.goto("/audit-log");
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole("button", { name: "Continue with Google" })).toBeVisible();
});

test("the Audit log: an API from before staff shows no link, and an owner's API with no log fails the load and shows no rows", async ({ browser, baseURL, request }) => {
  await seedAudit(request);
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  let page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  const nav = page.getByRole("navigation", { name: "Dashboard" });
  await expect(nav.getByRole("link", { name: "Settings" })).toBeVisible();
  await expect(nav.getByRole("link", { name: "Audit log" })).toHaveCount(0);

  await seedAudit(request);
  expect((await request.post(`${API}/__no-audit-log`)).status()).toBe(204);
  page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  await page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Audit log" }).click();
  await expect(page.getByText("Could not load the audit log, try again")).toBeVisible();
  await expect(page.getByRole("table")).toHaveCount(0);
  await expect(page.getByText("No changes recorded yet.")).toHaveCount(0);
});

// Found by the owner journey with CI's wider font (PI6, E5): a tenth link, Audit log, left the
// business name no room in the app bar. Every width of the desktop bar keeps the name whole and
// every link on the screen, and so it does with the eleventh, Reports (plan PI8, E4).
test("the app bar keeps the business name whole beside every owner link, from 900 px up", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const renamed = { name: "Nena's Longganisa House", cutoff: "16:00", deliveryDays: [1, 2, 3, 4, 5, 6, 7] };
  expect((await request.put(`${API}/settings`, { headers: OWNER, data: renamed })).status()).toBe(200);
  for (const width of [900, 1100, 1280]) {
    const page = await signedIn(browser, baseURL!, width);
    await page.goto("/orders");
    const nav = page.getByRole("navigation", { name: "Dashboard" });
    await expect(nav.getByRole("link", { name: "Audit log" })).toBeVisible();
    await expect(nav.getByRole("link", { name: "Reports", exact: true })).toBeVisible();
    await expect(nav.getByRole("link", { name: "Stock", exact: true })).toBeVisible();
    await expect(nav.getByRole("link", { name: "Price tiers" })).toHaveCount(0);
    const name = page.getByRole("banner").getByText("Nena's Longganisa House");
    await expect(name).toBeVisible();
    const { scrollWidth, clientWidth } = await name.evaluate((el) => ({ scrollWidth: el.scrollWidth, clientWidth: el.clientWidth }));
    expect(scrollWidth, `the business name needs ${scrollWidth} px and has ${clientWidth} px at ${width} px`).toBeLessThanOrEqual(clientWidth);
    for (const link of await nav.getByRole("link").all()) {
      const box = await link.boundingBox();
      expect(box, `a link is off the bar at ${width} px`).not.toBeNull();
      expect(box!.x + box!.width, `${await link.innerText()} ends at ${box!.x + box!.width} on a ${width} px screen`).toBeLessThanOrEqual(width);
    }
    await expectFits(page, `Orders at ${width} px`);
    await page.context().close();
  }
});

/** The symbol in the app bar. It says nothing beside the name, so its alt text is empty and it has no role. */
const symbolOf = (page: Page) => page.getByRole("banner").locator('img[alt=""]');

test("the app bar shows the symbol left of the name, at one place before and after the business is known", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const answer = await holdAnswer(page, "GET", /\/api\/me$/);
  await page.goto("/orders");
  const symbol = symbolOf(page);
  const besideName = async (name: string) => {
    const text = page.getByRole("banner").getByText(name, { exact: true });
    await expect(text).toBeVisible();
    await expect(symbol).toBeVisible();
    await expect.poll(() => symbol.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0);
    const box = (await symbol.boundingBox())!;
    expect(box.x + box.width, `the symbol ends before ${name}`).toBeLessThanOrEqual((await text.boundingBox())!.x);
    return box.x;
  };

  const before = await besideName("county");
  answer();
  expect(await besideName("Nena's Longganisa")).toBe(before);
});

for (const [what, name] of [
  ["a name of ordinary length", "Nena's Longganisa House"],
  ["the widest name", unbroken("W", 80)],
]) {
  test(`the symbol makes the app bar no taller beside every owner link: ${what}`, async ({ browser, baseURL, request }) => {
    await freshBusiness(request, STAFF_SEED);
    const renamed = { name, cutoff: "16:00", deliveryDays: [1, 2, 3, 4, 5, 6, 7] };
    expect((await request.put(`${API}/settings`, { headers: OWNER, data: renamed })).status()).toBe(200);
    for (const width of [PHONE, 900, 1100, 1280]) {
      const page = await signedIn(browser, baseURL!, width);
      await page.goto("/orders");
      const bar = page.getByRole("banner");
      await expect(bar.getByText(name)).toBeVisible();
      await expect(bar.getByRole("link", { name: "Audit log" })).toBeAttached();
      await expect(symbolOf(page)).toBeVisible();
      await expectFits(page, `Orders with the symbol at ${width} px`);

      const withSymbol = (await bar.boundingBox())!.height;
      await page.addStyleTag({ content: "header img { display: none !important; }" });
      await expect(symbolOf(page)).toBeHidden();
      expect(withSymbol, `the bar's height at ${width} px`).toBe((await bar.boundingBox())!.height);
      await page.context().close();
    }
  });
}

// Plan UI5, D9: staff have fewer links, so there are widths where they fit beside the name only without
// the symbol. It stays there too, at the price of one row. With this name those widths span no more than
// the 32 px the symbol and its gap take; the bar stops growing at 1100 px, so a longer name can lose the
// row on every wider screen.
test("the symbol stays in the app bar of staff at every width, and costs it at most one row", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const renamed = { name: "Nena's Longganisa House", cutoff: "16:00", deliveryDays: [1, 2, 3, 4, 5, 6, 7] };
  expect((await request.put(`${API}/settings`, { headers: OWNER, data: renamed })).status()).toBe(200);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  const bar = page.getByRole("banner");
  await expect(bar.getByText(renamed.name)).toBeVisible();
  await expect(bar.getByRole("link", { name: "Products" })).toBeVisible();
  await expect(bar.getByRole("link", { name: "Audit log" })).toHaveCount(0);

  const step = 4;
  const widths = [PHONE, ...Array.from({ length: 126 }, (_, i) => 900 + i * step)];
  const heights = async (symbol: "shown" | "hidden") => {
    const measured: number[] = [];
    for (const width of widths) {
      await page.setViewportSize({ width, height: 900 });
      expect(await symbolOf(page).isVisible(), `the symbol is ${symbol} at ${width} px`).toBe(symbol === "shown");
      await expectFits(page, `Orders for staff at ${width} px, the symbol ${symbol}`);
      measured.push((await bar.boundingBox())!.height);
    }
    return measured;
  };
  const withSymbol = await heights("shown");
  await page.addStyleTag({ content: "header img { display: none !important; }" });
  const without = await heights("hidden");

  const taller = widths.map((width, i) => ({ width, by: withSymbol[i] - without[i] })).filter(({ by }) => by > 0);
  for (const { width, by } of taller) expect(by, `the bar is ${by} px taller at ${width} px`).toBeLessThanOrEqual(44);
  expect(taller.length * step, `taller at ${taller.map(({ width }) => width).join(", ")} px`).toBeLessThanOrEqual(32);
  await page.context().close();
});

test("a dashboard page has county's icons", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  await expect(page.getByRole("heading", { name: "Orders", level: 1 })).toBeVisible();

  await expectCountyIcons(page, request);
});

test("the reseller's pages have county's tab icon, and keep their titles and their link to themselves", async ({ page, request }) => {
  const [link] = await freshBusiness(request, STAFF_SEED);
  for (const [address, title] of [
    [link, "Nena's Longganisa"],
    ["/order/no-such-link", "This link is no longer active"],
  ]) {
    const response = await page.goto(address);
    await expect(page).toHaveTitle(title);
    expect(response!.headers()["referrer-policy"]).toBe("no-referrer");

    await expect(page.locator('link[rel="icon"]')).toHaveCount(1);
    const icon = await request.get((await page.locator('link[rel="icon"]').getAttribute("href"))!, { maxRedirects: 0 });
    expect(icon.status()).toBe(200);
    expect(icon.headers()["content-type"]).toBe("image/svg+xml");
  }
});

// The delivery calendar (plan PI7). The fake reads the pinned instant as now, and the owner's page
// reads the same instant, so "today" is one day for both and these dates never go stale.
// 2099-06-13T02:00:00Z is Saturday 13 June 2099, 10:00 in Manila.
const SATURDAY_13_JUNE_2099 = "2099-06-13T02:00:00Z";
const CALENDAR_SEED: Seed = {
  products: [
    ["Longganisa Hamonado", "pack", 120],
    ["Tocino", "kg", 320],
  ],
  resellers: [["Aling Rosa", "0917 123 4567"]],
};

/** The fake, and the page if there is one, read this instant as now. */
async function pinDay(request: APIRequestContext, at: string, page?: Page) {
  expect((await request.post(`${API}/__now`, { data: { at } })).status()).toBe(204);
  if (page) await page.clock.setFixedTime(new Date(at));
}
const pinSaturday = (request: APIRequestContext, page?: Page) => pinDay(request, SATURDAY_13_JUNE_2099, page);

/** Every page error; a failing toast is checked by its text where a test expects none. */
function failures(page: Page) {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  return errors;
}

test("delivery calendar: the owner saves a Saturday cut-off and days without delivery, sees open orders, and Orders names today's cut-off", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, CALENDAR_SEED);
  const owner = await signedIn(browser, baseURL!);
  await pinSaturday(request, owner);
  // Two orders placed today are due tomorrow, Sunday 14 June.
  await placeOrder(request, link, ORDINARY_LINES);
  await placeOrder(request, link, ORDINARY_LINES);

  await owner.goto("/settings");
  const calendar = owner.getByRole("region", { name: "Delivery calendar" });
  const cutoffs = calendar.getByRole("group", { name: "Cut-off by day" });
  // The Settings line names the date an order placed now gets, and follows every calendar save.
  const deliveredOn = (date: string) => owner.getByText(`An order placed now would be delivered on ${date}.`, { exact: true });
  await expect(deliveredOn("Sun, 14 Jun")).toBeVisible();
  await cutoffs.getByLabel("Sat").fill("12:00");
  await calendar.getByRole("button", { name: "Save cut-offs" }).click();
  await expect(calendar.getByRole("status").filter({ hasText: "Saved" })).toBeVisible();

  // A day before today is refused under the date, and nothing is added.
  const days = calendar.getByRole("list", { name: "Days without delivery" });
  await calendar.getByLabel("Date").fill("2099-06-12");
  await calendar.getByRole("button", { name: "Add day" }).click();
  await expect(calendar.getByText("Choose today or a later day")).toBeVisible();
  await expect(days.getByRole("listitem")).toHaveCount(0);

  // Tomorrow, with its note, says the two orders keep their date and links to them.
  await calendar.getByLabel("Date").fill("2099-06-14");
  await calendar.getByLabel("Note (optional)").fill("Father's Day");
  await calendar.getByRole("button", { name: "Add day" }).click();
  const sunday = days.getByRole("listitem").filter({ hasText: "Sun, 14 Jun 2099" });
  await expect(sunday.getByText("Father's Day")).toBeVisible();
  await expect(sunday.getByText("2 orders are still due on this date. They keep their date: deliver or cancel them.")).toBeVisible();
  await expect(sunday.getByRole("link", { name: "See the orders" })).toHaveAttribute("href", "/orders?date=2099-06-14");
  await expect(deliveredOn("Mon, 15 Jun")).toBeVisible();

  // A note is text, never markup.
  await calendar.getByLabel("Date").fill("2099-06-20");
  await calendar.getByLabel("Note (optional)").fill(MARKUP);
  await calendar.getByRole("button", { name: "Add day" }).click();
  const markup = days.getByRole("listitem").filter({ hasText: "Sat, 20 Jun 2099" });
  await expect(markup.getByText(MARKUP, { exact: true })).toBeVisible();
  await expect(calendar.locator("img")).toHaveCount(0);

  // A reload shows what was saved.
  await owner.reload();
  await expect(cutoffs.getByLabel("Sat")).toHaveValue("12:00");
  await expect(cutoffs.getByLabel("Fri")).toHaveValue("");
  await expect(days.getByRole("listitem")).toHaveCount(2);
  await expect(sunday.getByText("Father's Day")).toBeVisible();

  // Remove takes the day away, for good.
  await markup.getByRole("button", { name: "Remove" }).click();
  await expect(markup).toHaveCount(0);
  await owner.reload();
  await expect(days.getByRole("listitem")).toHaveCount(1);
  await expect(deliveredOn("Mon, 15 Jun")).toBeVisible();

  // Removing tomorrow opens it again, and the Settings line says so without a reload.
  await sunday.getByRole("button", { name: "Remove" }).click();
  await expect(days.getByRole("listitem")).toHaveCount(0);
  await expect(deliveredOn("Sun, 14 Jun")).toBeVisible();

  // Today is Saturday: Orders names Saturday's cut-off on a date with no orders.
  await owner.goto("/orders?date=2099-06-16");
  await expect(owner.getByText("Orders placed before 12:00 PM today will show here.")).toBeVisible();
});

test("delivery calendar: an API from before it shows no section, no reseller line or action, and Orders names the business's cut-off", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  const owner = await signedIn(browser, baseURL!);
  const errors = failures(owner);

  // The section is asked for after the page shows; its absence counts only once the API has answered.
  const asked = owner.waitForResponse((r) => new URL(r.url()).pathname === "/api/settings/delivery-calendar");
  await owner.goto("/settings");
  await expect(owner.getByRole("region", { name: "Ordering hours" })).toBeVisible();
  expect((await asked).status()).toBe(404);
  await expect(owner.getByRole("region", { name: "Delivery calendar" })).toHaveCount(0);
  await expect(owner.getByText("Could not")).toHaveCount(0);

  await owner.goto("/resellers");
  const row = owner.getByRole("table").getByRole("row", { name: /Aling Rosa/ });
  await expect(row).toBeVisible();
  await expect(row.getByRole("button", { name: "Delivery days" })).toHaveCount(0);
  await expect(row.getByText(/^Delivered |^Follows your delivery days$/)).toHaveCount(0);

  await owner.goto("/orders?date=2099-06-16");
  await expect(owner.getByText("Orders placed before 4:00 PM today will show here.")).toBeVisible();
  await expect(owner.getByText("Could not")).toHaveCount(0);
  expect(errors).toEqual([]);
});

// The web treats a 404 on Remove as a day already gone, so a fake that answered 404 for a date
// that is no date would hide a web that sends one (plan SF1, F1).
test("delivery calendar: the fake API refuses to remove a day whose date is not a date, as the real one does", async ({ request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  const remove = (date: string) => request.delete(`${API}/settings/delivery-calendar/blackouts/${date}`, { headers: OWNER });
  for (const date of ["not-a-date", "2099-02-30"]) {
    const refused = await remove(date);
    expect(refused.status(), date).toBe(422);
    expect((await refused.json()).errors, date).toEqual({ date: "Enter a date such as 2026-11-05" });
  }
  expect((await remove("2099-06-14")).status()).toBe(404);

  // Staff are refused before the date is read.
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  expect((await remove("not-a-date")).status()).toBe(403);
});

test("phone: Settings with seven cut-offs and a day with a note of 80 characters fits 390 px", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  await pinSaturday(request);
  const all = [1, 2, 3, 4, 5, 6, 7].map((day) => ({ day, cutoff: "11:45" }));
  expect((await request.put(`${API}/settings/delivery-calendar/cutoffs`, { headers: OWNER, data: { cutoffs: all } })).status()).toBe(200);
  const note = { label: unbroken("n", 80) };
  expect((await request.put(`${API}/settings/delivery-calendar/blackouts/2099-06-14`, { headers: OWNER, data: note })).status()).toBe(200);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.clock.setFixedTime(new Date(SATURDAY_13_JUNE_2099));
  await page.goto("/settings");
  const calendar = page.getByRole("region", { name: "Delivery calendar" });
  await expect(calendar.getByRole("group", { name: "Cut-off by day" }).getByLabel("Sun")).toHaveValue("11:45");
  await expect(calendar.getByText(note.label)).toBeVisible();
  await expectFits(page, "Settings with the delivery calendar");
  for (const button of ["Save cut-offs", "Add day", "Remove"]) await expectInView(calendar.getByRole("button", { name: button }), button);
});

async function resellerIdOf(request: APIRequestContext, name: string): Promise<number> {
  const resellers = (await (await request.get(`${API}/resellers`, { headers: OWNER })).json()).items as { id: number; name: string }[];
  return resellers.find((r) => r.name === name)!.id;
}

test("delivery calendar: the owner sets a reseller's days in a dialog, the row says so and keeps its last order, and staff see the line with no action", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, CALENDAR_SEED);
  await placeOrder(request, link, ORDINARY_LINES);
  const owner = await signedIn(browser, baseURL!);
  const ownerSaw = watch(owner);
  await owner.goto("/resellers");
  const row = owner.getByRole("table").getByRole("row", { name: /Aling Rosa/ });
  const lastOrder = (await row.getByRole("cell").nth(5).innerText()).trim();
  expect(lastOrder).not.toBe("No orders yet");
  await expect(row.getByText(/^Delivered |^Follows your delivery days$/)).toHaveCount(0);

  await row.getByRole("button", { name: "Delivery days" }).click();
  const dialog = owner.getByRole("dialog", { name: "Delivery days for Aling Rosa" });
  await expect(dialog.getByText("Tick none to deliver on every delivery day")).toBeVisible();
  const days = dialog.getByRole("group", { name: "Delivery days" });
  await days.getByLabel("Tue").check();
  await days.getByLabel("Fri").check();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toHaveCount(0);
  await expect(owner.getByText("Aling Rosa is now delivered Tue and Fri")).toBeVisible();
  await expect(row.getByText("Delivered Tue and Fri")).toBeVisible();
  await expect(row.getByRole("cell").nth(5)).toHaveText(lastOrder);

  // The dialog opens on what is saved; ticking none clears it.
  await owner.reload();
  await row.getByRole("button", { name: "Delivery days" }).click();
  await expect(days.getByLabel("Tue")).toBeChecked();
  await expect(days.getByLabel("Wed")).not.toBeChecked();
  await dialog.getByRole("button", { name: "Cancel" }).click();
  expect(ownerSaw.refused).toEqual([]);

  // Staff see the line and no action, and are refused nothing.
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const staff = await signedIn(browser, baseURL!);
  const { refused } = watch(staff);
  await staff.goto("/resellers");
  const staffRow = staff.getByRole("table").getByRole("row", { name: /Aling Rosa/ });
  await expect(staffRow.getByText("Delivered Tue and Fri")).toBeVisible();
  await expect(staffRow.getByRole("button", { name: "Delivery days" })).toHaveCount(0);
  expect(refused).toEqual([]);
});

test("phone: Resellers with a reseller's delivery days line and the Statement link fits 390 px", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, {
    ...CALENDAR_SEED,
    resellers: [[unbroken("R", 80), "0917 123 4567"]],
  });
  const id = await resellerIdOf(request, unbroken("R", 80));
  expect((await request.put(`${API}/resellers/${id}/delivery-days`, { headers: OWNER, data: { deliveryDays: [1, 3, 5, 6] } })).status()).toBe(200);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/resellers");
  await expect(visibleText(page, "Delivered Mon, Wed, Fri and Sat")).toBeVisible();
  await expectFits(page, "Resellers with delivery days");
  await expectInView(page.getByRole("button", { name: "Delivery days" }).filter({ visible: true }).first(), "Delivery days");
  await expectInView(page.getByRole("link", { name: "Statement" }).filter({ visible: true }).first(), "Statement");
});

// Reports (plan PI8). The four files of a period of delivery dates, saved from a fetch with the
// bearer token: the address holds the file's name and two dates, never a name or a number.
// Each with an amount the delivered order of 10 packs at 120 and 150 kg at 320 puts in it.
const REPORT_BUTTONS: [label: string, name: string, amount: string][] = [
  ["Orders", "orders", "48000.00"],
  ["Sales by reseller", "sales-by-reseller", "49200.00"],
  ["Sales by product", "sales-by-product", "48000.00"],
  ["Sales by delivery date", "sales-by-date", "49200.00"],
];

/** Every request the page sends to the API, as its address. */
function apiAddresses(page: Page) {
  const addresses: string[] = [];
  page.on("request", (r) => new URL(r.url()).pathname.startsWith("/api/") && addresses.push(decodeURIComponent(r.url())));
  return addresses;
}

/** The two dates of the screen on view: a screen left earlier stays in the page, hidden, with its own. */
async function typePeriod(page: Page, from: string, to: string) {
  await page.getByLabel("From").filter({ visible: true }).fill(from);
  await page.getByLabel("To", { exact: true }).filter({ visible: true }).fill(to);
}

test("reports: each button saves its file for the typed period, with the byte order mark, and no address holds a name or a number", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, CALENDAR_SEED);
  await pinSaturday(request);
  const orderId = await placeOrder(request, link, ORDINARY_LINES);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  const page = await signedIn(browser, baseURL!);
  const addresses = apiAddresses(page);

  await page.goto("/orders");
  await page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Reports", exact: true }).click();
  await expect(page.getByRole("heading", { name: "Reports" })).toBeVisible();
  await expect(page.getByText("These files hold your resellers' names and mobile numbers. Keep them safe.")).toBeVisible();
  await typePeriod(page, "2099-06-01", "2099-06-30");
  for (const [label, name, amount] of REPORT_BUTTONS) {
    const saved = page.waitForEvent("download");
    await page.getByRole("button", { name: label, exact: true }).click();
    const file = await saved;
    expect(file.suggestedFilename()).toBe(`county-${name}-2099-06-01-to-2099-06-30.csv`);
    const bytes = await readFile((await file.path())!);
    expect([...bytes.subarray(0, 3)], `${label} starts with the byte order mark`).toEqual([0xef, 0xbb, 0xbf]);
    expect(bytes.toString("utf8"), `${label} holds the delivered order`).toContain(amount);
  }
  await expect(page).toHaveURL(/\/reports$/);
  const exports = addresses.filter((address) => address.includes("/api/exports/"));
  expect(exports).toHaveLength(4);
  for (const address of addresses) {
    for (const secret of ["Aling", "Rosa", "917", "4567"]) expect(address, `${address} holds ${secret}`).not.toContain(secret);
  }

  // A period that ends before it starts is refused on the page, and nothing is asked.
  await typePeriod(page, "2099-06-30", "2099-06-01");
  await page.getByRole("button", { name: "Orders", exact: true }).click();
  await expect(page.getByText("Use a date on or after the start date")).toBeVisible();
  expect(addresses.filter((address) => address.includes("/api/exports/"))).toHaveLength(4);
});

test("reports: staff have no link, and /reports says only the owner can open it and asks the API for nothing", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  expect((await request.get(`${API}/exports/orders?from=2099-06-01&to=2099-06-30`, { headers: OWNER })).status()).toBe(403);
  const page = await signedIn(browser, baseURL!);
  const addresses = apiAddresses(page);

  await page.goto("/orders");
  const nav = page.getByRole("navigation", { name: "Dashboard" });
  await expect(nav.getByRole("link", { name: "Orders", exact: true })).toBeVisible();
  await expect(nav.getByRole("link", { name: "Reports", exact: true })).toHaveCount(0);
  await page.goto("/reports");
  await expect(page.getByText("Only the owner can open this page")).toBeVisible();
  await expect(page.getByRole("button", { name: "Sales by reseller" })).toHaveCount(0);
  expect(addresses.filter((address) => address.includes("/api/exports/"))).toEqual([]);
});

test("reports: signed out, /reports sends you to sign in", async ({ page }) => {
  await page.goto("/reports");
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole("button", { name: "Continue with Google" })).toBeVisible();
});

test("reports: an API from before them answers 404, and the download says so in plain words", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  await page.goto("/reports");
  await typePeriod(page, "2099-06-01", "2099-06-30");
  await page.getByRole("button", { name: "Orders", exact: true }).click();
  await expect(page.getByText("Could not download, try again")).toBeVisible();
  await expect(page).toHaveURL(/\/reports$/);
  expect(errors).toEqual([]);
});

test("phone: Reports fits 390 px", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/reports");
  await expect(page.getByRole("button", { name: "Sales by delivery date" })).toBeVisible();
  await expectFits(page, "Reports");
  for (const [label] of REPORT_BUTTONS) await expectInView(page.getByRole("button", { name: label, exact: true }), label);
  await expectInView(page.getByLabel("To", { exact: true }), "To");
});

// The statement of account (plan PI8): a reseller's delivered orders of a period and their totals,
// a page the owner prints. It is not a BIR document, and says so.
const NOT_FOR_INPUT_TAX = "THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX";

/** A reseller named in markup with one delivered order of ₱49,200.00 and one placed order of ₱320.00. */
async function statementBusiness(request: APIRequestContext, name = MARKUP): Promise<number> {
  const [link] = await freshBusiness(request, { ...CALENDAR_SEED, resellers: [[name, "0917 123 4567"]] });
  await pinSaturday(request);
  const delivered = await placeOrder(request, link, ORDINARY_LINES);
  await confirmOrder(request, delivered);
  await deliverOrder(request, delivered);
  await placeOrder(request, link, [["Tocino", 1]]);
  return resellerIdOf(request, name);
}

test("statement: from a reseller's row, for a typed period, the title, the business, the reseller, the period, the delivered orders, the totals and the line", async ({ browser, baseURL, request }) => {
  const id = await statementBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const addresses = apiAddresses(page);
  const dialogs: string[] = [];
  page.on("dialog", (dialog) => (dialogs.push(dialog.message()), dialog.dismiss()));

  await page.goto("/resellers");
  await page.getByRole("table").getByRole("row", { name: /img src/ }).getByRole("link", { name: "Statement" }).click();
  await expect(page).toHaveURL(new RegExp(`/resellers/${id}/statement$`));
  await expect(page.getByRole("heading", { name: "Statement of account" })).toBeVisible();
  await typePeriod(page, "2099-06-01", "2099-06-30");
  await page.getByRole("button", { name: "Show", exact: true }).click();

  // Resellers stays in the page, hidden, after the link is followed: only what is on screen counts.
  const main = page.getByRole("main");
  const shown = (text: string) => main.getByText(text, { exact: true }).filter({ visible: true });
  await expect(shown("Mon, 1 Jun 2099 to Tue, 30 Jun 2099")).toBeVisible();
  await expect(shown("Nena's Longganisa")).toBeVisible();
  await expect(shown(MARKUP)).toBeVisible();
  await expect(shown("0917 123 4567")).toBeVisible();
  const rows = main.getByRole("table").locator("tbody tr");
  await expect(rows).toHaveCount(1);
  // The order, its total, what is paid of it and what is left.
  await expect(rows.first().getByRole("cell")).toHaveText(["Sun, 14 Jun 2099", "#1", "₱49,200.00", "₱0.00", "₱49,200.00"]);
  await expect(main.getByText("₱320.00")).toHaveCount(0);
  const totals = main.getByRole("definition");
  await expect(main.getByRole("term").filter({ hasText: /^Delivered$/ })).toBeVisible();
  // Paid of the period, and the credit now; delivered and unpaid of the period, and owed now.
  await expect(totals.filter({ hasText: "₱0.00" })).toHaveCount(2);
  await expect(totals.filter({ hasText: "₱49,200.00" })).toHaveCount(3);
  await expect(shown("No payments in this period.")).toBeVisible();
  await expect(main.getByText(NOT_FOR_INPUT_TAX)).toBeVisible();
  await expect(main.locator("img")).toHaveCount(0);
  expect(await main.innerText()).not.toMatch(/invoice|receipt/i);
  expect(dialogs).toEqual([]);
  for (const address of addresses) {
    for (const secret of ["img", "917", "4567"]) expect(address, `${address} holds ${secret}`).not.toContain(secret);
  }

  // On paper: the statement and its line, without the dates' inputs or the Print button.
  await page.emulateMedia({ media: "print" });
  await expect(main.getByText(NOT_FOR_INPUT_TAX)).toBeVisible();
  await expect(page.getByLabel("From")).toBeHidden();
  await expect(page.getByRole("button", { name: "Print" })).toBeHidden();
  await page.emulateMedia({ media: "screen" });

  // A period that ends before it starts is refused on the page, and nothing is asked.
  const asked = addresses.length;
  await typePeriod(page, "2099-06-30", "2099-06-01");
  await page.getByRole("button", { name: "Show", exact: true }).click();
  await expect(page.getByText("Use a date on or after the start date")).toBeVisible();
  expect(addresses.slice(asked).filter((address) => address.includes("/statement"))).toEqual([]);
});

test("statement: staff have no Statement link, and a statement says only the owner can open it and asks the API for nothing", async ({ browser, baseURL, request }) => {
  const id = await statementBusiness(request, "Aling Rosa");
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  expect((await request.get(`${API}/resellers/${id}/statement?from=2099-06-01&to=2099-06-30`, { headers: OWNER })).status()).toBe(403);
  const page = await signedIn(browser, baseURL!);
  const addresses = apiAddresses(page);

  await page.goto("/resellers");
  await expect(page.getByRole("table").getByRole("row", { name: /Aling Rosa/ })).toBeVisible();
  await expect(page.getByRole("link", { name: "Statement" })).toHaveCount(0);
  await page.goto(`/resellers/${id}/statement`);
  await expect(page.getByText("Only the owner can open this page")).toBeVisible();
  await expect(page.getByText(NOT_FOR_INPUT_TAX)).toHaveCount(0);
  expect(addresses.filter((address) => address.includes("/statement"))).toEqual([]);
});

test("statement: signed out, a statement sends you to sign in", async ({ page }) => {
  await page.goto("/resellers/1/statement");
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole("button", { name: "Continue with Google" })).toBeVisible();
});

test("statement: an API from before it answers 404, and the page says so in plain words", async ({ browser, baseURL, request }) => {
  const id = await statementBusiness(request, "Aling Rosa");
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  await page.goto(`/resellers/${id}/statement`);
  await expect(page.getByText("Could not load the statement, try again")).toBeVisible();
  await expect(page.getByText(NOT_FOR_INPUT_TAX)).toHaveCount(0);
  expect(errors).toEqual([]);
});

test("phone: Statement fits 390 px with a name of 80 characters without a space", async ({ browser, baseURL, request }) => {
  const id = await statementBusiness(request, unbroken("R", 80));
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto(`/resellers/${id}/statement`);
  await typePeriod(page, "2099-06-01", "2099-06-30");
  await page.getByRole("button", { name: "Show", exact: true }).click();
  await expect(page.getByText(NOT_FOR_INPUT_TAX)).toBeVisible();
  await expectFits(page, "Statement");
  await expectInView(page.getByRole("button", { name: "Print" }), "Print");
  await expectInView(page.getByRole("button", { name: "Show", exact: true }), "Show");
});

// Found by the owner journey on the real stack (J1.14): Next keeps Reports in the page, hidden, after
// the owner moves on, and both screens named their date inputs period-from and period-to, so the
// statement's From and To labels could point at Reports' hidden inputs: which ones depends on the
// order of the two screens in the page, so the test asks for ids that are not shared.
test("statement: opened after Reports, its From and To are its own inputs", async ({ browser, baseURL, request }) => {
  await statementBusiness(request, "Aling Rosa");
  const page = await signedIn(browser, baseURL!);
  // Resellers first, then Reports, as in the journey: the screen opened later comes first in the page.
  await page.goto("/resellers");
  const nav = page.getByRole("navigation", { name: "Dashboard" });
  await expect(page.getByRole("table").getByRole("row", { name: /Aling Rosa/ })).toBeVisible();
  await nav.getByRole("link", { name: "Reports", exact: true }).click();
  await expect(page.getByRole("button", { name: "Sales by reseller" })).toBeVisible();
  await nav.getByRole("link", { name: "Resellers", exact: true }).click();
  await page.getByRole("table").getByRole("row", { name: /Aling Rosa/ }).getByRole("link", { name: "Statement" }).click();
  await expect(page.getByRole("heading", { name: "Statement of account" })).toBeVisible();
  // A label names the first element with its id, so an id the hidden screen also uses can name the hidden input.
  const ids = await page.evaluate(() => [...document.querySelectorAll("input[id]")].map((input) => input.id));
  expect(ids.length, "the statement's two dates and Reports' two hidden ones").toBe(4);
  expect(new Set(ids).size, `ids in the page: ${ids.join(", ")}`).toBe(ids.length);
  await expect(page.getByLabel("From").filter({ visible: true })).toHaveCount(1);
  await expect(page.getByLabel("To", { exact: true }).filter({ visible: true })).toHaveCount(1);
  await typePeriod(page, "2099-06-01", "2099-06-30");
  await page.getByRole("button", { name: "Show", exact: true }).click();
  await expect(page.getByRole("main").getByText("Mon, 1 Jun 2099 to Tue, 30 Jun 2099").filter({ visible: true })).toBeVisible();
});

// Import (plan PI8). The page reads the file and names every bad line; the API takes the rows, all
// or none, and refuses what only it can know. The files are bytes made here, never files on disk.
const csvFile = (text: string | Buffer, name = "list.csv") => ({ name, mimeType: "text/csv", buffer: Buffer.from(text) });
const importSection = (page: Page, kind: "products" | "resellers") => page.getByRole("region", { name: `Import ${kind}` });
/** The chooser of a products file opens once the units are there; setInputFiles does not wait for that. */
async function chooseFile(section: Locator, text: string | Buffer, name?: string) {
  await expect(section.getByLabel("Choose a CSV file")).toBeEnabled();
  await section.getByLabel("Choose a CSV file").setInputFiles(csvFile(text, name));
}
const importButton = (section: Locator) => section.getByRole("button", { name: "Import", exact: true });
const THREE_PRODUCTS = 'name,unit,price,minimum\r\nHamonado,pack,120,\r\nTocino,KG,"1,320.50",1.5\r\n=1+1,pc,15,3\r\n';

async function listed(request: APIRequestContext, kind: "products" | "resellers"): Promise<string[]> {
  const answer = await (await request.get(`${API}/${kind}`, { headers: OWNER })).json();
  return (answer.rows ?? answer.items ?? answer).map((row: { name: string }) => row.name).sort();
}

test("import: from Products, the owner picks a file, sees 3 rows, imports them and finds them on Products", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  const addresses = apiAddresses(page);
  await page.goto("/products");
  await expect(page.getByRole("heading", { name: "No products yet" })).toBeVisible();
  await page.getByRole("link", { name: "Import", exact: true }).click();
  await expect(page).toHaveURL(/\/import$/);
  await expect(page.getByRole("heading", { name: "Import", exact: true })).toBeVisible();

  const section = importSection(page, "products");
  await expect(importButton(section)).toBeDisabled();
  await chooseFile(section, THREE_PRODUCTS);
  await expect(section.getByText("3 rows", { exact: true })).toBeVisible();
  await importButton(section).click();
  await expect(section.getByText("Imported 3 products", { exact: true })).toBeVisible();
  // The file is done: a second click has nothing to import.
  await expect(importButton(section)).toBeDisabled();
  await shot(page, "import");

  await page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Products", exact: true }).click();
  const table = page.getByRole("table");
  await expect(table.getByRole("row", { name: /Hamonado/ })).toContainText("₱120.00");
  await expect(table.getByRole("row", { name: /Tocino/ })).toContainText("₱1,320.50");
  await expect(table.getByRole("row", { name: /Tocino/ })).toContainText("1.5 kg");
  await expect(table.getByRole("row", { name: /=1\+1/ })).toContainText("3 pc");
  expect(addresses.filter((address) => address.includes("import"))).toEqual([expect.stringMatching(/\/api\/imports\/products$/)]);
  expect(errors).toEqual([]);
});

test("import: a products file names the business's own units, and an unknown one is told which to use", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  expect((await request.post(`${API}/units`, { headers: OWNER, data: { name: "Tray", fractional: false } })).status()).toBe(201);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/import");
  const section = importSection(page, "products");
  await chooseFile(section, "name,unit,price\r\nEggs,crate,210\r\n");
  await expect(section.getByText("Line 2, Unit: Use one of your units: kg, pack, pc, Tray", { exact: true })).toBeVisible();
  await expect(importButton(section)).toBeDisabled();
  await chooseFile(section, "name,unit,price\r\nEggs,tray,210\r\n");
  await importButton(section).click();
  await expect(section.getByText("Imported 1 product", { exact: true })).toBeVisible();
  const { items } = await (await request.get(`${API}/products`, { headers: OWNER })).json();
  expect(items).toEqual([expect.objectContaining({ name: "Eggs", unit: "Tray", fractional: false })]);
});

test("import: resellers come in from their own link, and each kind's template is a file the page accepts", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  await expect(page.getByRole("heading", { name: "No resellers yet" })).toBeVisible();
  await page.getByRole("link", { name: "Import", exact: true }).click();
  for (const [kind, imported] of [
    ["products", "Imported 1 product"],
    ["resellers", "Imported 1 reseller"],
  ] as const) {
    const section = importSection(page, kind);
    await expect(section.getByText("The template has one example row: replace it with your own.")).toBeVisible();
    const saved = page.waitForEvent("download");
    await section.getByRole("button", { name: "Download a template" }).click();
    const file = await saved;
    expect(file.suggestedFilename()).toBe(`county-${kind}-template.csv`);
    await chooseFile(section, await readFile((await file.path())!));
    await expect(section.getByText("1 row", { exact: true })).toBeVisible();
    await importButton(section).click();
    await expect(section.getByText(imported, { exact: true })).toBeVisible();
  }
  await page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Resellers", exact: true }).click();
  await expect(page.getByRole("table").getByRole("row", { name: /Aling Rosa/ })).toContainText("0917 123 4567");
});

test("import: a file with a bad price names its line and column, and nothing can be imported until a good file is chosen", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/import");
  const section = importSection(page, "products");
  await chooseFile(section, "name,unit,price\r\nHamonado,pack,120\r\nTocino,kg,free\r\n");
  await expect(section.getByText("2 rows", { exact: true })).toBeVisible();
  const wrong = section.getByRole("listitem");
  await expect(wrong).toHaveCount(1);
  await expect(wrong).toHaveText("Line 3, Price: Enter a price above ₱0.00.");
  await expect(importButton(section)).toBeDisabled();
  await shot(page, "import-bad-price");

  // A file that is not UTF-8 is refused whole, and the line of the file before it is gone.
  await chooseFile(section, Buffer.from([0x6e, 0x61, 0x6d, 0x65, 0x0a, 0xf1]));
  await expect(section.getByText("Save the file as CSV UTF-8 (Comma delimited) and try again")).toBeVisible();
  await expect(wrong).toHaveCount(0);
  await expect(importButton(section)).toBeDisabled();

  await chooseFile(section, "name,unit,price\r\nHamonado,pack,120\r\nTocino,kg,320\r\n");
  await expect(section.getByText("Save the file as CSV UTF-8 (Comma delimited) and try again")).toHaveCount(0);
  await expect(importButton(section)).toBeEnabled();
  // The other kind's section has a file of its own.
  await expect(importButton(importSection(page, "resellers"))).toBeDisabled();
  expect(await listed(request, "products")).toEqual([]);
});

test("import: the rows the API refuses are named by their lines in the file, and none of the file is created", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: [["Hamonado", "pack", 120]], resellers: [["Aling Rosa", "0917 123 4567"]] });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/import");
  const products = importSection(page, "products");
  // The blank line counts: the lines are the file's own.
  await chooseFile(products, "name,unit,price\r\nTocino,kg,320\r\n\r\nhamonado,pack,99\r\nTOCINO,kg,1\r\n");
  await expect(products.getByText("3 rows", { exact: true })).toBeVisible();
  await importButton(products).click();
  await expect(products.getByRole("listitem")).toHaveText([
    "Line 4, Name: An active product already has this name",
    "Line 5, Name: This name is in the file more than once",
  ]);
  await expect(importButton(products)).toBeDisabled();

  const resellers = importSection(page, "resellers");
  await chooseFile(resellers, "name,mobile\r\nBen,6.39171E+11\r\nCora,+639171234567\r\n");
  await importButton(resellers).click();
  await expect(resellers.getByRole("listitem")).toHaveText([
    "Line 2, Mobile: Enter a Philippine mobile number",
    "Line 3, Mobile: Another reseller already has this number",
  ]);
  expect(await listed(request, "products")).toEqual(["Hamonado"]);
  expect(await listed(request, "resellers")).toEqual(["Aling Rosa"]);
});

test("import: after a request whose answer was lost, a second click creates the rows once", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  expect((await request.post(`${API}/__lose-import`)).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/import");
  const section = importSection(page, "products");
  await chooseFile(section, THREE_PRODUCTS);
  await importButton(section).click();
  await expect(section.getByText("Could not import, try again", { exact: true })).toBeVisible();
  await importButton(section).click();
  await expect(section.getByText("Imported 3 products", { exact: true })).toBeVisible();
  await expect(section.getByText("Could not import, try again")).toHaveCount(0);
  expect(await listed(request, "products")).toEqual(["=1+1", "Hamonado", "Tocino"]);
});

// A browser reports no change when the same file is chosen again, and a corrected file mostly is the
// same file: so opening the chooser drops the file before it, and the next choice is always a change.
test("import: choosing a file again starts from none, so a file corrected under its own name is read", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/import");
  const section = importSection(page, "products");
  const input = section.getByLabel("Choose a CSV file");
  await chooseFile(section, "name,unit,price\r\nHamonado,pack,free\r\n");
  await expect(section.getByRole("listitem")).toHaveCount(1);
  const opened = page.waitForEvent("filechooser");
  await input.click();
  const chooser = await opened;
  await expect(section.getByRole("listitem")).toHaveCount(0);
  expect(await input.inputValue()).toBe("");
  await chooser.setFiles(csvFile("name,unit,price\r\nHamonado,pack,120\r\n"));
  await expect(section.getByText("1 row", { exact: true })).toBeVisible();
  await expect(importButton(section)).toBeEnabled();
});

// A file on a network drive takes seconds to read. An import has no undo, so what a slow read brings
// after the owner has moved on must not take the place of the file the input names.
async function slowFiles(page: Page): Promise<{ finish: () => Promise<void> }> {
  await page.addInitScript(() => {
    const { promise, resolve } = Promise.withResolvers<void>();
    const read = Blob.prototype.arrayBuffer;
    const held: Promise<ArrayBuffer>[] = [];
    Blob.prototype.arrayBuffer = function () {
      if (!(this instanceof File) || this.name !== "slow.csv") return read.call(this);
      const slow = promise.then(() => read.call(this));
      held.push(slow);
      return slow;
    };
    const finishSlowFiles = async () => {
      resolve();
      return (await Promise.all(held)).length;
    };
    Object.assign(window, { finishSlowFiles });
  });
  return {
    finish: async () => {
      const read = await page.evaluate(() => (window as unknown as { finishSlowFiles: () => Promise<number> }).finishSlowFiles());
      expect(read, "slow files read").toBe(1);
      // The page shows what it was told in order: once it shows a file chosen after the slow read
      // ended, in the other section, it has shown whatever that read brought.
      const other = importSection(page, "resellers");
      await chooseFile(other, "name,mobile\r\nAling Rosa,0917 123 4567\r\n", "after.csv");
      await expect(other.getByRole("status")).toHaveText("1 row");
    },
  };
}
const SLOW_FILE = "name,unit,price\r\nHamonado,pack,120\r\nEmbutido,pack,60\r\n";

test("import: a file still being read when another is chosen never takes its place", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const slow = await slowFiles(page);
  await page.goto("/import");
  const section = importSection(page, "products");
  await chooseFile(section, SLOW_FILE, "slow.csv");
  await chooseFile(section, "name,unit,price\r\nTocino,kg,320\r\n", "new.csv");
  await expect(section.getByText("1 row", { exact: true })).toBeVisible();
  await slow.finish();
  await expect(section.getByRole("status")).toHaveText("1 row");
  await importButton(section).click();
  await expect(section.getByText("Imported 1 product", { exact: true })).toBeVisible();
  expect(await listed(request, "products")).toEqual(["Tocino"]);
});

test("import: opening the chooser drops a file still being read", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const slow = await slowFiles(page);
  await page.goto("/import");
  const section = importSection(page, "products");
  await chooseFile(section, SLOW_FILE, "slow.csv");
  const opened = page.waitForEvent("filechooser");
  await section.getByLabel("Choose a CSV file").click();
  await opened;
  await slow.finish();
  await expect(section.getByRole("status")).toBeEmpty();
  await expect(importButton(section)).toBeDisabled();
});

// A file dragged onto the input opens no chooser, so nothing but the choice itself drops the one before.
test("import: while a file is being read, the one before it cannot be imported", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const slow = await slowFiles(page);
  await page.goto("/import");
  const section = importSection(page, "products");
  await chooseFile(section, "name,unit,price\r\nTocino,kg,320\r\n", "old.csv");
  await expect(importButton(section)).toBeEnabled();
  await chooseFile(section, SLOW_FILE, "slow.csv");
  await expect(importButton(section)).toBeDisabled();
  await expect(section.getByRole("status")).toBeEmpty();
  await slow.finish();
  await expect(section.getByRole("status")).toHaveText("2 rows");
  await expect(importButton(section)).toBeEnabled();
});

test("import: staff have no link, and /import says only the owner can open it and asks the API for nothing", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  expect((await request.post(`${API}/imports/products`, { headers: OWNER, data: { idempotencyKey: randomUUID(), rows: [] } })).status()).toBe(403);
  const page = await signedIn(browser, baseURL!);
  const addresses = apiAddresses(page);
  for (const [path, row] of [
    ["/products", /Longganisa Hamonado/],
    ["/resellers", /Aling Rosa/],
  ] as const) {
    await page.goto(path);
    await expect(page.getByRole("table").getByRole("row", { name: row })).toBeVisible();
    await expect(page.getByRole("link", { name: "Import", exact: true })).toHaveCount(0);
  }
  await page.goto("/import");
  await expect(page.getByText("Only the owner can open this page")).toBeVisible();
  await expect(page.getByLabel("Choose a CSV file")).toHaveCount(0);
  expect(addresses.filter((address) => address.includes("/api/imports"))).toEqual([]);
});

test("import: signed out, /import sends you to sign in", async ({ page }) => {
  await page.goto("/import");
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole("button", { name: "Continue with Google" })).toBeVisible();
});

test("import: an API from before it answers 404, and the page says so in plain words", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  await page.goto("/import");
  // It has no units either, so a products file cannot be read.
  const products = importSection(page, "products");
  await expect(products.getByText("Could not load units, try again", { exact: true })).toBeVisible();
  await expect(products.getByLabel("Choose a CSV file")).toBeDisabled();
  const section = importSection(page, "resellers");
  await chooseFile(section, "name,mobile\r\nBen,0917 123 4567\r\n");
  await importButton(section).click();
  await expect(section.getByText("Could not import, try again", { exact: true })).toBeVisible();
  await expect(page).toHaveURL(/\/import$/);
  expect(errors).toEqual([]);
});

test("phone: Import fits 390 px with a long file name and a list of errors, and so do Products and Resellers with its link", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const page = await signedIn(browser, baseURL!, PHONE);
  for (const path of ["/products", "/resellers"]) {
    await page.goto(path);
    const link = page.getByRole("link", { name: "Import", exact: true });
    await expect(link).toBeVisible();
    await expectFits(page, `${path} with the Import link`);
    await expectInView(link, "Import");
  }
  await page.goto("/import");
  const section = importSection(page, "products");
  await chooseFile(section, `name,unit,price,minimum\r\n${"x".repeat(81)},pack,free,0.5\r\n${"Ham,pack,120,1,200\r\n"}`, `${unbroken("f", 120)}.csv`);
  await expect(section.getByRole("listitem")).toHaveCount(4);
  await expectFits(page, "Import with errors");
  for (const [control, what] of [
    [section.getByLabel("Choose a CSV file"), "Choose a CSV file"],
    [section.getByRole("button", { name: "Download a template" }), "Download a template"],
    [importButton(section), "Import"],
  ] as const) {
    await expectInView(control, what);
  }
  await shot(page, "import-phone");
});

// Units (plan PI9 A). The owner's own list; it opens from Products and has no link of its own in the navigation.
const unitRow = (page: Page, name: string) => page.getByRole("table").getByRole("row", { name: new RegExp(`^${name}\\b`) });
const optionsOf = async (select: Locator) => (await select.getByRole("option").allTextContents()).sort();

async function addUnit(page: Page, name: string, fractional = false): Promise<Locator> {
  await page.getByRole("button", { name: "Add unit" }).click();
  const dialog = page.getByRole("dialog", { name: "Add unit" });
  await dialog.getByLabel("Name").fill(name);
  if (fractional) await dialog.getByLabel("Takes fractions, such as 1.5: weighed or measured goods. This cannot be changed later").check();
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  return dialog;
}

test("units: the owner adds a Tray, puts a product on it, renames, retires and restores it", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: [["Itlog", "pc", 9]] });
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  await page.goto("/products");
  await page.getByRole("link", { name: "Units", exact: true }).click();
  await expect(page).toHaveURL(/\/products\/units$/);
  await expect(page.getByRole("heading", { name: "Units", level: 1 })).toBeVisible();
  await expect(unitRow(page, "kg")).toContainText("Takes fractions");
  await expect(unitRow(page, "pack")).toContainText("Whole numbers only");
  await expect(unitRow(page, "pc")).toBeVisible();

  await addUnit(page, "Tray");
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await expect(unitRow(page, "Tray")).toContainText("Whole numbers only");
  await addUnit(page, "Gram", true);
  await expect(unitRow(page, "Gram")).toContainText("Takes fractions");
  const twice = await addUnit(page, "tray");
  await expect(twice.getByText("Another active unit has that name.")).toBeVisible();
  await twice.getByLabel("Name").fill("   ");
  await twice.getByRole("button", { name: "Add", exact: true }).click();
  await expect(twice.getByText("Use 1 to 20 characters.")).toBeVisible();
  await twice.getByRole("button", { name: "Cancel" }).click();
  await shot(page, "units");

  const toProducts = () => page.getByRole("link", { name: "\u2190 Products" }).click();
  const toUnits = () => page.getByRole("link", { name: "Units", exact: true }).click();
  const product = page.getByRole("table").getByRole("row", { name: /Itlog/ });
  await toProducts();
  await product.getByRole("button", { name: "pc", exact: true }).click();
  const select = page.getByRole("table").getByLabel("Unit of Itlog");
  expect(await optionsOf(select)).toEqual(["Gram", "Tray", "kg", "pack", "pc"]);
  await select.selectOption("Tray");
  await expect(product.getByRole("button", { name: "Tray", exact: true })).toBeVisible();

  await toUnits();
  await unitRow(page, "Tray").getByRole("button", { name: "Tray", exact: true }).click();
  await page.getByRole("table").getByLabel("Name of Tray").fill("Flat");
  await page.getByRole("table").getByRole("button", { name: "Save" }).click();
  await expect(unitRow(page, "Flat")).toBeVisible();
  await expect(unitRow(page, "Tray")).toHaveCount(0);
  await unitRow(page, "Flat").getByRole("button", { name: "Retire" }).click();
  await expect(unitRow(page, "Flat")).toContainText("Retired");

  // The product keeps the retired unit; a new product is not offered it.
  await toProducts();
  await product.getByRole("button", { name: "Flat", exact: true }).click();
  expect(await optionsOf(select)).toEqual(["Flat (retired)", "Gram", "kg", "pack", "pc"]);
  await page.getByRole("button", { name: "Add product" }).click();
  expect(await optionsOf(page.getByLabel("Unit", { exact: true }))).toEqual(["Choose a unit", "Gram", "kg", "pack", "pc"]);
  await page.getByRole("dialog", { name: "Add product" }).getByRole("button", { name: "Cancel" }).click();

  await toUnits();
  await unitRow(page, "Flat").getByRole("button", { name: "Restore" }).click();
  await expect(unitRow(page, "Flat")).toContainText("Active");
  expect(errors).toEqual([]);
});

test("units: markup in a name is text, and a restore whose name is taken by now is refused", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products/units");
  await addUnit(page, "<i>Box</i>");
  await expect(page.getByRole("cell", { name: "<i>Box</i>" })).toBeVisible();
  await expect(page.locator("main i")).toHaveCount(0);

  await unitRow(page, "pack").getByRole("button", { name: "Retire" }).click();
  await expect(unitRow(page, "pack")).toContainText("Retired");
  await addUnit(page, "Pack");
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await unitRow(page, "pack").getByRole("button", { name: "Restore" }).click();
  await expect(page.getByText("Another active unit has that name.")).toBeVisible();
  await expect(unitRow(page, "pack")).toContainText("Retired");
});

test("units: staff have no link, /products/units says only the owner can open it, and Products asks for no units", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  expect((await request.get(`${API}/units`, { headers: OWNER })).status()).toBe(403);
  const page = await signedIn(browser, baseURL!);
  const { refused } = watch(page);
  const addresses = apiAddresses(page);
  await page.goto("/products");
  const row = page.getByRole("table").getByRole("row", { name: /Tocino/ });
  await expect(row.getByRole("cell", { name: "kg", exact: true })).toBeVisible();
  await expect(page.getByRole("link", { name: "Units", exact: true })).toHaveCount(0);
  await expect(page.getByText("Could not load units, try again")).toHaveCount(0);
  await page.goto("/products/units");
  await expect(page.getByText("Only the owner can open this page")).toBeVisible();
  expect(addresses.filter((address) => address.includes("/api/units"))).toEqual([]);
  expect(refused).toEqual([]);
});

test("units: signed out, /products/units sends you to sign in", async ({ page }) => {
  await page.goto("/products/units");
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole("button", { name: "Continue with Google" })).toBeVisible();
});

test("units: an API from before them answers 404, and the page says so in plain words", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  await page.goto("/products/units");
  await expect(page.getByText("Could not load units, try again")).toBeVisible();
  expect(errors).toEqual([]);
});

test("phone: Units fits 390 px with a name of 20 wide characters, and so does Products with its link", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  expect((await request.post(`${API}/units`, { headers: OWNER, data: { name: unbroken("W", 20), fractional: true } })).status()).toBe(201);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/products");
  const link = page.getByRole("link", { name: "Units", exact: true });
  await expect(link).toBeVisible();
  await expectFits(page, "Products with the Units link");
  for (const [control, what] of [
    [link, "Units"],
    [page.getByRole("link", { name: "Import", exact: true }), "Import"],
    [page.getByRole("button", { name: "Add product" }), "Add product"],
  ] as const) {
    await expectInView(control, what);
  }
  await link.click();
  const card = page.getByRole("listitem").filter({ hasText: unbroken("W", 20) });
  await expect(card).toBeVisible();
  await expect(page.getByRole("table")).toBeHidden();
  await expectFits(page, "Units");
  await expectInView(card.getByRole("button", { name: "Retire" }), "Retire");
  await shot(page, "units-phone");
});

// Selling units (plan PI9 B, E3): a product sold by the Pack and by the Case of 24, from the owner's
// dialog to her reseller's order, a quote and a delivery report.
const CASE_SEED: Seed = {
  products: [["Longganisa", "pack", 110]],
  resellers: [["Aling Rosa", "0917 123 4567"]],
};

async function addUnits(request: APIRequestContext, ...names: string[]): Promise<number[]> {
  const made = await Promise.all(names.map((name) => request.post(`${API}/units`, { headers: OWNER, data: { name, fractional: false } })));
  return Promise.all(made.map(async (unit) => (await unit.json()).id));
}

/** Longganisa by the pack at ₱110 and by a Case of 24 at ₱2,400, and Aling Rosa's link. */
async function caseBusiness(request: APIRequestContext): Promise<string> {
  const [link] = await freshBusiness(request, CASE_SEED);
  const [unitId] = await addUnits(request, "Case");
  const id = await productIdOf(request, "Longganisa");
  const added = await request.post(`${API}/products/${id}/selling-units`, {
    headers: OWNER,
    data: { variantId: await variantOf(request, id), unitId, contains: 24, price: 2400 },
  });
  expect(added.status()).toBe(201);
  return link;
}

/** The variant a product was made with, which a unit it is sold by is added to. */
async function variantOf(request: APIRequestContext, productId: number): Promise<number> {
  const { items } = await (await request.get(`${API}/products`, { headers: OWNER })).json();
  return items.find((product: { id: number }) => product.id === productId).sellingUnits[0].variantId;
}

const sellingUnits = (page: Page) => page.getByRole("dialog", { name: "Selling units of Longganisa" });
const openSellingUnits = (page: Page) => page.getByRole("button", { name: "Selling units of Longganisa" }).filter({ visible: true }).click();

test("selling units: the owner sells a product by the Case of 24 too, prices, retires and restores it", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CASE_SEED);
  await addUnits(request, "Case", "Tray");
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  await page.goto("/products");
  await openSellingUnits(page);
  const dialog = sellingUnits(page);
  const pack = dialog.getByRole("listitem").filter({ hasText: "pack" }).first();
  await expect(pack).toContainText("Base unit");
  await expect(pack.getByRole("button", { name: "₱110.00" })).toBeVisible();

  const add = dialog.getByRole("button", { name: "Add", exact: true });
  await add.click();
  await expect(dialog.getByText("Choose a unit", { exact: true }).filter({ visible: true }).last()).toBeVisible();
  await expect(dialog.getByText("Use a whole number from 2 to 1000.")).toBeVisible();
  await expect(dialog.getByText("Enter a price above ₱0.00.")).toBeVisible();
  // The base unit is not offered: the product is sold by it already.
  expect(await optionsOf(dialog.getByLabel("Unit", { exact: true }))).toEqual(["Case", "Choose a unit", "Tray", "kg", "pc"]);
  await dialog.getByLabel("Unit", { exact: true }).selectOption("Case");
  await dialog.getByLabel("How many pack it contains").fill("24");
  await dialog.getByLabel("Price", { exact: true }).fill("2,300");
  await add.click();
  const kase = dialog.getByRole("listitem").filter({ hasText: "Case" });
  await expect(kase).toContainText("1 Case = 24 pack");
  expect(await optionsOf(dialog.getByLabel("Unit", { exact: true }))).toEqual(["Choose a unit", "Tray", "kg", "pc"]);

  await kase.getByRole("button", { name: "₱2,300.00" }).click();
  await kase.getByLabel("Price by the Case").fill("0");
  await kase.getByRole("button", { name: "Save" }).click();
  await expect(kase.getByText("Enter a price above ₱0.00.")).toBeVisible();
  await kase.getByLabel("Price by the Case").fill("2400");
  await kase.getByRole("button", { name: "Save" }).click();
  await expect(kase.getByRole("button", { name: "₱2,400.00" })).toBeVisible();
  const sold = kase.getByRole("switch", { name: "Sell by the Case" });
  await sold.click();
  await expect(sold).not.toBeChecked();
  await sold.click();
  await expect(sold).toBeChecked();
  await shot(page, "selling-units");

  // The base unit's price is the product's.
  await pack.getByRole("button", { name: "₱110.00" }).click();
  await pack.getByLabel("Price by the pack").fill("115");
  await pack.getByRole("button", { name: "Save" }).click();
  await expect(pack.getByRole("button", { name: "₱115.00" })).toBeVisible();
  await dialog.getByRole("button", { name: "Done" }).click();
  await expect(page.getByRole("table").getByRole("button", { name: "₱115.00" })).toBeVisible();
  expect(errors).toEqual([]);
});

/**
 * The API saves what this request asks at once, but its answer reaches the page only once released.
 * With `times`, only that many requests are held. They are counted here and the route stays: an
 * expiring route is taken off as the answer goes out, and Playwright can then miss the page's next request.
 */
async function holdAnswer(page: Page, method: string, path: string | RegExp, { times = Infinity } = {}): Promise<() => void> {
  let release = () => {};
  const released = new Promise<void>((done) => (release = done));
  let held = 0;
  await page.route(path, async (route) => {
    if (route.request().method() !== method || held === times) return route.fallback();
    held += 1;
    const response = await route.fetch();
    await released;
    await route.fulfill({ response });
  });
  return release;
}

/** Waits until the page has this answer on screen. */
async function onScreen(page: Page, answer: Promise<Response>) {
  await (await answer).finished();
  await page.evaluate(() => new Promise((drawn) => requestAnimationFrame(() => requestAnimationFrame(drawn))));
}

/** Releases a held answer, and waits until the page has it on screen. */
async function letIn(page: Page, path: RegExp, release: () => void) {
  const answer = page.waitForResponse(path);
  release();
  await onScreen(page, answer);
}

/** Releases the held answer to a save, and waits until the products reloaded for it are on screen. */
async function letInAndReload(page: Page, path: RegExp, release: () => void) {
  const rows = page.waitForResponse(listRequests("products"));
  await letIn(page, path, release);
  await onScreen(page, rows);
}

test("selling units: a slow answer about one unit leaves what was saved of another as it is", async ({ browser, baseURL, request }) => {
  await caseBusiness(request);
  await addUnits(request, "Tray");
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openSellingUnits(page);
  const dialog = sellingUnits(page);
  const pack = dialog.getByRole("listitem").filter({ hasText: "Base unit" });
  const kase = dialog.getByRole("listitem").filter({ hasText: "1 Case = 24 pack" });
  const price = async (from: string, to: string) => {
    await kase.getByRole("button", { name: from }).click();
    await kase.getByLabel("Price by the Case").fill(to);
    await kase.getByRole("button", { name: "Save" }).click();
  };

  // The base unit is switched off; the Case is repriced before the answer to that arrives.
  const packId = (await (await request.get(`${API}/products`, { headers: OWNER })).json()).items[0].sellingUnits[0].id;
  const answerPack = await holdAnswer(page, "PUT", new RegExp(`/selling-units/${packId}$`));
  await pack.getByRole("switch").click();
  await price("₱2,400.00", "2500");
  await expect(kase.getByRole("button", { name: "₱2,500.00" })).toBeVisible();
  answerPack();
  await expect(pack.getByRole("switch")).not.toBeChecked();
  await expect(kase.getByRole("button", { name: "₱2,500.00" })).toBeVisible();

  // The same with a unit that is being added.
  const answerAdd = await holdAnswer(page, "POST", /\/selling-units$/);
  await dialog.getByLabel("Unit", { exact: true }).selectOption("Tray");
  await dialog.getByLabel("How many pack it contains").fill("30");
  await dialog.getByLabel("Price", { exact: true }).fill("3000");
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  await price("₱2,500.00", "2600");
  await expect(kase.getByRole("button", { name: "₱2,600.00" })).toBeVisible();
  answerAdd();
  await expect(dialog.getByText("1 Tray = 30 pack")).toBeVisible();
  await expect(kase.getByRole("button", { name: "₱2,600.00" })).toBeVisible();

  // The switch sends the price that is on screen: the saved one is not taken back.
  const sent = page.waitForRequest((r) => r.method() === "PUT");
  await kase.getByRole("switch").click();
  expect((await sent).postDataJSON()).toEqual({ price: 2600, active: false });
});

test("selling units: one unit takes one change at a time, its price or whether it is sold", async ({ browser, baseURL, request }) => {
  await caseBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openSellingUnits(page);
  const kase = sellingUnits(page).getByRole("listitem").filter({ hasText: "1 Case = 24 pack" });
  const sold = kase.getByRole("switch");
  const price = kase.getByRole("button", { name: "₱2,400.00" });

  const answer = await holdAnswer(page, "PUT", /\/selling-units\/\d+$/);
  await sold.click();
  await expect(price).toBeDisabled();
  answer();
  await expect(sold).not.toBeChecked();

  await price.click();
  await expect(sold).toBeDisabled();
  await kase.getByRole("button", { name: "Cancel" }).click();
  await expect(sold).toBeEnabled();
});

const SELLING_UNIT = /\/selling-units\/\d+$/;

test("selling units: a slow answer after Done leaves the price saved in the product's own row", async ({ browser, baseURL, request }) => {
  await caseBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openSellingUnits(page);
  const answer = await holdAnswer(page, "PUT", SELLING_UNIT, { times: 1 });
  const dialog = sellingUnits(page);
  await dialog.getByRole("listitem").filter({ hasText: "Base unit" }).getByRole("switch").click();
  await dialog.getByRole("button", { name: "Done" }).click();

  const row = page.getByRole("table").getByRole("row", { name: /Longganisa/ });
  await row.getByRole("button", { name: "₱110.00" }).click();
  await row.getByLabel("Price of Longganisa").fill("125");
  const reloaded = page.waitForResponse(listRequests("products"));
  await row.getByRole("button", { name: "Save" }).click();
  await reloaded;
  await expect(row.getByRole("button", { name: "₱125.00" })).toBeVisible();

  await letIn(page, SELLING_UNIT, answer);
  await expect(row.getByRole("button", { name: "₱125.00" })).toBeVisible();
  const sent = page.waitForRequest((r) => r.method() === "PUT");
  await row.getByRole("switch").click();
  expect((await sent).postDataJSON()).toEqual({ name: "Longganisa", unitId: 2, active: false, minOrderQuantity: 0 });
});

test("selling units: a slow answer after Done leaves the price saved in the dialog opened again", async ({ browser, baseURL, request }) => {
  await caseBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openSellingUnits(page);
  const answer = await holdAnswer(page, "PUT", SELLING_UNIT, { times: 1 });
  const dialog = sellingUnits(page);
  const kase = dialog.getByRole("listitem").filter({ hasText: "1 Case = 24 pack" });
  await kase.getByRole("switch").click();
  await dialog.getByRole("button", { name: "Done" }).click();

  await openSellingUnits(page);
  await kase.getByRole("button", { name: "₱2,400.00" }).click();
  await kase.getByLabel("Price by the Case").fill("2500");
  await kase.getByRole("button", { name: "Save" }).click();
  await expect(kase.getByRole("button", { name: "₱2,500.00" })).toBeVisible();

  await letIn(page, SELLING_UNIT, answer);
  await expect(kase.getByRole("button", { name: "₱2,500.00" })).toBeVisible();
  const sent = page.waitForRequest((r) => r.method() === "PUT");
  await kase.getByRole("switch").click();
  expect((await sent).postDataJSON()).toEqual({ price: 2500, active: true });
});

test("selling units: a slow answer after Done leaves the rows of a search made meanwhile", async ({ browser, baseURL, request }) => {
  await caseBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openSellingUnits(page);
  const answer = await holdAnswer(page, "PUT", SELLING_UNIT, { times: 1 });
  const dialog = sellingUnits(page);
  await dialog.getByRole("listitem").filter({ hasText: "1 Case = 24 pack" }).getByRole("switch").click();
  await dialog.getByRole("button", { name: "Done" }).click();
  await search(page, "Search products", "Longg");
  const row = page.getByRole("table").getByRole("row", { name: /Longganisa/ });
  await expect(row).toBeVisible();

  await letInAndReload(page, SELLING_UNIT, answer);
  await expect(row).toBeVisible();
});

const PRODUCT = /\/products\/\d+$/;

// Plan PI10, F3: the API refuses a price sent with a product.
test("products: a name and the switch are saved on the product, a price on its base selling unit", async ({ browser, baseURL, request }) => {
  await caseBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  const sent: { path: string; body: unknown }[] = [];
  page.on("request", (r) => {
    if (r.method() === "PUT") sent.push({ path: new URL(r.url()).pathname.replace(/\d+/g, "#"), body: r.postDataJSON() });
  });
  const row = page.getByRole("table").getByRole("row", { name: /Longganisa/ });
  await row.getByRole("button", { name: "Longganisa", exact: true }).click();
  await row.getByLabel("Name of Longganisa").fill("Longganisa Recado");
  await row.getByRole("button", { name: "Save" }).click();
  await expect(row.getByRole("button", { name: "Longganisa Recado", exact: true })).toBeVisible();
  await row.getByRole("switch").click();
  await expect(row.getByText("Inactive")).toBeVisible();
  await row.getByRole("switch").click();
  await expect(row.getByText("Active", { exact: true })).toBeVisible();
  await row.getByRole("button", { name: "₱110.00" }).click();
  await row.getByLabel("Price of Longganisa Recado").fill("0");
  await row.getByRole("button", { name: "Save" }).click();
  await expect(row.getByText("Enter a price above ₱0.00.")).toBeVisible();
  await row.getByLabel("Price of Longganisa Recado").fill("125");
  await row.getByRole("button", { name: "Save" }).click();
  await expect(row.getByRole("button", { name: "₱125.00" })).toBeVisible();

  const product = { name: "Longganisa Recado", unitId: 2, minOrderQuantity: 0 };
  expect(sent).toEqual([
    { path: "/api/products/#", body: { ...product, active: true } },
    { path: "/api/products/#", body: { ...product, active: false } },
    { path: "/api/products/#", body: { ...product, active: true } },
    { path: "/api/products/#/selling-units/#", body: { price: 125 } },
  ]);
  await page.reload();
  await expect(row.getByRole("button", { name: "₱125.00" })).toBeVisible();
});

test("products: a slow answer to a save leaves the rows of a search made meanwhile", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: [["Tocino", "kg", 320], ["Ham", "kg", 400]] });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  const table = page.getByRole("table");
  const answer = await holdAnswer(page, "PUT", PRODUCT, { times: 1 });
  await table.getByRole("row", { name: /Tocino/ }).getByRole("switch").click();
  await search(page, "Search products", "ham");
  await expect(table.getByRole("row")).toHaveCount(2); // the header and Ham

  await letInAndReload(page, PRODUCT, answer);
  await expect(table.getByRole("row", { name: /Ham/ })).toBeVisible();
  await expect(table.getByRole("row")).toHaveCount(2);
});

test("products: a slow answer to a save keeps the rows Load more brought meanwhile", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: NAMES.map((name, i) => [name, "pack", 10 + i]) });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  const table = page.getByRole("table");
  const answer = await holdAnswer(page, "PUT", PRODUCT, { times: 1 });
  await table.getByRole("row", { name: /Item 01/ }).getByRole("switch").click();
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(table.getByRole("row")).toHaveCount(52); // the header and 51 products

  await letInAndReload(page, PRODUCT, answer);
  await expect(table.getByRole("row")).toHaveCount(52);
  await expect(table.getByRole("row", { name: /Item 01/ }).getByRole("switch")).not.toBeChecked();
});

test("selling units: a refusal is said on the form, and markup in a unit's name is text", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CASE_SEED);
  await addUnits(request, "<i>Box</i>");
  await request.post(`${API}/units`, { headers: OWNER, data: { name: "Gram", fractional: true } });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openSellingUnits(page);
  const dialog = sellingUnits(page);
  await dialog.getByLabel("Unit", { exact: true }).selectOption("Gram");
  await dialog.getByLabel("How many pack it contains").fill("24");
  await dialog.getByLabel("Price", { exact: true }).fill("2400");
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  await expect(dialog.getByText("A unit that takes fractions cannot contain whole units")).toBeVisible();
  await dialog.getByLabel("Unit", { exact: true }).selectOption("<i>Box</i>");
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  await expect(dialog.getByText("1 <i>Box</i> = 24 pack")).toBeVisible();
  await expect(dialog.locator("i")).toHaveCount(0);
});

test("selling units: the reseller orders by the Case and by the pack, and the order, a quote and a report each show two lines", async ({ browser, baseURL, request }) => {
  const link = await caseBusiness(request);
  const id = await productIdOf(request, "Longganisa");
  const minimum = await request.put(`${API}/products/${id}`, { headers: OWNER, data: { name: "Longganisa", unitId: 2, minOrderQuantity: 20 } });
  expect(minimum.status()).toBe(200);

  const phone = await browser.newContext({ javaScriptEnabled: false, viewport: { width: PHONE, height: 844 } });
  const reseller = await phone.newPage();
  await reseller.goto(link);
  await expect(reseller.getByText("Longganisa", { exact: true })).toHaveCount(1);
  await expect(reseller.getByText("Minimum 20 pack per delivery date")).toBeVisible();
  await expect(reseller.getByText("Case of 24 pack · ₱2,400.00")).toBeVisible();
  await expectFits(reseller, "the order page with a product sold by two units");
  await shot(reseller, "selling-units-order-page");
  await reseller.getByLabel("Quantity of Longganisa, pack").fill("2");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("alert")).toContainText("this order brings you to 2 pack");
  await expect(reseller.getByLabel("Quantity of Longganisa, pack")).toHaveValue("2");
  await reseller.getByLabel("Quantity of Longganisa, Case").fill("1");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await expect(reseller.getByRole("cell", { name: "2 pack × ₱110.00" })).toBeVisible();
  await expect(reseller.getByRole("cell", { name: "1 Case × ₱2,400.00" })).toBeVisible();
  await expect(reseller.getByRole("cell", { name: "₱2,620.00" })).toBeVisible();

  const orderId = await orderIdOf(request, 1);
  await confirmOrder(request, orderId);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  await page.goto("/production-run");
  await expect(page.getByRole("row", { name: /Longganisa pack 26 1/ })).toBeVisible();
  await deliverOrder(request, orderId);
  await page.goto(`/orders/${orderId}`);
  const table = page.getByRole("table").first();
  await expect(table.getByRole("row", { name: /Longganisa 2 pack ₱110.00 ₱220.00/ })).toBeVisible();
  await expect(table.getByRole("row", { name: /Longganisa 1 Case ₱2,400.00 ₱2,400.00/ })).toBeVisible();

  await page.getByRole("button", { name: "Report a short delivery" }).click();
  const form = page.getByRole("dialog", { name: "Report a short delivery" });
  await form.getByLabel("Received quantity of Longganisa, Case").fill("0");
  await form.getByLabel("Received quantity of Longganisa, pack").fill("1");
  await form.getByRole("button", { name: "File report" }).click();
  const report = page.getByRole("region", { name: "Delivery report" });
  await expect(report.getByRole("row", { name: /Longganisa 1 of 2 pack ₱110.00 short/ })).toBeVisible();
  await expect(report.getByRole("row", { name: /Longganisa 0 of 1 Case ₱2,400.00 short/ })).toBeVisible();

  await page.goto("/quotes/new");
  await page.getByLabel("Reseller", { exact: true }).selectOption({ label: "Aling Rosa" });
  await expect(page.getByText("Case of 24 pack · ₱2,400.00")).toBeVisible();
  await page.getByLabel("Quantity of Longganisa, Case").fill("3");
  await page.getByLabel("Quantity of Longganisa, pack").fill("4");
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByRole("heading", { name: "Quote #Q1" })).toBeVisible();
  await expect(page.getByRole("row", { name: /Longganisa 4 pack ₱110.00 ₱440.00/ })).toBeVisible();
  await expect(page.getByRole("row", { name: /Longganisa 3 Case ₱2,400.00 ₱7,200.00/ })).toBeVisible();
  expect(errors).toEqual([]);
  await phone.close();
});

test("selling units: a price tier has a price for each unit, and the reseller on it pays that", async ({ browser, baseURL, request }) => {
  const link = await caseBusiness(request);
  const tier = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Gold" } })).json();
  const rosa = await resellerIdOf(request, "Aling Rosa");
  expect((await request.put(`${API}/resellers/${rosa}/price-tier`, { headers: OWNER, data: { priceTierId: tier.id } })).status()).toBe(200);
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/price-tiers/${tier.id}`);
  const table = page.getByRole("table");
  const kase = table.getByRole("row", { name: /Case of 24 pack/ });
  await expect(table.getByRole("row", { name: /Longganisa/ })).toHaveCount(2);
  await kase.getByRole("button", { name: "Base price" }).click();
  await table.getByLabel("Tier price of Longganisa, Case").fill("2200");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(kase.getByRole("button", { name: "₱2,200.00" })).toBeVisible();
  // The pack keeps the base price.
  await expect(table.getByRole("button", { name: "Base price" })).toHaveCount(1);

  const reseller = await browser.newPage();
  await reseller.goto(link);
  await expect(reseller.getByText("Case of 24 pack · ₱2,200.00")).toBeVisible();
  await expect(reseller.getByText("pack · ₱110.00", { exact: true })).toBeVisible();

  await kase.getByRole("button", { name: "Clear" }).click();
  await expect(kase.getByRole("button", { name: "Base price" })).toBeVisible();
  await reseller.reload();
  await expect(reseller.getByText("Case of 24 pack · ₱2,400.00")).toBeVisible();
});

test("selling units: staff have no button for them, and the API refuses them", async ({ browser, baseURL, request }) => {
  await caseBusiness(request);
  const id = await productIdOf(request, "Longganisa");
  const variantId = await variantOf(request, id);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const refused = await request.post(`${API}/products/${id}/selling-units`, { headers: OWNER, data: { variantId, unitId: 3, contains: 2, price: 1 } });
  expect(refused.status()).toBe(403);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await expect(page.getByRole("table").getByRole("row", { name: /Longganisa/ })).toBeVisible();
  await expect(page.getByRole("button", { name: /Selling units/ })).toHaveCount(0);
});

test("phone: the selling units dialog and a price tier with a Case fit 390 px, with a unit of 20 wide characters", async ({ browser, baseURL, request }) => {
  await caseBusiness(request);
  const [unitId] = await addUnits(request, unbroken("W", 20));
  const id = await productIdOf(request, "Longganisa");
  expect((await request.post(`${API}/products/${id}/selling-units`, { headers: OWNER, data: { variantId: await variantOf(request, id), unitId, contains: 1000, price: 9999999999.99 } })).status()).toBe(201);
  const tier = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Gold" } })).json();
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/products");
  await expectFits(page, "Products with the selling units button");
  await openSellingUnits(page);
  const dialog = sellingUnits(page);
  await expect(dialog.getByRole("listitem")).toHaveCount(3);
  const { scrollWidth, clientWidth } = await dialog.evaluate((d) => ({ scrollWidth: d.scrollWidth, clientWidth: d.clientWidth }));
  expect(scrollWidth, `the dialog's content is ${scrollWidth} px wide in ${clientWidth} px`).toBeLessThanOrEqual(clientWidth);
  const wide = dialog.getByRole("listitem").filter({ hasText: unbroken("W", 20) });
  await expectInView(wide.getByRole("switch"), "the switch of the wide unit");
  await wide.getByRole("button", { name: "₱9,999,999,999.99" }).click();
  await expectInView(wide.getByRole("button", { name: "Cancel" }), "Cancel of the price editor");
  await shot(page, "selling-units-phone");
  await page.goto(`/price-tiers/${tier.id}`);
  await expect(page.getByRole("listitem").filter({ hasText: "Case of 24 pack" })).toBeVisible();
  await expectFits(page, "a price tier with a wide unit");
});

// Variants (plan PI10 B, E1 to E3): one product in several sizes.
const variantsButton = (page: Page) => page.getByRole("button", { name: /variants of Longganisa$/i }).filter({ visible: true });
const variants = (page: Page) => page.getByRole("dialog", { name: "Variants of Longganisa" });
async function openVariants(page: Page) {
  await expect(variantsButton(page)).toBeVisible();
  await variantsButton(page).click();
}
const variantRow = (page: Page, label: string) => variants(page).getByRole("listitem").filter({ hasText: label });

/** Longganisa by the pack in 250 g at ₱110 and in 500 g at ₱210, as an owner makes it, and Aling Rosa's link. */
async function variantBusiness(request: APIRequestContext): Promise<string> {
  const [link] = await freshBusiness(request, CASE_SEED);
  const id = await productIdOf(request, "Longganisa");
  const first = await request.put(`${API}/products/${id}/variants/${await variantOf(request, id)}`, { headers: OWNER, data: { label: "250 g", active: true } });
  expect(first.status()).toBe(200);
  expect((await request.post(`${API}/products/${id}/variants`, { headers: OWNER, data: { label: "500 g", price: 210 } })).status()).toBe(201);
  return link;
}

test("variants: the owner labels what she sells now and adds a second size, and is pointed to the tier prices", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CASE_SEED);
  const page = await signedIn(browser, baseURL!, PHONE);
  const errors = failures(page);
  await page.goto("/products");
  await openVariants(page);
  const dialog = variants(page);
  await expect(dialog.getByRole("listitem")).toHaveCount(1);
  await expect(dialog.getByRole("listitem")).toContainText("No label");

  const add = dialog.getByRole("button", { name: "Add", exact: true });
  await add.click();
  await expect(dialog.getByText("Use 1 to 40 characters.")).toHaveCount(2);
  await expect(dialog.getByText("Enter a price above ₱0.00.")).toBeVisible();
  await dialog.getByLabel("Label of what you sell now").fill("250 g");
  await dialog.getByLabel("Label of the new variant").fill("500 g");
  await dialog.getByLabel("Price per pack").fill("210");
  await add.click();

  await expect(dialog.getByRole("listitem")).toHaveCount(2);
  await expect(variantRow(page, "250 g")).toContainText("pack ₱110.00");
  await expect(variantRow(page, "500 g")).toContainText("pack ₱210.00");
  await expect(dialog.getByRole("status")).toContainText("500 g is on sale at ₱210.00. Resellers on a price tier pay this price until you set a tier price.");
  await expect(dialog.getByRole("link", { name: "Price tiers" })).toHaveAttribute("href", "/price-tiers");
  await expect(dialog.getByLabel("Label of what you sell now")).toHaveCount(0);
  await expect(dialog.getByLabel("Label of the new variant")).toHaveValue("");
  await shot(page, "variants-phone");
  await dialog.getByRole("button", { name: "Done" }).click();
  await expect(variantsButton(page)).toHaveText("2 variants");
  await expectFits(page, "Products with a product of two variants");
  expect(errors).toEqual([]);
});

test("variants: a refused second size leaves the first label saved and the form as typed", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CASE_SEED);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openVariants(page);
  const dialog = variants(page);
  const sent: string[] = [];
  page.on("request", (r) => {
    if (/\/variants/.test(r.url())) sent.push(r.method());
  });
  await dialog.getByLabel("Label of what you sell now").fill("250 g");
  await dialog.getByLabel("Label of the new variant").fill("250 G");
  await dialog.getByLabel("Price per pack").fill("210");
  await dialog.getByRole("button", { name: "Add", exact: true }).click();

  await expect(dialog.getByText("An active variant already has this label")).toBeVisible();
  await expect(dialog.getByRole("listitem")).toHaveCount(1);
  await expect(dialog.getByRole("listitem")).toContainText("250 g");
  await expect(dialog.getByLabel("Label of what you sell now")).toHaveCount(0);
  await expect(dialog.getByLabel("Label of the new variant")).toHaveValue("250 G");
  await expect(dialog.getByLabel("Price per pack")).toHaveValue("210");
  expect(sent).toEqual(["PUT", "POST"]);

  await dialog.getByLabel("Label of the new variant").fill("500 g");
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  await expect(dialog.getByRole("listitem")).toHaveCount(2);
  await expect(dialog.getByText("An active variant already has this label")).toHaveCount(0);
  expect(sent).toEqual(["PUT", "POST", "POST"]);
});

test("variants: the owner renames, retires and restores a size, and sells one of them by the Case", async ({ browser, baseURL, request }) => {
  await variantBusiness(request);
  await addUnits(request, "Case");
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await expect(variantsButton(page)).toBeVisible();
  // Each size has units of its own, so the row has no one list of them to open.
  await expect(page.getByRole("button", { name: /^Selling units/ }).filter({ visible: true })).toHaveCount(0);
  await openVariants(page);

  await variantRow(page, "500 g").getByRole("button", { name: "500 g", exact: true }).click();
  const label = variants(page).getByLabel("Label of Longganisa · 500 g");
  await label.fill("250 G");
  await variants(page).getByRole("button", { name: "Save" }).click();
  await expect(variants(page).getByText("An active variant already has this label")).toBeVisible();
  await label.fill("<b>Half</b> kilo");
  await variants(page).getByRole("button", { name: "Save" }).click();
  const half = variantRow(page, "<b>Half</b> kilo");
  await expect(half).toBeVisible();
  await expect(variants(page).locator("b")).toHaveCount(0);

  const sold = half.getByRole("switch", { name: "Sell Longganisa · <b>Half</b> kilo" });
  await sold.click();
  await expect(sold).not.toBeChecked();
  await expect(half).toContainText("Retired");
  await sold.click();
  await expect(sold).toBeChecked();

  await half.getByRole("button", { name: "Selling units of Longganisa · <b>Half</b> kilo" }).click();
  const units = page.getByRole("dialog", { name: "Selling units of Longganisa · <b>Half</b> kilo" });
  await expect(units.getByRole("listitem")).toHaveCount(1);
  await units.getByLabel("Unit", { exact: true }).selectOption("Case");
  await units.getByLabel("How many pack it contains").fill("24");
  await units.getByLabel("Price", { exact: true }).fill("4800");
  await units.getByRole("button", { name: "Add", exact: true }).click();
  await expect(units.getByRole("listitem")).toHaveCount(2);
  await shot(page, "variant-selling-units");
  await units.getByRole("button", { name: "Done" }).click();
  await expect(half).toContainText("pack ₱210.00, Case of 24 pack ₱4,800.00");
  await expect(variantRow(page, "250 g")).toContainText("pack ₱110.00");
  await expect(variantRow(page, "250 g")).not.toContainText("Case");
});

test("variants: Escape in a label's editor cancels the rename alone, and the next one closes the dialog", async ({ browser, baseURL, request }) => {
  await variantBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openVariants(page);
  const dialog = variants(page);
  await dialog.getByLabel("Label of the new variant").fill("1 kg");
  await dialog.getByLabel("Price per pack").fill("400");
  await variantRow(page, "500 g").getByRole("button", { name: "500 g", exact: true }).click();
  const label = dialog.getByLabel("Label of Longganisa · 500 g");
  await label.fill("Half kilo");
  await label.press("Escape");

  await expect(label).toHaveCount(0);
  await expect(dialog).toBeVisible();
  await expect(variantRow(page, "500 g").getByRole("button", { name: "500 g", exact: true })).toBeVisible();
  await expect(dialog.getByLabel("Label of the new variant")).toHaveValue("1 kg");
  await expect(dialog.getByLabel("Price per pack")).toHaveValue("400");
  await page.keyboard.press("Escape");
  await expect(dialog).toHaveCount(0);
});

test("variants: a restore refused for its label is forgotten once the size is renamed", async ({ browser, baseURL, request }) => {
  await variantBusiness(request);
  const id = await productIdOf(request, "Longganisa");
  const { id: old } = await (await request.post(`${API}/products/${id}/variants`, { headers: OWNER, data: { label: "1 kg", price: 400 } })).json();
  expect((await request.put(`${API}/products/${id}/variants/${old}`, { headers: OWNER, data: { label: "500 g", active: false } })).status()).toBe(200);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openVariants(page);

  const retired = variants(page).getByRole("listitem").filter({ hasText: "₱400.00" });
  const sell = retired.getByRole("switch");
  await sell.click();
  await expect(retired.getByRole("alert")).toHaveText("An active variant already has this label");
  await expect(sell).not.toBeChecked();
  await retired.getByRole("button", { name: "500 g", exact: true }).click();
  await retired.getByLabel("Label of Longganisa · 500 g").fill("500 g old");
  await retired.getByRole("button", { name: "Save" }).click();
  await expect(retired.getByRole("button", { name: "500 g old", exact: true })).toBeVisible();
  await expect(retired.getByRole("alert")).toHaveCount(0);
  await sell.click();
  await expect(sell).toBeChecked();
});

test("variants: staff read them and have no control, and the API refuses them", async ({ browser, baseURL, request }) => {
  await variantBusiness(request);
  const id = await productIdOf(request, "Longganisa");
  const first = await variantOf(request, id);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  expect((await request.post(`${API}/products/${id}/variants`, { headers: OWNER, data: { label: "1 kg", price: 400 } })).status()).toBe(403);
  expect((await request.put(`${API}/products/${id}/variants/${first}`, { headers: OWNER, data: { label: "Small", active: false } })).status()).toBe(403);

  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await expect(variantsButton(page)).toHaveText("2 variants");
  await openVariants(page);
  await expect(variantRow(page, "250 g")).toContainText("pack ₱110.00");
  await expect(variantRow(page, "500 g")).toContainText("Active");
  const dialog = variants(page);
  await expect(dialog.getByRole("switch")).toHaveCount(0);
  await expect(dialog.getByRole("textbox")).toHaveCount(0);
  await expect(dialog.getByRole("button")).toHaveText(["Done"]);
});

test("phone: the variants dialog fits 390 px, with a label of 40 wide characters", async ({ browser, baseURL, request }) => {
  await variantBusiness(request);
  const id = await productIdOf(request, "Longganisa");
  const wideLabel = unbroken("W", 40);
  expect((await request.post(`${API}/products/${id}/variants`, { headers: OWNER, data: { label: wideLabel, price: 9999999999.99 } })).status()).toBe(201);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/products");
  await openVariants(page);
  const dialog = variants(page);
  const wide = variantRow(page, wideLabel);
  await expect(wide).toBeVisible();
  const { scrollWidth, clientWidth } = await dialog.evaluate((d) => ({ scrollWidth: d.scrollWidth, clientWidth: d.clientWidth }));
  expect(scrollWidth, `the dialog's content is ${scrollWidth} px wide in ${clientWidth} px`).toBeLessThanOrEqual(clientWidth);
  await expectInView(wide.getByRole("switch"), "the switch of the wide variant");
  await expectInView(wide.getByRole("button", { name: /^Selling units/ }), "Selling units of the wide variant");
  await wide.getByRole("button", { name: wideLabel, exact: true }).click();
  await expectInView(dialog.getByRole("button", { name: "Cancel" }), "Cancel of the label editor");
});

test("variants: a price tier has a product's sizes under its name, and a price for each", async ({ browser, baseURL, request }) => {
  await variantBusiness(request);
  const tier = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Gold" } })).json();
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/price-tiers/${tier.id}`);
  const table = page.getByRole("table");
  await expect(table.getByRole("rowheader", { name: "Longganisa" })).toHaveCount(1);
  await expect(table.getByRole("cell", { name: "Longganisa" })).toHaveCount(0);
  const half = table.getByRole("row", { name: /^500 g pack/ });
  await half.getByRole("button", { name: "Base price" }).click();
  await table.getByLabel("Tier price of Longganisa · 500 g, pack").fill("190");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(half.getByRole("button", { name: "₱190.00" })).toBeVisible();
  await expect(table.getByRole("row", { name: /^250 g pack/ }).getByRole("button", { name: "Base price" })).toBeVisible();

  await page.setViewportSize({ width: PHONE, height: 844 });
  await expect(page.getByRole("listitem").getByText("Longganisa", { exact: true })).toHaveCount(1);
  await expect(page.getByRole("listitem").getByText("500 g", { exact: true })).toBeVisible();
  await expectFits(page, "a price tier with a product of two variants");
  await shot(page, "tier-variants-phone");
});

test("variants: a new quote asks for each size that is sold, and not for a retired one", async ({ browser, baseURL, request }) => {
  await variantBusiness(request);
  const id = await productIdOf(request, "Longganisa");
  const added = await request.post(`${API}/products/${id}/variants`, { headers: OWNER, data: { label: "1 kg", price: 400 } });
  const { id: big } = await added.json();
  expect((await request.put(`${API}/products/${id}/variants/${big}`, { headers: OWNER, data: { label: "1 kg", active: false } })).status()).toBe(200);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/quotes/new");
  await expect(page.getByText("Longganisa · 250 g", { exact: true })).toBeVisible();
  await expect(page.getByText("Longganisa · 500 g", { exact: true })).toBeVisible();
  await expect(page.getByRole("spinbutton")).toHaveCount(2);
  await expectFits(page, "a new quote with a product of two variants");
  await page.getByLabel("Reseller", { exact: true }).selectOption({ label: "Aling Rosa" });
  await page.getByLabel("Quantity of Longganisa · 500 g, pack").fill("3");
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByRole("row", { name: /3 pack ₱210.00 ₱630.00/ })).toBeVisible();
});

/** Two packs of 250 g and three of 500 g, as the lines of an order or a quote. */
async function sizeLines(request: APIRequestContext): Promise<{ sellingUnitId: number; quantity: number }[]> {
  const { items } = await (await request.get(`${API}/products`, { headers: OWNER })).json();
  const sold = items.find((product: { name: string }) => product.name === "Longganisa").sellingUnits as { id: number; variantLabel: string }[];
  return [["250 g", 2] as const, ["500 g", 3] as const].map(([label, quantity]) => ({ sellingUnitId: sold.find((s) => s.variantLabel === label)!.id, quantity }));
}

/** An order of both sizes, placed through the reseller's link. */
async function orderSizes(request: APIRequestContext, link: string): Promise<number> {
  const placed = await request.post(`${resellerApi(link)}/orders`, { data: { idempotencyKey: randomUUID(), lines: await sizeLines(request), note: "" } });
  expect(placed.status()).toBe(201);
  return (await placed.json()).id;
}

test("variants: an order, a quote, the orders list and the production run name the size", async ({ browser, baseURL, request }) => {
  const link = await variantBusiness(request);
  const orderId = await orderSizes(request, link);
  await confirmOrder(request, orderId);
  const quote = await request.post(`${API}/quotes`, {
    headers: OWNER,
    data: { resellerId: await resellerIdOf(request, "Aling Rosa"), expiresOn: "2099-12-31", lines: await sizeLines(request) },
  });
  expect(quote.status()).toBe(201);

  const page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  await expect(page.getByText("2 pack Longganisa · 250 g, 3 pack Longganisa · 500 g").filter({ visible: true })).toBeVisible();
  for (const path of [`/orders/${orderId}`, `/quotes/${(await quote.json()).id}`]) {
    await page.goto(path);
    await expect(page.getByRole("row", { name: "Longganisa · 250 g 2 pack ₱110.00 ₱220.00" })).toBeVisible();
    await expect(page.getByRole("row", { name: "Longganisa · 500 g 3 pack ₱210.00 ₱630.00" })).toBeVisible();
  }
  await page.goto("/production-run");
  await expect(page.getByRole("row", { name: "Longganisa · 250 g pack 2 1" })).toBeVisible();
  await expect(page.getByRole("row", { name: "Longganisa · 500 g pack 3 1" })).toBeVisible();
  // What is printed is the page.
  await page.emulateMedia({ media: "print" });
  await expect(page.getByRole("cell", { name: "Longganisa · 500 g" })).toBeVisible();
});

test("variants: the owner reports a short delivery of one size, and the report names it", async ({ browser, baseURL, request }) => {
  const link = await variantBusiness(request);
  const orderId = await orderSizes(request, link);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto(`/orders/${orderId}`);
  await page.getByRole("button", { name: "Report a short delivery" }).click();
  const form = page.getByRole("dialog", { name: "Report a short delivery" });
  await expect(form.getByRole("spinbutton")).toHaveCount(2);
  await expect(form.getByText("Longganisa · 250 g", { exact: true })).toBeVisible();
  await expect(form.getByText("Longganisa · 500 g", { exact: true })).toBeVisible();
  await form.getByLabel("Received quantity of Longganisa · 250 g, pack").fill("1");
  await form.getByLabel("Received quantity of Longganisa · 500 g, pack").fill("1");
  await form.getByRole("button", { name: "File report" }).click();
  const report = page.getByRole("region", { name: "Delivery report" });
  await expect(report.getByRole("row", { name: "Longganisa · 250 g 1 of 2 pack ₱110.00 short" })).toBeVisible();
  await expect(report.getByRole("row", { name: "Longganisa · 500 g 1 of 3 pack ₱420.00 short" })).toBeVisible();
});

test("variants: the Audit log names the size a change is about, as text", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const size = { productName: "Longganisa", variantLabel: MARKUP };
  const seeded = await request.post(`${API}/__audit`, {
    data: {
      entries: [
        { ...size, action: "variant_created", changes: [{ field: "label", from: null, to: MARKUP }] },
        { ...size, action: "variant_updated", changes: [{ field: "label", from: "", to: MARKUP }] },
        { ...size, action: "selling_unit_updated", sellingUnitUnit: "Case", changes: [{ field: "price", from: "210.00", to: "190.00" }] },
      ],
    },
  });
  expect(seeded.status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/audit-log");
  await expect(page.getByText(`Added variant ${MARKUP} of product Longganisa`).filter({ visible: true })).toBeVisible();
  await expect(page.getByText(`Changed variant ${MARKUP} of product Longganisa`).filter({ visible: true })).toBeVisible();
  await expect(page.getByText(`Changed the unit Case of product Longganisa · ${MARKUP}`).filter({ visible: true })).toBeVisible();
  await expect(page.getByText(`Label: none → ${MARKUP}`).filter({ visible: true })).toHaveCount(2);
});

test("variants: the link to the price tiers leaves the dialog behind, and Back opens it again", async ({ browser, baseURL, request }) => {
  await variantBusiness(request);
  await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Gold" } });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openVariants(page);
  await variants(page).getByLabel("Label of the new variant").fill("1 kg");
  await variants(page).getByLabel("Price per pack").fill("400");
  await variants(page).getByRole("button", { name: "Add", exact: true }).click();
  await variants(page).getByRole("link", { name: "Price tiers" }).click();
  await expect(page.getByRole("heading", { name: "Price tiers", level: 1 })).toBeVisible();
  // The router keeps the page it left. A modal dialog still open on it would take every click.
  await expect.poll(() => page.evaluate(() => document.querySelectorAll("dialog:modal").length), "modal dialogs left open").toBe(0);
  await page.getByRole("link", { name: "Prices", exact: true }).filter({ visible: true }).click();
  await expect(page.getByRole("heading", { name: "Gold", level: 1 })).toBeVisible();
  await page.goBack();
  await page.goBack();
  await expect(variants(page)).toBeVisible();
  await variants(page).getByRole("button", { name: "Done" }).click();
  await expect(variants(page)).toHaveCount(0);
});

test("variants: from a second size to an order of both, on a phone with JavaScript off for the reseller", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, CASE_SEED);
  const tier = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Gold" } })).json();
  const rosa = await resellerIdOf(request, "Aling Rosa");
  expect((await request.put(`${API}/resellers/${rosa}/price-tier`, { headers: OWNER, data: { priceTierId: tier.id } })).status()).toBe(200);

  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/products");
  await openVariants(page);
  const dialog = variants(page);
  await dialog.getByLabel("Label of what you sell now").fill("250 g");
  await dialog.getByLabel("Label of the new variant").fill("500 g");
  await dialog.getByLabel("Price per pack").fill("210");
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  await dialog.getByRole("link", { name: "Price tiers" }).click();
  await page.getByRole("link", { name: "Prices", exact: true }).filter({ visible: true }).click();
  const card = page.getByRole("listitem").filter({ hasText: "Longganisa" });
  await card.getByRole("button", { name: "Base price" }).last().click();
  await card.getByLabel("Tier price of Longganisa · 500 g, pack").fill("190");
  await card.getByRole("button", { name: "Save" }).click();
  await expect(card.getByRole("button", { name: "₱190.00" })).toBeVisible();

  const phone = await browser.newContext({ javaScriptEnabled: false, viewport: { width: PHONE, height: 844 } });
  const reseller = await phone.newPage();
  await reseller.goto(link);
  await expect(reseller.getByRole("group", { name: "Longganisa" })).toHaveCount(1);
  await expect(reseller.getByText("Longganisa", { exact: true })).toHaveCount(1);
  await expect(reseller.getByText("₱110.00")).toBeVisible();
  await expect(reseller.getByText("₱190.00")).toBeVisible();
  await expectFits(reseller, "the order page with a product of two variants");
  await shot(reseller, "variants-order-page");
  await reseller.getByLabel("Quantity of Longganisa · 250 g, pack").fill("2");
  await reseller.getByLabel("Quantity of Longganisa · 500 g, pack").fill("3");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await expect(reseller.getByRole("row", { name: "Longganisa · 250 g 2 pack × ₱110.00 ₱220.00" })).toBeVisible();
  await expect(reseller.getByRole("row", { name: "Longganisa · 500 g 3 pack × ₱190.00 ₱570.00" })).toBeVisible();
  await expectFits(reseller, "the confirmation of an order of two variants");
  await shot(reseller, "variants-confirmation");
  await phone.close();
});

test("variants: a retired size leaves the reseller's page, and what was ordered keeps its label", async ({ browser, baseURL, request }) => {
  const link = await variantBusiness(request);
  const orderId = await orderSizes(request, link);
  await confirmOrder(request, orderId);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openVariants(page);
  await variants(page).getByRole("switch", { name: "Sell Longganisa · 500 g" }).click();
  await expect(variantRow(page, "500 g")).toContainText("Retired");

  const phone = await browser.newContext({ javaScriptEnabled: false, viewport: { width: PHONE, height: 844 } });
  const reseller = await phone.newPage();
  await reseller.goto(link);
  await expect(reseller.getByText("Longganisa · 250 g", { exact: true })).toBeVisible();
  await expect(reseller.getByRole("spinbutton")).toHaveCount(1);
  await expect(reseller.getByText("500 g")).toHaveCount(0);
  await reseller.goto(`${link}/orders/${orderId}`);
  await expect(reseller.getByRole("cell", { name: "Longganisa · 500 g" })).toBeVisible();
  await phone.close();

  await page.goto(`/orders/${orderId}`);
  await expect(page.getByRole("row", { name: "Longganisa · 500 g 3 pack ₱210.00 ₱630.00" })).toBeVisible();
  await page.goto("/production-run");
  await expect(page.getByRole("row", { name: "Longganisa · 250 g pack 2 1" })).toBeVisible();
  await expect(page.getByRole("row", { name: "Longganisa · 500 g pack 3 1" })).toBeVisible();
});

// Stock on hand (plan PI11 A, E1). The fake keeps a level and its movements for each variant and
// lowers it when an order is delivered, as the API does.
/** The branch the fake's business has: a write that names a variant says it too (plan PI15). */
const BRANCH = 1;

/** Starts to track a product, with `counted` for the first of its variants, the second and so on. */
async function trackStock(request: APIRequestContext, name: string, counted: (index: number) => number): Promise<{ productId: number; variantIds: number[] }> {
  const productId = await productIdOf(request, name);
  const { variants } = await (await request.get(`${API}/products/${productId}/stock`, { headers: OWNER })).json();
  const counts = (variants as { id: number; branchId: number; committed: number }[]).map(({ id, branchId, committed }, i) => ({ variantId: id, branchId, counted: counted(i), expectedCommitted: committed }));
  const started = await request.post(`${API}/products/${productId}/stock-tracking/start`, { headers: OWNER, data: { counts } });
  expect(started.status()).toBe(200);
  return { productId, variantIds: counts.map(({ variantId }) => variantId) };
}

async function adjustStock(request: APIRequestContext, variantId: number, reason: string, quantity: number, note = "") {
  const data = { branchId: BRANCH, reason, quantity, note, idempotencyKey: randomUUID() };
  expect((await request.post(`${API}/stock/${variantId}/adjustments`, { headers: OWNER, data })).status()).toBe(201);
}

const stockRow = (page: Page, name: string) => page.getByRole("table").first().getByRole("row").filter({ has: page.getByRole("link", { name, exact: true }) });
const historyRow = (page: Page, what: RegExp) => page.getByRole("table", { name: "History" }).getByRole("row", { name: what });

test("stock: the owner tracks a product from Products, receives, counts and reads who did it", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, STAFF_SEED);
  await placeOrder(request, link, [["Tocino", 5]]);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await page.getByRole("link", { name: "Stock", exact: true }).click();
  await expect(page).toHaveURL(/\/stock$/);
  await expect(page.getByRole("heading", { name: "Stock", level: 1 })).toBeVisible();
  await expect(page.getByRole("heading", { name: "No product is tracked yet" })).toBeVisible();
  await page.getByRole("link", { name: "Go to products" }).click();

  // What open orders hold is in the count, and the dialog says what that leaves.
  await page.getByRole("button", { name: "Track stock, Tocino" }).filter({ visible: true }).click();
  const start = page.getByRole("dialog", { name: "Track the stock of Tocino" });
  await expect(start.getByText("5 promised", { exact: true })).toBeVisible();
  await start.getByRole("button", { name: "Start tracking" }).click();
  await expect(start.getByText("Enter a number from 0 to 9999999.999, with up to 3 decimals.")).toBeVisible();
  await start.getByLabel("Tocino").fill("12");
  await expect(start.getByText("5 promised, so 7 available")).toBeVisible();
  await shot(page, "stock-start");
  await start.getByRole("button", { name: "Start tracking" }).click();
  await expect(start).toBeHidden();
  await expect(page.getByRole("button", { name: "Stop tracking, Tocino" }).filter({ visible: true })).toBeVisible();

  await page.getByRole("link", { name: "Stock", exact: true }).click();
  const row = stockRow(page, "Tocino");
  await expect(row).toContainText("12 on hand, 5 promised, 7 available");
  await expect(page.getByRole("link", { name: "Longganisa Hamonado" })).toHaveCount(0);

  await row.getByRole("button", { name: "Received or removed" }).click();
  const adjust = page.getByRole("dialog", { name: "Received or removed: Tocino" });
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(adjust.getByText("Choose a reason.")).toBeVisible();
  await adjust.getByLabel("Reason").selectOption("Damaged");
  await adjust.getByLabel("Quantity in kg").fill("13");
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(adjust.getByText("Only 12 on hand: count the stock instead")).toBeVisible();
  await adjust.getByLabel("Reason").selectOption("Received");
  await adjust.getByLabel("Quantity in kg").fill("10");
  await adjust.getByLabel("Note (optional)").fill(MARKUP);
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(adjust).toBeHidden();
  await expect(row).toContainText("22 on hand, 5 promised, 17 available");

  await row.getByRole("button", { name: "Count", exact: true }).click();
  const count = page.getByRole("dialog", { name: "Count Tocino" });
  await count.getByLabel("Counted in kg").fill("3");
  await count.getByRole("button", { name: "Save" }).click();
  await expect(count).toBeHidden();
  await expect(row).toContainText("3 on hand, 5 promised, short by 2");
  await shot(page, "stock-list");

  await row.getByRole("link", { name: "Tocino" }).click();
  await expect(page).toHaveURL(/\/stock\/\d+\?product=\d+$/);
  await expect(page.getByRole("heading", { name: "Tocino", level: 1 })).toBeVisible();
  await expect(visibleText(page, "3 on hand, 5 promised, short by 2")).toBeVisible();
  await expect(historyRow(page, /^Counted -19 3 .*\(owner\)/)).toBeVisible();
  await expect(historyRow(page, /^Received .*\+10 22 .*\(owner\)/)).toContainText(MARKUP);
  await expect(historyRow(page, /^First count \+12 12 .*\(owner\)/)).toBeVisible();
  await expect(page.locator("img[src=x]")).toHaveCount(0);
  const holding = page.getByRole("region", { name: "Open orders" });
  await expect(holding.getByRole("listitem")).toHaveCount(1);
  await expect(holding.getByRole("listitem")).toContainText("#1 · Aling Rosa");
  await expect(holding.getByRole("listitem")).toContainText("5 kg");
  await shot(page, "stock-history");
});

test("stock: a save on the history page brings its figures, its history and its open orders", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, STAFF_SEED);
  const { productId, variantIds } = await trackStock(request, "Tocino", () => 8);
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/stock/${variantIds[0]}?product=${productId}`);
  await expect(page.getByText("8 on hand, 0 promised, 8 available")).toBeVisible();
  await expect(page.getByText("No open order holds it.")).toBeVisible();

  // An order was delivered and another placed since the page was read.
  const delivered = await placeOrder(request, link, [["Tocino", 1.5]]);
  await confirmOrder(request, delivered);
  await deliverOrder(request, delivered);
  await placeOrder(request, link, [["Tocino", 2]]);
  await page.getByRole("button", { name: "Received or removed" }).click();
  const adjust = page.getByRole("dialog", { name: "Received or removed: Tocino" });
  await expect(adjust.getByText("6.5 on hand, 2 promised, 4.5 available")).toBeVisible();
  await adjust.getByLabel("Reason").selectOption("Spoiled");
  await adjust.getByLabel("Quantity in kg").fill("0.5");
  await adjust.getByRole("button", { name: "Save" }).click();

  await expect(page.getByText("6 on hand, 2 promised, 4 available").first()).toBeVisible();
  await expect(historyRow(page, /^Spoiled -0\.5 6 /)).toBeVisible();
  const delivery = historyRow(page, /^Delivered order #1 to Aling Rosa -1\.5 6\.5 /);
  await expect(delivery).toBeVisible();
  await expect(page.getByRole("region", { name: "Open orders" }).getByRole("listitem")).toContainText("#2 · Aling Rosa");
  await delivery.getByRole("link", { name: "order #1" }).click();
  await expect(page).toHaveURL(new RegExp(`/orders/${delivered}$`));
});

test("stock: Low stock only shows what to order again, and a row leaves it once enough is received", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const tocino = await trackStock(request, "Tocino", () => 4);
  await trackStock(request, "Longganisa Hamonado", () => 40);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock");
  const row = stockRow(page, "Tocino");
  await row.getByRole("button", { name: "Reorder point" }).click();
  const point = page.getByRole("dialog", { name: "Reorder point of Tocino" });
  await point.getByLabel("Order again at, in kg").fill("5");
  await point.getByRole("button", { name: "Save" }).click();
  await expect(row).toContainText("Low: order again at 5");

  const low = page.getByRole("switch", { name: "Low stock only" });
  await low.click();
  await expect(stockRow(page, "Longganisa Hamonado")).toHaveCount(0);
  await expect(row).toBeVisible();
  await row.getByRole("button", { name: "Received or removed" }).click();
  const adjust = page.getByRole("dialog", { name: "Received or removed: Tocino" });
  await adjust.getByLabel("Reason").selectOption("Received");
  await adjust.getByLabel("Quantity in kg").fill("20");
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Nothing is low.")).toBeVisible();
  await expect(row).toHaveCount(0);
  await low.click();
  await expect(row).toContainText("24 on hand");
  await expect(row).not.toContainText("Low");

  // The point is where it was set, and nothing typed clears it.
  await row.getByRole("button", { name: "Reorder point" }).click();
  await expect(point.getByLabel("Order again at, in kg")).toHaveValue("5");
  await point.getByLabel("Order again at, in kg").fill("");
  await point.getByRole("button", { name: "Save" }).click();
  await expect(point).toBeHidden();
  const { variants } = await (await request.get(`${API}/products/${tocino.productId}/stock`, { headers: OWNER })).json();
  expect(variants[0].reorderPoint).toBeNull();
});

test("stock: Load more shows both variants of a product that a page ends between, each once", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: ITEMS.slice(0, 50) });
  const last = await productIdOf(request, "Item 50");
  expect((await request.put(`${API}/products/${last}/variants/${await variantOf(request, last)}`, { headers: OWNER, data: { label: "250 g", active: true } })).status()).toBe(200);
  expect((await request.post(`${API}/products/${last}/variants`, { headers: OWNER, data: { label: "500 g", price: 210 } })).status()).toBe(201);
  for (const [name] of ITEMS.slice(0, 50)) await trackStock(request, name, (i) => 10 + i);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock");
  await expect(stockRow(page, "Item 50 · 250 g")).toHaveCount(1);
  await expect(stockRow(page, "Item 50 · 500 g")).toHaveCount(0);
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(stockRow(page, "Item 50 · 500 g")).toContainText("11 on hand");
  await expect(stockRow(page, "Item 50 · 250 g")).toHaveCount(1);
  await expect(page.getByRole("table").locator("tbody tr")).toHaveCount(51);
});

test("stock: a count that was overtaken keeps what was typed and says what is on hand now", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const { variantIds } = await trackStock(request, "Tocino", () => 8);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock");
  const row = stockRow(page, "Tocino");
  await row.getByRole("button", { name: "Count", exact: true }).click();
  const count = page.getByRole("dialog", { name: "Count Tocino" });
  await count.getByLabel("Counted in kg").fill("7.5");
  await adjustStock(request, variantIds[0], "received", 2);
  await count.getByRole("button", { name: "Save" }).click();
  await expect(count.getByRole("alert")).toContainText("On hand is now 10. It changed since you opened this");
  await expect(count.getByText("10 on hand, 0 promised, 10 available")).toBeVisible();
  await expect(count.getByLabel("Counted in kg")).toHaveValue("7.5");
  await count.getByRole("button", { name: "Save" }).click();
  await expect(count).toBeHidden();
  await expect(row).toContainText("7.5 on hand");
});

test("stock: a save whose answer was lost is made once, however often it is pressed", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  await trackStock(request, "Tocino", () => 8);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock");
  const row = stockRow(page, "Tocino");
  await row.getByRole("button", { name: "Received or removed" }).click();
  const adjust = page.getByRole("dialog", { name: "Received or removed: Tocino" });
  await adjust.getByLabel("Reason").selectOption("Received");
  await adjust.getByLabel("Quantity in kg").fill("10");
  await page.route(
    /\/adjustments$/,
    async (route) => {
      await route.fetch();
      await route.abort();
    },
    { times: 1 },
  );
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(adjust.getByRole("alert")).toContainText("Could not save, try again");
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(adjust).toBeHidden();
  await expect(row).toContainText("18 on hand");
});

test("stock: a product that is no longer tracked closes the dialog, and the owner stops and starts it again", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  await trackStock(request, "Tocino", () => 8);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock");
  await stockRow(page, "Tocino").getByRole("button", { name: "Count", exact: true }).click();
  const count = page.getByRole("dialog", { name: "Count Tocino" });
  await count.getByLabel("Counted in kg").fill("7");

  const other = await signedIn(browser, baseURL!);
  await other.goto("/products");
  await other.getByRole("button", { name: "Stop tracking, Tocino" }).filter({ visible: true }).click();
  const stop = other.getByRole("dialog", { name: "Stop tracking the stock of Tocino?" });
  await stop.getByRole("button", { name: "Stop tracking" }).click();
  await expect(stop).toBeHidden();
  await expect(other.getByRole("button", { name: "Track stock, Tocino" }).filter({ visible: true })).toBeVisible();

  await count.getByRole("button", { name: "Save" }).click();
  await expect(count).toBeHidden();
  await expect(page.getByText("Tocino is no longer tracked.")).toBeVisible();
  await expect(page.getByRole("heading", { name: "No product is tracked yet" })).toBeVisible();
});

test("stock: staff receive and count, and see no Reorder point and no tracking control", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const { productId, variantIds } = await trackStock(request, "Tocino", () => 8);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const { refused } = watch(page);
  await page.goto("/products");
  await expect(page.getByRole("table").getByText("Tocino")).toBeVisible();
  await expect(page.getByRole("button", { name: /track/i })).toHaveCount(0);
  await page.getByRole("link", { name: "Stock", exact: true }).click();
  const row = stockRow(page, "Tocino");
  await row.getByRole("button", { name: "Received or removed" }).click();
  const adjust = page.getByRole("dialog", { name: "Received or removed: Tocino" });
  await adjust.getByLabel("Reason").selectOption("Received");
  await adjust.getByLabel("Quantity in kg").fill("2");
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(row).toContainText("10 on hand");
  await expect(page.getByRole("button", { name: "Reorder point" })).toHaveCount(0);
  await page.goto(`/stock/${variantIds[0]}?product=${productId}`);
  await expect(historyRow(page, /^Received \+2 10 .*Ramon Cruz \(staff\)/)).toBeVisible();
  await expect(page.getByRole("button", { name: "Reorder point" })).toHaveCount(0);
  expect(refused).toEqual([]);
  // And the API refuses staff all three.
  expect((await request.put(`${API}/stock/${variantIds[0]}/reorder-point`, { headers: OWNER, data: { reorderPoint: 5 } })).status()).toBe(403);
  for (const action of ["start", "stop"]) {
    expect((await request.post(`${API}/products/${productId}/stock-tracking/${action}`, { headers: OWNER, data: {} })).status()).toBe(403);
  }
});

test("stock: a tracked product says so where a variant is added, and keeps its unit", async ({ browser, baseURL, request }) => {
  await variantBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openVariants(page);
  await expect(variants(page).getByText("Another size or kind of Longganisa, with its own price.")).toBeVisible();
  await expect(variants(page).getByText("count the new variant on Stock")).toHaveCount(0);
  await variants(page).getByRole("button", { name: "Done" }).click();

  await page.getByRole("button", { name: "Track stock, Longganisa" }).filter({ visible: true }).click();
  const start = page.getByRole("dialog", { name: "Track the stock of Longganisa" });
  await expect(start.getByText("From then on, orders above what is available are refused.")).toBeVisible();
  await start.getByLabel("Longganisa · 250 g").fill("40");
  await start.getByLabel("Longganisa · 500 g").fill("1.5");
  await start.getByRole("button", { name: "Start tracking" }).click();
  await expect(start.getByText("Enter a whole number from 0 to 9999999.")).toHaveCount(1);
  await start.getByLabel("Longganisa · 500 g").fill("0");
  await start.getByRole("button", { name: "Start tracking" }).click();
  await expect(start).toBeHidden();
  await openVariants(page);
  await expect(variants(page).getByText("This product is tracked: count the new variant on Stock before resellers can order it.")).toBeVisible();
  await variants(page).getByRole("button", { name: "Done" }).click();

  await page.getByRole("table").getByRole("button", { name: "pack", exact: true }).click();
  await page.getByRole("table").getByLabel("Unit of Longganisa").selectOption("kg");
  await expect(page.getByText("This product is in use; its unit cannot change.")).toBeVisible();
  await expect(page.getByRole("table").getByRole("button", { name: "pack", exact: true })).toBeVisible();
});

test("stock: signed out, both screens send you to sign in", async ({ page }) => {
  for (const path of ["/stock", "/stock/1000?product=1"]) {
    await page.goto(path);
    await expect(page).toHaveURL(/\/$/);
    await expect(page.getByRole("button", { name: "Continue with Google" })).toBeVisible();
  }
});

test("stock: a history that is not there says so, and an API from before stock has none", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const { productId, variantIds } = await trackStock(request, "Tocino", () => 8);
  const page = await signedIn(browser, baseURL!);
  for (const path of [`/stock/999?product=${productId}`, "/stock/999?product=999", `/stock/${variantIds[0]}`, `/stock/x?product=${productId}`]) {
    await page.goto(path);
    await expect(page.getByRole("heading", { name: "Stock not found" }), path).toBeVisible();
    await expect(page.getByRole("link", { name: "Go to stock" })).toBeVisible();
  }

  await request.post(`${API}/__legacy`);
  await page.goto("/stock");
  await expect(page.getByText("Stock is not available yet. Try again in a few minutes.")).toBeVisible();
  await page.goto("/products");
  await expect(page.getByRole("table").getByText("Tocino")).toBeVisible();
  await expect(page.getByRole("button", { name: /track/i })).toHaveCount(0);
});

test("phone: the Products header fits 390 px with Price tiers for the owner and without it for staff, and Stock is in the bar", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/products");
  await expect(page.getByRole("button", { name: "Track stock, Tocino" }).filter({ visible: true })).toBeVisible();
  await expectFits(page, "Products for the owner");
  const tiers = page.getByRole("link", { name: "Price tiers", exact: true });
  for (const [control, what] of [
    [tiers, "Price tiers"],
    [page.getByRole("link", { name: "Import", exact: true }), "Import"],
    [page.getByRole("link", { name: "Units", exact: true }), "Units"],
    [page.getByRole("button", { name: "Add product" }), "Add product"],
  ] as const) {
    await expectInView(control, what);
  }
  await shot(page, "stock-products-phone");
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  await page.reload();
  await expect(page.getByRole("heading", { name: "Products", level: 1 })).toBeVisible();
  await expect(page.getByRole("button", { name: "Add product" })).toHaveCount(0);
  await expect(tiers).toHaveCount(0);
  await expectFits(page, "Products for staff");
  await page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Stock", exact: true }).click();
  await expect(page).toHaveURL(/\/stock$/);
  await expect(page.getByRole("link", { name: "← Products" })).toHaveCount(0);
  await expectFits(page, "Stock for staff");
});

const STOCK_NAMES: [what: string, name: string, label: string, unit: string][] = [
  ["ordinary names", "Tocino", "250 g", "pack"],
  ["names without a space", unbroken("P", 80), unbroken("W", 40), unbroken("W", 20)],
];
for (const [what, name, label, unit] of STOCK_NAMES) {
  test(`phone: the Stock list, a history and the four dialogs fit 390 px with ${what}`, async ({ browser, baseURL, request }) => {
    const [link] = await freshBusiness(request, { products: [[name, "pack", 120]], resellers: [[what === "ordinary names" ? "Aling Rosa" : unbroken("R", 80), "0917 123 4567"]] });
    const productId = await productIdOf(request, name);
    if (unit !== "pack") {
      const [unitId] = await addUnits(request, unit);
      expect((await request.put(`${API}/products/${productId}`, { headers: OWNER, data: { name, unitId } })).status()).toBe(200);
    }
    expect((await request.put(`${API}/products/${productId}/variants/${await variantOf(request, productId)}`, { headers: OWNER, data: { label, active: true } })).status()).toBe(200);
    await placeOrder(request, link, [[name, 9999]]);
    const page = await signedIn(browser, baseURL!, PHONE);
    const dialogFits = async (title: string, dialogName: string) => {
      const dialog = page.getByRole("dialog", { name: title });
      await expect(dialog.getByRole("textbox").first().or(dialog.getByText("starting again needs a new count"))).toBeVisible();
      const { scrollWidth, clientWidth } = await dialog.evaluate((el) => ({ scrollWidth: el.scrollWidth, clientWidth: el.clientWidth }));
      expect(scrollWidth, `${dialogName} with ${what}`).toBeLessThanOrEqual(clientWidth);
      for (const button of await dialog.getByRole("button").all()) await expectInView(button, `${dialogName}: ${await button.innerText()}`);
      await expectFits(page, dialogName);
      await shot(page, `stock-${dialogName}-phone-${name.length}`);
      return dialog;
    };

    await page.goto("/products");
    await page.getByRole("button", { name: `Track stock, ${name}` }).filter({ visible: true }).click();
    const start = await dialogFits(`Track the stock of ${name}`, "start");
    await start.getByRole("textbox").fill("9999999");
    await start.getByRole("button", { name: "Start tracking" }).click();
    await expect(start).toBeHidden();
    await page.getByRole("button", { name: `Stop tracking, ${name}` }).filter({ visible: true }).click();
    await (await dialogFits(`Stop tracking the stock of ${name}?`, "stop")).getByRole("button", { name: "Cancel" }).click();

    const { variants } = await (await request.get(`${API}/products/${productId}/stock`, { headers: OWNER })).json();
    expect((await request.put(`${API}/stock/${variants[0].id}/reorder-point`, { headers: OWNER, data: { branchId: BRANCH, reorderPoint: 9999999 } })).status()).toBe(200);
    await adjustStock(request, variants[0].id, "damaged", 1, unbroken("N", 200));
    await page.goto("/stock");
    const full = `${name} · ${label}`;
    const card = page.getByRole("listitem").filter({ has: page.getByRole("link", { name: full }) });
    await expect(card).toContainText("Low: order again at 9999999");
    await expect(page.getByRole("table")).toBeHidden();
    await expectFits(page, "the Stock list");
    for (const button of await card.getByRole("button").all()) await expectInView(button, `the Stock list: ${await button.innerText()}`);
    await shot(page, `stock-list-phone-${name.length}`);
    for (const [button, title, dialogName] of [
      ["Received or removed", `Received or removed: ${full}`, "adjust"],
      ["Count", `Count ${full}`, "count"],
      ["Reorder point", `Reorder point of ${full}`, "reorder"],
    ]) {
      await card.getByRole("button", { name: button, exact: true }).click();
      await (await dialogFits(title, dialogName)).getByRole("button", { name: "Cancel" }).click();
    }

    await card.getByRole("link", { name: full }).click();
    await expect(page.getByRole("region", { name: "Open orders" }).getByRole("listitem")).toBeVisible();
    await expect(page.getByText("First count").filter({ visible: true })).toBeVisible();
    await expectFits(page, "the history");
    await shot(page, `stock-history-phone-${name.length}`);
  });
}

// Lots and expiry (plan PI12 A, E1). The day is pinned, for the page and for the fake.
const LOTS_DAY = "2027-02-14T02:00:00Z";

/** Turns the lots of Tocino on, with 4 kg of it counted before. */
async function lotBusiness(request: APIRequestContext): Promise<{ link: string; productId: number; variantId: number }> {
  const [link] = await freshBusiness(request, STAFF_SEED);
  const { productId, variantIds } = await trackStock(request, "Tocino", () => 4);
  await switchLots(request, productId, "start");
  return { link, productId, variantId: variantIds[0] };
}

async function switchLots(request: APIRequestContext, productId: number, action: "start" | "stop") {
  expect((await request.post(`${API}/products/${productId}/lot-tracking/${action}`, { headers: OWNER, data: {} })).status()).toBe(200);
}

async function receiveLot(request: APIRequestContext, variantId: number, code: string, expiresOn: string | null, quantity: number): Promise<number> {
  const received = await request.post(`${API}/stock/${variantId}/lots`, { headers: OWNER, data: { branchId: BRANCH, reason: "received", quantity, code, expiresOn, idempotencyKey: randomUUID() } });
  expect(received.status()).toBe(201);
  return (await received.json()).lot.id;
}

/** A line of a list that is a table on a wide screen and cards on a phone. */
const lineOf = (list: Locator | Page, text: string | RegExp) => list.getByRole("row").or(list.getByRole("listitem")).filter({ hasText: text });
const lotLine = (page: Page, name: string) => lineOf(page.getByRole("region", { name: "Lots" }), name);
const movedLine = (page: Page, what: RegExp) => lineOf(page.getByRole("region", { name: "History" }), what);

for (const width of [1280, PHONE]) {
  test(`lots at ${width} px: the owner turns them on; staff receive two, write off from one and count one, each shown with no reload`, async ({ browser, baseURL, request }) => {
    await freshBusiness(request, STAFF_SEED);
    const { variantIds } = await trackStock(request, "Tocino", () => 4);
    const page = await signedIn(browser, baseURL!, width);
    const errors = failures(page);
    await pinDay(request, LOTS_DAY, page);

    await page.goto("/products");
    await page.getByRole("button", { name: "Track lots, Tocino" }).click();
    const on = page.getByRole("dialog", { name: "Track the lots of Tocino" });
    await expect(on.getByText("What is on hand now stays without a lot.")).toBeVisible();
    await expectFits(page, "the dialog that turns lots on");
    await on.getByRole("button", { name: "Track lots" }).click();
    await expect(on).toBeHidden();
    await expect(page.getByRole("button", { name: "Stop lot tracking, Tocino" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Stop tracking, Tocino" })).toHaveCount(0);
    await expectFits(page, "Products with a product tracked by lot");
    await shot(page, `lots-products-${width}`);

    expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
    await page.goto("/stock");
    const row = lineOf(page, "Tocino");
    await expect(row.getByRole("button", { name: "Received or removed" })).toHaveCount(0);
    await row.getByRole("link", { name: "Receive into a lot" }).click();
    await expect(page).toHaveURL(new RegExp(`/stock/${variantIds[0]}\\?product=\\d+$`));
    await expect(page.getByText("4 without a lot")).toBeVisible();
    await expect(page.getByText("No lot has stock.")).toBeVisible();

    const receive = page.getByRole("dialog", { name: "Receive into a lot: Tocino" });
    await page.getByRole("button", { name: "Receive into a lot" }).click();
    await receive.getByRole("button", { name: "Save" }).click();
    await expect(receive.getByText("Choose a reason.")).toBeVisible();
    await expect(receive.getByText("Give a lot code or an expiry date.")).toBeVisible();
    await receive.getByLabel("Reason").selectOption("Received");
    await receive.getByLabel("Quantity in kg").fill("10");
    await receive.getByLabel("Lot code").fill("A1");
    await receive.getByLabel("Expiry date").fill("2072-02-20");
    await receive.getByRole("button", { name: "Save" }).click();
    await expect(receive.getByText("Check the year.")).toBeVisible();
    await receive.getByLabel("Expiry date").fill("2027-02-20");
    await expect(receive.getByText("This date has passed.")).toHaveCount(0);
    await expectFits(page, "the dialog that receives");
    await receive.getByRole("button", { name: "Save" }).click();
    await expect(receive).toBeHidden();
    const a1 = lotLine(page, "A1, expires 20 Feb 2027");
    await expect(a1).toContainText("10");
    await expect(a1).toContainText("Expires in 6 days");
    await expect(page.getByText("14 on hand, 0 promised, 14 available").first()).toBeVisible();
    await expect(movedLine(page, /Received.*\+10/)).toContainText("A1, expires 20 Feb 2027");

    // Goods found expired are recorded, with no code, and marked.
    await page.getByRole("button", { name: "Receive into a lot" }).click();
    await receive.getByLabel("Reason").selectOption("Returned by a reseller");
    await receive.getByLabel("Quantity in kg").fill("2");
    await receive.getByLabel("Expiry date").fill("2027-02-13");
    await expect(receive.getByText("This date has passed.")).toBeVisible();
    await receive.getByRole("button", { name: "Save" }).click();
    await expect(receive).toBeHidden();
    await expect(lotLine(page, "Expires 13 Feb 2027")).toContainText("Expired");

    await a1.getByRole("button", { name: "Remove" }).click();
    const remove = page.getByRole("dialog", { name: "Remove from lot: A1, expires 20 Feb 2027" });
    await expect(remove.getByText("10 kg in this lot")).toBeVisible();
    await expect(remove.getByRole("option", { name: "Received" })).toHaveCount(0);
    await remove.getByLabel("Reason").selectOption("Damaged");
    await remove.getByLabel("Quantity in kg").fill("11");
    await remove.getByRole("button", { name: "Save" }).click();
    await expect(remove.getByText("Only 10 in this lot: count it instead")).toBeVisible();
    await remove.getByLabel("Quantity in kg").fill("3");
    await expectFits(page, "the dialog that writes off");
    await remove.getByRole("button", { name: "Save" }).click();
    await expect(remove).toBeHidden();
    await expect(a1).toContainText("7");
    await expect(movedLine(page, /Damaged.*-3/)).toContainText("A1, expires 20 Feb 2027");

    await a1.getByRole("button", { name: "Count" }).click();
    const count = page.getByRole("dialog", { name: "Count lot: A1, expires 20 Feb 2027" });
    await expect(count.getByText("7 kg in this lot")).toBeVisible();
    await count.getByLabel("Counted in kg").fill("6.5");
    await expectFits(page, "the dialog that counts a lot");
    await count.getByRole("button", { name: "Save" }).click();
    await expect(count).toBeHidden();
    await expect(a1).toContainText("6.5");
    await expect(movedLine(page, /Counted.*-0\.5/)).toContainText("A1, expires 20 Feb 2027");

    // The dialogs of the whole variant bring the lots too: 12.5 on hand, 4 of it in no lot.
    await receiveLot(request, variantIds[0], "B2", null, 5);
    await page.getByRole("button", { name: "Count", exact: true }).click();
    const whole = page.getByRole("dialog", { name: "Count Tocino" });
    await expect(whole.getByText("17.5 on hand, 2 expired, 0 promised, 15.5 available")).toBeVisible();
    await whole.getByLabel("Counted in kg").fill("16.5");
    await whole.getByRole("button", { name: "Save" }).click();
    await expect(page.getByText("3 without a lot")).toBeVisible();
    await expect(lotLine(page, "B2, no expiry date")).toContainText("5");

    await page.getByRole("button", { name: "Removed without a lot" }).click();
    const adjust = page.getByRole("dialog", { name: "Removed without a lot: Tocino" });
    await expect(adjust.getByRole("option", { name: "Received" })).toHaveCount(0);
    await adjust.getByLabel("Reason").selectOption("Lost");
    await adjust.getByLabel("Quantity in kg").fill("4");
    await adjust.getByRole("button", { name: "Save" }).click();
    await expect(adjust.getByText("Only 3 without a lot: write off from its lot, or count")).toBeVisible();
    await adjust.getByLabel("Quantity in kg").fill("3");
    await adjust.getByRole("button", { name: "Save" }).click();
    await expect(page.getByText("0 without a lot")).toBeVisible();
    await expectFits(page, "a variant with lots");
    await shot(page, `lots-variant-${width}`);
    expect(errors).toEqual([]);
  });

  test(`lots at ${width} px: a dialog and a page opened before lots went on say what to do instead`, async ({ browser, baseURL, request }) => {
    await freshBusiness(request, STAFF_SEED);
    const { productId } = await trackStock(request, "Tocino", () => 4);
    const page = await signedIn(browser, baseURL!, width);
    await pinDay(request, LOTS_DAY, page);
    await page.goto("/stock");
    await lineOf(page, "Tocino").getByRole("button", { name: "Received or removed" }).click();
    const adjust = page.getByRole("dialog", { name: "Received or removed: Tocino" });
    await adjust.getByLabel("Reason").selectOption("Received");
    await adjust.getByLabel("Quantity in kg").fill("5");
    await switchLots(request, productId, "start");
    await adjust.getByRole("button", { name: "Save" }).click();
    await expect(adjust.getByRole("alert")).toHaveText("This product is tracked by lot: receive into a lot");
    await expect(adjust.getByRole("option", { name: "Received" })).toHaveCount(0);

    await switchLots(request, productId, "stop");
    await page.goto("/products");
    await page.getByRole("button", { name: "Stop tracking, Tocino" }).click();
    const stop = page.getByRole("dialog", { name: "Stop tracking the stock of Tocino?" });
    await expect(stop.getByText("starting again needs a new count")).toBeVisible();
    await switchLots(request, productId, "start");
    await stop.getByRole("button", { name: "Stop tracking" }).click();
    await expect(stop.getByRole("alert")).toHaveText("Stop lot tracking first");
    await expectFits(page, "the refusal");
  });

  test(`lots at ${width} px: a count overtaken by a delivery that empties the lot says so, and the next one is taken`, async ({ browser, baseURL, request }) => {
    const { link, productId, variantId } = await lotBusiness(request);
    await pinDay(request, LOTS_DAY);
    const lotId = await receiveLot(request, variantId, "A1", "2027-02-20", 5);
    const order = await placeOrder(request, link, [["Tocino", 5]]);
    await confirmOrder(request, order);
    const page = await signedIn(browser, baseURL!, width);
    await pinDay(request, LOTS_DAY, page);
    await page.goto(`/stock/${variantId}?product=${productId}`);
    const a1 = lotLine(page, "A1, expires 20 Feb 2027");
    await a1.getByRole("button", { name: "Count" }).click();
    const count = page.getByRole("dialog", { name: "Count lot: A1, expires 20 Feb 2027" });
    await count.getByLabel("Counted in kg").fill("1");
    await deliverOrder(request, order);
    await count.getByRole("button", { name: "Save" }).click();
    await expect(count.getByRole("alert")).toContainText("This lot now holds 0. It changed since you opened this");
    await expect(count.getByText("0 kg in this lot")).toBeVisible();
    await expect(count.getByLabel("Counted in kg")).toHaveValue("1");
    await count.getByRole("button", { name: "Save" }).click();
    await expect(count).toBeHidden();
    await expect(a1).toContainText("1");
    await expect(movedLine(page, /Delivered order #1.*-5/)).toContainText("A1, expires 20 Feb 2027");
    await expect(movedLine(page, /Counted.*\+1/)).toContainText("A1, expires 20 Feb 2027");

    // Once they are empty, the owner turns the lots off.
    const emptied = await request.post(`${API}/lots/${lotId}/counts`, { headers: OWNER, data: { counted: 0, expectedOnHand: 1, idempotencyKey: randomUUID() } });
    expect(emptied.status()).toBe(201);
    await page.goto("/products");
    await page.getByRole("button", { name: "Stop lot tracking, Tocino" }).click();
    const off = page.getByRole("dialog", { name: "Stop tracking the lots of Tocino?" });
    await off.getByRole("button", { name: "Stop lot tracking" }).click();
    await expect(off).toBeHidden();
    await expect(page.getByRole("button", { name: "Track lots, Tocino" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Stop tracking, Tocino" })).toBeVisible();
    await page.goto(`/stock/${variantId}?product=${productId}`);
    await expect(page.getByRole("button", { name: "Received or removed" })).toBeVisible();
    await expect(page.getByRole("region", { name: "Lots" })).toHaveCount(0);
    await expect(movedLine(page, /Delivered order #1.*-5/)).toContainText("A1, expires 20 Feb 2027");
  });

  test(`lots at ${width} px: a 51st lot is refused in the API's words`, async ({ browser, baseURL, request }) => {
    const { productId, variantId } = await lotBusiness(request);
    await pinDay(request, LOTS_DAY);
    for (let i = 1; i <= 50; i += 1) await receiveLot(request, variantId, `L${i}`, null, 1);
    const page = await signedIn(browser, baseURL!, width);
    await pinDay(request, LOTS_DAY, page);
    await page.goto(`/stock/${variantId}?product=${productId}`);
    await expect(lotLine(page, "L50, no expiry date")).toBeVisible();
    await page.getByRole("button", { name: "Receive into a lot" }).click();
    const receive = page.getByRole("dialog", { name: "Receive into a lot: Tocino" });
    await receive.getByLabel("Reason").selectOption("Received");
    await receive.getByLabel("Quantity in kg").fill("1");
    await receive.getByLabel("Lot code").fill("L51");
    await receive.getByRole("button", { name: "Save" }).click();
    await expect(receive.getByRole("alert")).toHaveText("This variant already has 50 lots with stock");
    await expect(receive.getByLabel("Lot code")).toHaveValue("L51");
    await expectFits(page, "the refusal");
  });

  test(`lots at ${width} px: goods on hand are sorted into a lot, and only while some are in none`, async ({ browser, baseURL, request }) => {
    const { productId, variantId } = await lotBusiness(request);
    expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
    const page = await signedIn(browser, baseURL!, width);
    const errors = failures(page);
    await pinDay(request, LOTS_DAY, page);
    await page.goto(`/stock/${variantId}?product=${productId}`);
    await expect(page.getByText("4 without a lot")).toBeVisible();
    const sort = page.getByRole("dialog", { name: "Sort into a lot: Tocino" });
    const open = page.getByRole("button", { name: "Sort into a lot" });
    await open.click();
    await expect(sort.getByText("4 without a lot")).toBeVisible();
    await sort.getByRole("button", { name: "Save" }).click();
    await expect(sort.getByText("Give a lot code or an expiry date.")).toBeVisible();
    await sort.getByLabel("Quantity in kg").fill("5");
    await sort.getByLabel("Lot code").fill("A1");
    await sort.getByLabel("Expiry date").fill("2027-02-20");
    await sort.getByRole("button", { name: "Save" }).click();
    await expect(sort.getByText("Only 4 without a lot")).toBeVisible();
    await expectFits(page, "the dialog that sorts");
    await shot(page, `lots-sort-${width}`);
    await sort.getByLabel("Quantity in kg").fill("3");
    await sort.getByRole("button", { name: "Save" }).click();
    await expect(sort).toBeHidden();
    await expect(lotLine(page, "A1, expires 20 Feb 2027")).toContainText("3");
    await expect(page.getByText("1 without a lot")).toBeVisible();
    await expect(page.getByText("4 on hand, 0 promised, 4 available").first()).toBeVisible();
    await expect(movedLine(page, /Sorted into a lot.*\+3/)).toContainText("A1, expires 20 Feb 2027");
    await expect(movedLine(page, /Moved between lots and no lot.*-3/)).toHaveCount(1);
    await expectFits(page, "a variant with goods sorted");

    // The last of them goes into another lot, found expired, and there is nothing left to sort.
    await open.click();
    await sort.getByLabel("Quantity in kg").fill("1");
    await sort.getByLabel("Expiry date").fill("2027-02-13");
    await expect(sort.getByText("This date has passed.")).toBeVisible();
    await sort.getByRole("button", { name: "Save" }).click();
    await expect(sort).toBeHidden();
    await expect(page.getByText("0 without a lot")).toBeVisible();
    await expect(page.getByText("4 on hand, 1 expired, 0 promised, 3 available").first()).toBeVisible();
    await expect(open).toHaveCount(0);
    expect(errors).toEqual([]);
  });

  test(`lots at ${width} px: turning lots off says how many expired goods become available, and empties the lots`, async ({ browser, baseURL, request }) => {
    const { productId, variantId } = await lotBusiness(request);
    await pinDay(request, LOTS_DAY);
    await receiveLot(request, variantId, "A1", "2027-02-20", 5);
    await receiveLot(request, variantId, "OLD", "2027-02-13", 2);
    const page = await signedIn(browser, baseURL!, width);
    await pinDay(request, LOTS_DAY, page);
    await page.goto("/stock");
    await expect(lineOf(page, "Tocino")).toContainText("11 on hand, 2 expired, 0 promised, 9 available");
    await page.goto("/products");
    await page.getByRole("button", { name: "Stop lot tracking, Tocino" }).click();
    const off = page.getByRole("dialog", { name: "Stop tracking the lots of Tocino?" });
    await expect(off.getByText("2 expired kg will count as available again. Write them off first if they must not be sold.")).toBeVisible();
    await expectFits(page, "the dialog that turns lots off");
    await shot(page, `lots-off-${width}`);
    await off.getByRole("button", { name: "Stop lot tracking" }).click();
    await expect(off).toBeHidden();
    await page.goto(`/stock/${variantId}?product=${productId}`);
    await expect(page.getByText("11 on hand, 0 promised, 11 available").first()).toBeVisible();
    await expect(page.getByRole("region", { name: "Lots" })).toHaveCount(0);
    await expect(movedLine(page, /Taken out of the lot.*-5/)).toContainText("A1, expires 20 Feb 2027");
    await expect(movedLine(page, /Taken out of the lot.*-2/)).toContainText("OLD, expires 13 Feb 2027");
    await expect(movedLine(page, /Moved between lots and no lot/)).toHaveCount(2);
  });
}

for (const width of [1280, PHONE]) {
  test(`expiring at ${width} px: what is expired, what expires within the days in the address, and the goods in no lot`, async ({ browser, baseURL, request }) => {
    const { productId, variantId } = await lotBusiness(request);
    await pinDay(request, LOTS_DAY);
    await receiveLot(request, variantId, "A1", "2027-02-20", 5);
    await receiveLot(request, variantId, "OLD", "2027-02-13", 2);
    await receiveLot(request, variantId, "MAR", "2027-04-30", 7);
    await receiveLot(request, variantId, "NONE", null, 1);
    expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
    const page = await signedIn(browser, baseURL!, width);
    const errors = failures(page);
    await pinDay(request, LOTS_DAY, page);

    await page.goto("/stock");
    const tabs = page.getByRole("navigation", { name: "Stock" });
    await expect(tabs.getByRole("link", { name: "On hand" })).toHaveAttribute("aria-current", "page");
    await tabs.getByRole("link", { name: "Expiring" }).click();
    await expect(page).toHaveURL(/\/stock\/expiring$/);
    await expect(tabs.getByRole("link", { name: "Expiring" })).toHaveAttribute("aria-current", "page");
    await expect(tabs.getByRole("link", { name: "On hand" })).not.toHaveAttribute("aria-current", "page");

    const part = (name: string) => page.getByRole("region", { name });
    await expect(lineOf(part("Expired"), "OLD, expires 13 Feb 2027")).toContainText("2 kg");
    await expect(lineOf(part("Expires soon"), "A1, expires 20 Feb 2027")).toContainText("Expires in 6 days");
    await expect(lineOf(part("Expires soon"), "A1, expires 20 Feb 2027")).toContainText("Tocino");
    await expect(page.getByText("MAR, expires 30 Apr 2027")).toHaveCount(0);
    await expect(page.getByText("NONE")).toHaveCount(0);
    const loose = lineOf(part("Without a lot"), "4 without a lot");
    await expect(loose.getByRole("link", { name: "Tocino" })).toHaveAttribute("href", `/stock/${variantId}?product=${productId}`);
    await expectFits(page, "Expiring");
    await shot(page, `expiring-${width}`);

    // The days are in the address, so a reload keeps them.
    await page.getByRole("button", { name: "90 days" }).click();
    await expect(page).toHaveURL(/\/stock\/expiring\?days=90$/);
    await expect(lineOf(part("Expires soon"), "MAR, expires 30 Apr 2027")).toContainText("Expires in 75 days");
    await page.reload();
    await expect(page.getByRole("button", { name: "90 days" })).toHaveAttribute("aria-pressed", "true");
    await expect(lineOf(part("Expires soon"), "MAR, expires 30 Apr 2027")).toBeVisible();
    await page.getByRole("button", { name: "30 days" }).click();
    await expect(page).toHaveURL(/\/stock\/expiring$/);
    await expect(page.getByText("MAR, expires 30 Apr 2027")).toHaveCount(0);
    expect(errors).toEqual([]);
  });
}

for (const width of [1280, PHONE]) {
  test(`a lot at ${width} px: its page says what it holds, where it came from and which reseller received of it`, async ({ browser, baseURL, request }) => {
    const { link, productId, variantId } = await lotBusiness(request);
    await pinDay(request, LOTS_DAY);
    const a1 = await receiveLot(request, variantId, "A1", "2027-02-20", 5);
    await receiveLot(request, variantId, "OLD", "2027-02-13", 2);
    const order = await placeOrder(request, link, [["Tocino", 3]]);
    await confirmOrder(request, order);
    await deliverOrder(request, order);
    expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
    const page = await signedIn(browser, baseURL!, width);
    const errors = failures(page);
    await pinDay(request, LOTS_DAY, page);

    await page.goto(`/stock/${variantId}?product=${productId}`);
    const delivered = movedLine(page, /Delivered order #1 to Aling Rosa.*-3/);
    await expect(delivered.getByRole("link", { name: "A1, expires 20 Feb 2027" })).toHaveAttribute("href", `/stock/lots/${a1}`);
    await lotLine(page, "A1, expires 20 Feb 2027").getByRole("link", { name: "A1, expires 20 Feb 2027" }).click();
    await expect(page).toHaveURL(new RegExp(`/stock/lots/${a1}$`));
    await expect(page.getByRole("heading", { name: "A1, expires 20 Feb 2027", level: 1 })).toBeVisible();
    await expect(page.getByText("2 kg in this lot")).toBeVisible();
    await expect(page.getByText("Expires in 6 days")).toBeVisible();
    await expect(movedLine(page, /Received.*\+5/)).toBeVisible();
    await expect(movedLine(page, /First count/)).toHaveCount(0);
    await expect(movedLine(page, /Delivered order #1 to Aling Rosa.*-3/).getByRole("link", { name: "order #1" })).toHaveAttribute("href", `/orders/${order}`);
    await expect(page.getByRole("button", { name: "Correct" })).toHaveCount(0);
    await expectFits(page, "a lot's page");
    await shot(page, `lot-page-${width}`);
    await page.getByRole("link", { name: "Tocino", exact: true }).click();
    await expect(page).toHaveURL(new RegExp(`/stock/${variantId}\\?product=${productId}$`));

    await page.goto("/stock/expiring");
    await lineOf(page, "OLD, expires 13 Feb 2027").getByRole("link", { name: "OLD, expires 13 Feb 2027" }).click();
    await expect(page.getByRole("heading", { name: "OLD, expires 13 Feb 2027", level: 1 })).toBeVisible();
    await expect(page.getByText("Expired", { exact: true }).filter({ visible: true })).toHaveCount(1);

    for (const nobodys of ["99999", "abc"]) {
      await page.goto(`/stock/lots/${nobodys}`);
      await expect(page.getByRole("heading", { name: "Lot not found" })).toBeVisible();
    }
    expect(errors).toEqual([]);
  });
}

for (const width of [1280, PHONE]) {
  test(`a lot at ${width} px: the owner corrects its date, and the audit log says which lot it was`, async ({ browser, baseURL, request }) => {
    const { variantId } = await lotBusiness(request);
    await pinDay(request, LOTS_DAY);
    const b7 = await receiveLot(request, variantId, "B7", "2028-02-14", 1);
    const a1 = await receiveLot(request, variantId, "A1", "2028-02-14", 5);
    const page = await signedIn(browser, baseURL!, width);
    const errors = failures(page);
    await pinDay(request, LOTS_DAY, page);
    await page.goto(`/stock/lots/${a1}`);
    await page.getByRole("button", { name: "Correct" }).click();
    const correct = page.getByRole("dialog", { name: "Correct A1, expires 14 Feb 2028" });
    await expect(correct.getByLabel("Lot code")).toHaveValue("A1");
    await expect(correct.getByLabel("Expiry date")).toHaveValue("2028-02-14");
    await correct.getByLabel("Lot code").fill("B7");
    await correct.getByRole("button", { name: "Save" }).click();
    await expect(correct.getByRole("alert")).toHaveText("Another lot has this code and date");
    await correct.getByLabel("Lot code").fill("");
    await correct.getByLabel("Expiry date").fill("");
    await correct.getByRole("button", { name: "Save" }).click();
    await expect(correct.getByText("Give a lot code or an expiry date.")).toBeVisible();
    await correct.getByLabel("Lot code").fill("A1");
    await correct.getByLabel("Expiry date").fill("2027-02-13");
    await expect(correct.getByText("This date has passed.")).toBeVisible();
    await expectFits(page, "the dialog that corrects a lot");
    await shot(page, `lot-correct-${width}`);
    await correct.getByRole("button", { name: "Save" }).click();
    await expect(correct).toBeHidden();
    await expect(page.getByRole("heading", { name: "A1, expires 13 Feb 2027", level: 1 })).toBeVisible();
    await expect(page.getByText("Expired", { exact: true })).toBeVisible();
    await expect(page.getByText("5 kg in this lot")).toBeVisible();
    await expect(movedLine(page, /Received.*\+5/)).toBeVisible();

    await page.goto("/audit-log");
    const entry = page.getByRole("row", { name: /Corrected a lot of product Tocino/ });
    await expect(entry).toContainText("Lot code: A1 → A1");
    await expect(entry).toContainText("Expiry: 14 Feb 2028 → 13 Feb 2027");
    await page.goto(`/stock/lots/${b7}`);
    await expect(page.getByRole("heading", { name: "B7, expires 14 Feb 2028", level: 1 })).toBeVisible();
    expect(errors).toEqual([]);
  });
}

for (const width of [1280, PHONE]) {
  test(`lots delivered at ${width} px: an order says which lots it was delivered from, as soon as it is`, async ({ browser, baseURL, request }) => {
    const { link, variantId } = await lotBusiness(request);
    await pinDay(request, LOTS_DAY);
    const a1 = await receiveLot(request, variantId, "A1", "2027-02-20", 3);
    const order = await placeOrder(request, link, [["Tocino", 5]]);
    await confirmOrder(request, order);
    const untracked = await placeOrder(request, link, [["Longganisa Hamonado", 5]]);
    await confirmOrder(request, untracked);
    await deliverOrder(request, untracked);
    const page = await signedIn(browser, baseURL!, width);
    const errors = failures(page);
    await pinDay(request, LOTS_DAY, page);
    await page.goto(`/orders/${order}`);
    const lots = page.getByRole("region", { name: "Lots delivered" });
    await expect(page.getByRole("button", { name: "Deliver" })).toBeVisible();
    await expect(lots).toHaveCount(0);
    await page.getByRole("button", { name: "Deliver" }).click();
    await deliverDialog(page, 1).getByRole("button", { name: "Deliver", exact: true }).click();
    const ofA1 = lineOf(lots, /Tocino.*3 kg/);
    await expect(ofA1.getByRole("link", { name: "A1, expires 20 Feb 2027" })).toHaveAttribute("href", `/stock/lots/${a1}`);
    await expect(lineOf(lots, /Tocino.*2 kg/)).toContainText("Without a lot");
    await expectFits(page, "a delivered order with its lots");
    await shot(page, `order-lots-${width}`);

    // Nothing of a product that is not tracked was of a lot, and an older API cannot tell.
    await page.goto(`/orders/${untracked}`);
    await expect(page.getByRole("heading", { name: "Delivery report" })).toBeVisible();
    await expect(lots).toHaveCount(0);
    expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
    await page.goto(`/orders/${order}`);
    await expect(page.getByRole("heading", { name: "Delivery report" })).toBeVisible();
    await expect(lots).toHaveCount(0);
    expect(errors).toEqual([]);
  });
}

test("a delivered order whose lots cannot be read says so, and Try again reads them", async ({ browser, baseURL, request }) => {
  const { link, variantId } = await lotBusiness(request);
  await pinDay(request, LOTS_DAY);
  await receiveLot(request, variantId, "A1", "2027-02-20", 5);
  const order = await placeOrder(request, link, [["Tocino", 5]]);
  await confirmOrder(request, order);
  await deliverOrder(request, order);
  const page = await signedIn(browser, baseURL!);
  await page.route(/\/orders\/\d+\/lots$/, (route) => route.fulfill({ status: 503, json: {} }));
  await page.goto(`/orders/${order}`);
  const lots = page.getByRole("region", { name: "Lots delivered" });
  await expect(lots.getByRole("alert")).toHaveText("The lots could not be loaded.");
  await page.unroute(/\/orders\/\d+\/lots$/);
  await lots.getByRole("button", { name: "Try again" }).click();
  await expect(lots.getByRole("row", { name: "Tocino A1, expires 20 Feb 2027 5 kg" })).toBeVisible();
});

test("expiring: says when nothing expires, and when the API is of a release before the list", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/expiring?days=7");
  await expect(page.getByText("Nothing expires in the next 7 days.")).toBeVisible();
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  await page.goto("/stock/expiring");
  await expect(page.getByText("The expiring list is not available yet. Try again in a few minutes.")).toBeVisible();
});

test("phone: a lot whose code is 40 wide letters with no space fits 390 px, with its dialogs and its history", async ({ browser, baseURL, request }) => {
  const { productId, variantId } = await lotBusiness(request);
  await pinDay(request, LOTS_DAY);
  await receiveLot(request, variantId, unbroken("W", 40), "2027-02-20", 9999000.125);
  const page = await signedIn(browser, baseURL!, PHONE);
  await pinDay(request, LOTS_DAY, page);
  await page.goto(`/stock/${variantId}?product=${productId}`);
  const name = `${unbroken("W", 40)}, expires 20 Feb 2027`;
  const lot = lotLine(page, name);
  await expect(movedLine(page, /Received.*\+9999000\.125/)).toContainText(name);
  await expectFits(page, "a lot with a long code and its history");
  await expectInView(lot.getByText("9999000.125"), "what the lot holds");
  await shot(page, "lots-long-code-phone");
  const dialogFits = async (title: string) => {
    const dialog = page.getByRole("dialog", { name: title });
    await expect(dialog.getByRole("textbox").first()).toBeVisible();
    const { scrollWidth, clientWidth } = await dialog.evaluate((el) => ({ scrollWidth: el.scrollWidth, clientWidth: el.clientWidth }));
    expect(scrollWidth, title).toBeLessThanOrEqual(clientWidth);
    for (const button of await dialog.getByRole("button").all()) await expectInView(button, `${title}: ${await button.innerText()}`);
    await expectFits(page, title);
    await shot(page, `lots-${title.slice(0, 6).trim()}-phone`);
    await dialog.getByRole("button", { name: "Cancel" }).click();
  };
  for (const [button, title] of [
    ["Remove", `Remove from lot: ${name}`],
    ["Count", `Count lot: ${name}`],
  ]) {
    const control = lot.getByRole("button", { name: button });
    await expectInView(control, button);
    await control.click();
    await dialogFits(title);
  }
  const receive = page.getByRole("button", { name: "Receive into a lot" });
  await expectInView(receive, "Receive into a lot");
  await receive.click();
  await page.getByLabel("Lot code").fill(unbroken("W", 41));
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Use 40 characters or fewer.")).toBeVisible();
  await dialogFits("Receive into a lot: Tocino");
});

test("phone: a lot whose code is 40 wide letters fits 390 px on the Expiring tab, on its page, on an order and in the audit log", async ({ browser, baseURL, request }) => {
  const code = unbroken("W", 40);
  const { link, variantId } = await lotBusiness(request);
  await pinDay(request, LOTS_DAY);
  const lotId = await receiveLot(request, variantId, code, "2027-02-20", 9999000.125);
  const order = await placeOrder(request, link, [["Tocino", 1.125]]);
  await confirmOrder(request, order);
  await deliverOrder(request, order);
  const page = await signedIn(browser, baseURL!, PHONE);
  await pinDay(request, LOTS_DAY, page);
  const name = `${code}, expires 20 Feb 2027`;

  await page.goto("/stock/expiring");
  const soon = lineOf(page.getByRole("region", { name: "Expires soon" }), name);
  await expect(soon).toBeVisible();
  await expectFits(page, "Expiring");
  await expectInView(soon.getByRole("link", { name }), "the lot");
  await expectInView(soon.getByText("9998999 kg"), "what it holds");
  await shot(page, "expiring-long-code-phone");

  await page.goto(`/stock/lots/${lotId}`);
  await expect(movedLine(page, /Delivered order #1 to Aling Rosa.*-1\.125/)).toBeVisible();
  await expectFits(page, "the lot's page");
  await expectInView(page.getByRole("heading", { name, level: 1 }), "the lot's name");
  const correct = page.getByRole("button", { name: "Correct" });
  await expectInView(correct, "Correct");
  await shot(page, "lot-page-long-code-phone");
  await correct.click();
  const dialog = page.getByRole("dialog", { name: `Correct ${name}` });
  await expect(dialog.getByLabel("Lot code")).toHaveValue(code);
  await expectFits(page, "the dialog that corrects it");
  await dialog.getByLabel("Expiry date").fill("2027-02-21");
  for (const button of await dialog.getByRole("button").all()) await expectInView(button, await button.innerText());
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();

  await page.goto(`/orders/${order}`);
  const lots = page.getByRole("region", { name: "Lots delivered" });
  await expect(lineOf(lots, "Tocino").getByRole("link", { name: `${code}, expires 21 Feb 2027` })).toBeVisible();
  await expectFits(page, "the order");
  await expectInView(lineOf(lots, "Tocino").getByRole("link"), "the lot of the order");
  await expectInView(lineOf(lots, "Tocino").getByText("1.125 kg"), "how much of it");
  await shot(page, "order-long-code-phone");

  await page.goto("/audit-log");
  const line = page.getByText(`Lot code: ${code} → ${code}`);
  await expect(line).toBeVisible();
  await expectFits(page, "the audit log");
  await shot(page, "audit-long-code-phone");
});

// Long words (SF2). The widest text the API accepts, with no place to wrap: a name of 80, a label of 40 and a unit of 20.
const WIDE_NAME = unbroken("W", 80);
const WIDE_LABEL = unbroken("W", 40);
const WIDE_UNIT = unbroken("W", 20);
const WIDE_SEED: Seed = { products: [[WIDE_NAME, "pack", 210]], resellers: [["Aling Rosa", "0917 123 4567"]] };

/** Gives the first variant of a product its label. */
async function labelFirst(request: APIRequestContext, productId: number, label: string) {
  const variantId = await variantOf(request, productId);
  expect((await request.put(`${API}/products/${productId}/variants/${variantId}`, { headers: OWNER, data: { label, active: true } })).status()).toBe(200);
}

/** The wide product, sold by the wide unit in the wide label, and Aling Rosa's link. */
async function wideBusiness(request: APIRequestContext, { minOrderQuantity = 0, seed = WIDE_SEED } = {}): Promise<string> {
  const [link] = await freshBusiness(request, seed);
  const productId = await productIdOf(request, WIDE_NAME);
  const [unitId] = await addUnits(request, WIDE_UNIT);
  expect((await request.put(`${API}/products/${productId}`, { headers: OWNER, data: { name: WIDE_NAME, unitId, minOrderQuantity } })).status()).toBe(200);
  await labelFirst(request, productId, WIDE_LABEL);
  return link;
}

/** A reseller's phone with JavaScript off. */
async function resellerPhone(browser: Browser): Promise<Page> {
  const phone = await browser.newContext({ javaScriptEnabled: false, viewport: { width: PHONE, height: 844 } });
  return phone.newPage();
}

test("phone: the reseller's price list, a refused order and a placed one fit 390 px with words that have no space", async ({ browser, request }) => {
  const other = unbroken("M", 80);
  const link = await wideBusiness(request, { minOrderQuantity: 5, seed: { ...WIDE_SEED, products: [...WIDE_SEED.products!, [other, "pack", 110]] } });
  const otherId = await productIdOf(request, other);
  await labelFirst(request, otherId, WIDE_LABEL);
  expect((await request.post(`${API}/products/${otherId}/variants`, { headers: OWNER, data: { label: unbroken("M", 40), price: 210 } })).status()).toBe(201);

  const page = await resellerPhone(browser);
  await page.goto(link);
  await expect(page.getByRole("spinbutton")).toHaveCount(3);
  await shot(page, "wide-price-list");
  await expectFits(page, "the price list");
  await expectInView(page.getByRole("button", { name: "Place order" }), "Place order");

  const wide = page.getByLabel(`Quantity of ${WIDE_NAME}`);
  await wide.fill("2");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("alert")).toContainText(`${WIDE_NAME} has a minimum of 5 ${WIDE_UNIT}`);
  await shot(page, "wide-price-list-refused");
  await expectFits(page, "a refused order");
  await expectInView(page.getByRole("button", { name: "Place order" }), "Place order after a refusal");

  await wide.fill("5");
  await page.getByLabel(`Quantity of ${other} · ${WIDE_LABEL}`).fill("3");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await shot(page, "wide-confirmation");
  await expectFits(page, "the confirmation");
  await expectInView(page.getByRole("link", { name: "Back to price list" }), "Back to price list");
  const lines = await page.getByRole("columnheader", { name: "Product" }).evaluate((header) => {
    const text = document.createRange();
    text.selectNodeContents(header);
    return text.getClientRects().length;
  });
  expect(lines, "the lines the header Product is broken over").toBe(1);
  await page.context().close();
});

test("phone: a quote, its refusal, a report's form, its refusal and the report fit 390 px with words that have no space", async ({ browser, request }) => {
  const link = await wideBusiness(request);
  const orderId = await placeOrder(request, link, [[WIDE_NAME, 9]]);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  await trackStock(request, WIDE_NAME, () => 2);
  const quoteId = await draftQuote(request, [[WIDE_NAME, 3]]);
  expect((await request.post(`${API}/quotes/${quoteId}/send`, { headers: OWNER })).status()).toBe(200);

  const page = await resellerPhone(browser);
  await page.goto(`${link}/quotes/${quoteId}`);
  const accept = page.getByRole("button", { name: "Accept and place order" });
  await expect(accept).toBeVisible();
  await shot(page, "wide-quote");
  await expectFits(page, "a sent quote");
  await expectInView(accept, "Accept and place order");
  await accept.click();
  await expect(page.getByRole("alert")).toContainText(`Only 2 ${WIDE_UNIT} of ${WIDE_NAME} ${WIDE_LABEL} left`);
  await shot(page, "wide-quote-refused");
  await expectFits(page, "a refused acceptance");
  await expectInView(accept, "Accept and place order after a refusal");

  await page.goto(`${link}/orders/${orderId}/discrepancy`);
  const send = page.getByRole("button", { name: "Send report" });
  const received = page.getByRole("spinbutton");
  await expect(received).toHaveValue("9");
  await shot(page, "wide-report-form");
  await expectFits(page, "the report's form");
  await expectInView(send, "Send report");
  await received.fill("");
  await send.click();
  await expect(page.getByRole("alert")).toContainText(`${WIDE_NAME} · ${WIDE_LABEL}, ${WIDE_UNIT}: `);
  await shot(page, "wide-report-refused");
  await expectFits(page, "a refused report");
  await expectInView(send, "Send report after a refusal");
  await received.fill("7");
  await send.click();
  await expect(page.getByRole("heading", { name: "Delivery report for order #1" })).toBeVisible();
  await shot(page, "wide-report");
  await expectFits(page, "the filed report");
  await page.context().close();
});

test("phone: a name, a label and a unit with no space do not widen a dashboard page", async ({ browser, baseURL, request }) => {
  const link = await wideBusiness(request);
  const tier = (await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Gold" } })).json()) as { id: number };
  const confirmed = await placeOrder(request, link, [[WIDE_NAME, 9999]]);
  const reported = await placeOrder(request, link, [[WIDE_NAME, 9999]]);
  await confirmOrder(request, confirmed);
  await confirmOrder(request, reported);
  await deliverOrder(request, reported);
  await fileReport(request, reported, [[WIDE_NAME, 1]], "Most of it is missing");
  const quoteId = await draftQuote(request, [[WIDE_NAME, 9999]]);
  const entry = { action: "selling_unit_created", productName: WIDE_NAME, variantLabel: WIDE_LABEL, sellingUnitUnit: WIDE_UNIT };
  expect((await request.post(`${API}/__audit`, { data: { entries: [entry] } })).status()).toBe(204);

  const page = await signedIn(browser, baseURL!, PHONE);
  const seen = (text: string) => visibleText(page, text);
  const pages: [path: string, ready: Locator][] = [
    ["/orders", seen(WIDE_NAME)],
    [`/orders/${confirmed}`, seen(WIDE_NAME)],
    [`/orders/${reported}`, page.getByRole("region", { name: "Delivery report" }).getByText(WIDE_NAME)],
    ["/production-run", seen(WIDE_NAME)],
    ["/quotes", seen("Aling Rosa")],
    ["/quotes/new", seen(WIDE_NAME)],
    [`/quotes/${quoteId}`, seen(WIDE_NAME)],
    ["/discrepancies", seen("Aling Rosa")],
    ["/products", seen(WIDE_NAME)],
    [`/price-tiers/${tier.id}`, seen(WIDE_NAME)],
    ["/reports", page.getByRole("heading", { name: "Reports", level: 1 })],
    ["/audit-log", seen(WIDE_NAME)],
  ];
  for (const [path, ready] of pages) {
    await page.goto(path);
    await expect(ready, `${path} did not show`).toBeVisible();
    await shot(page, `wide${path.replace(/\W+/g, "-")}`);
    await expectFits(page, path);
  }
});

test("phone: a name, a label, a unit and a reseller with no space do not widen the screens of a lot", async ({ browser, baseURL, request }) => {
  const link = await wideBusiness(request, { seed: { ...WIDE_SEED, resellers: [[unbroken("R", 80), "0917 123 4567"]] } });
  const { productId, variantIds } = await trackStock(request, WIDE_NAME, () => 4);
  await switchLots(request, productId, "start");
  await pinDay(request, LOTS_DAY);
  const lotId = await receiveLot(request, variantIds[0], WIDE_LABEL, "2027-02-20", 9999000);
  const order = await placeOrder(request, link, [[WIDE_NAME, 9999]]);
  await confirmOrder(request, order);
  await deliverOrder(request, order);

  const page = await signedIn(browser, baseURL!, PHONE);
  await pinDay(request, LOTS_DAY, page);
  const pages: [path: string, ready: Locator][] = [
    ["/stock/expiring", page.getByRole("region", { name: "Expires soon" }).getByRole("listitem")],
    [`/stock/lots/${lotId}`, movedLine(page, /Delivered order #1 to R.*-9999/)],
    [`/stock/${variantIds[0]}?product=${productId}`, movedLine(page, /Delivered order #1 to R.*-9999/)],
    [`/orders/${order}`, lineOf(page.getByRole("region", { name: "Lots delivered" }), WIDE_NAME)],
  ];
  for (const [path, ready] of pages) {
    await page.goto(path);
    await expect(ready, `${path} did not show`).toBeVisible();
    for (const link of await ready.getByRole("link").all()) await expectInView(link, `a link of ${path}`);
    for (const amount of await ready.getByText("9999").all()) await expectInView(amount, `an amount of ${path}`);
    await shot(page, `wide-lot${path.replace(/\W+/g, "-")}`);
    await expectFits(page, path);
  }
});

/** The width of A4 inside its margins of 15 mm, which the printout has. */
const PAPER = 680;

test("the printout of the production run fits the paper with a name, a label and a unit that have no space", async ({ browser, baseURL, request }) => {
  const link = await wideBusiness(request);
  await confirmOrder(request, await placeOrder(request, link, [[WIDE_NAME, 9999]]));
  const page = await signedIn(browser, baseURL!, PAPER);
  await page.goto("/production-run");
  await expect(page.getByRole("cell", { name: WIDE_NAME })).toBeVisible();

  await page.emulateMedia({ media: "print" });
  await shot(page, "wide-printout");
  await expectFits(page, "the printout");
  const table = page.getByRole("table");
  const paper = (await table.locator("xpath=..").boundingBox())!.width;
  const width = (await table.boundingBox())!.width;
  expect(width, `the table is ${width} px wide in ${paper} px of paper`).toBeLessThanOrEqual(paper);
});

/** The words of an element's text that are broken over more than one line. */
const brokenWords = (text: Locator) =>
  text.evaluate((el) => {
    const texts = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
    const broken: string[] = [];
    while (texts.nextNode()) {
      const node = texts.currentNode as Text;
      for (const word of node.data.matchAll(/\S+/g)) {
        const range = document.createRange();
        range.setStart(node, word.index);
        range.setEnd(node, word.index + word[0].length);
        if (range.getClientRects().length > 1) broken.push(word[0]);
      }
    }
    return broken;
  });

test("phone: the reseller's lines tables keep ordinary words whole beside a large amount", async ({ browser, request }) => {
  const [link] = await freshBusiness(request, {
    products: [
      ["Longganisa Hamonado", "pack", 120],
      ["Tocino", "kg", 1320],
    ],
    resellers: [["Aling Rosa", "0917 123 4567"]],
  });
  const orderId = await placeOrder(request, link, ORDINARY_LINES);
  const quoteId = await draftQuote(request);
  expect((await request.post(`${API}/quotes/${quoteId}/send`, { headers: OWNER })).status()).toBe(200);
  const page = await resellerPhone(browser);
  for (const path of [`orders/${orderId}`, `quotes/${quoteId}`]) {
    await page.goto(`${link}/${path}`);
    await expect(page.getByRole("cell", { name: "Longganisa Hamonado" })).toBeVisible();
    await shot(page, `ordinary-${path.replace("/", "-")}`);
    await expectFits(page, path);
    expect(await brokenWords(page.getByRole("table")), `${path}: broken words`).toEqual([]);
  }
  await page.context().close();
});

/** The texts of the table's cells that end outside the visible part of their card, and by how much. */
const cutOff = (table: Locator) =>
  table.evaluate((el) => {
    const card = el.closest(".card")!;
    const edge = card.getBoundingClientRect().left + card.clientLeft + card.clientWidth;
    return Array.from(el.querySelectorAll("th, td"), (cell) => {
      const text = document.createRange();
      text.selectNodeContents(cell);
      return { text: cell.textContent, by: Math.ceil(text.getBoundingClientRect().right - edge) };
    })
      .filter(({ by }) => by > 0)
      .map(({ text, by }) => `${text} by ${by} px`);
  });

test("phone: an ordinary order, quote and report show every amount whole inside the card, at 390 and at 360 px", async ({ browser, request }) => {
  const [link] = await freshBusiness(request, {
    products: [
      ["Longganisa Hamonado", "pack", 120],
      ["Tocino", "kg", 320],
    ],
    resellers: [["Aling Rosa", "0917 123 4567"]],
  });
  const lines: Lines = [
    ["Longganisa Hamonado", 50],
    ["Tocino", 30],
  ];
  const orderId = await placeOrder(request, link, lines);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  await fileReport(request, orderId, [["Longganisa Hamonado", 48], ["Tocino", 25]], "Some of it is missing", link);
  const quoteId = await draftQuote(request, lines);
  expect((await request.post(`${API}/quotes/${quoteId}/send`, { headers: OWNER })).status()).toBe(200);
  const page = await resellerPhone(browser);
  const pages: [what: string, path: string, figure: string][] = [
    ["the order", `orders/${orderId}`, "\u20b115,600.00"],
    ["the quote", `quotes/${quoteId}`, "\u20b115,600.00"],
    ["the report", `orders/${orderId}/discrepancy`, "\u20b1240.00 short"],
  ];
  const cut: string[] = [];
  for (const width of [PHONE, 360]) {
    await page.setViewportSize({ width, height: 844 });
    for (const [what, path, figure] of pages) {
      await page.goto(`${link}/${path}`);
      const table = page.getByRole("table");
      await expect(table.getByRole("cell", { name: figure, exact: true })).toBeVisible();
      await shot(page, `amounts-${width}-${path.replaceAll("/", "-")}`);
      await expectFits(page, `${what} at ${width} px`);
      expect(await brokenWords(table), `${what} at ${width} px: broken words`).toEqual([]);
      cut.push(...(await cutOff(table)).map((text) => `${what} at ${width} px: ${text}`));
    }
  }
  expect(cut, "cut off at the card's edge").toEqual([]);
  await page.context().close();
});

/** The texts of the table's cells that run out of their own cell into the next column, and by how much. */
const outOfCell = (table: Locator) =>
  table.evaluate((el) =>
    Array.from(el.querySelectorAll("th, td"), (cell) => {
      const text = document.createRange();
      text.selectNodeContents(cell);
      return { text: cell.textContent, by: Math.ceil(text.getBoundingClientRect().right - cell.getBoundingClientRect().right) };
    })
      .filter(({ by }) => by > 0)
      .map(({ text, by }) => `${text} by ${by} px`),
  );

test("phone: an order and a quote with unit prices of ₱12,500.00 and ₱125,000.00 show every figure whole, at 390 and at 360 px", async ({ browser, request }) => {
  const [link] = await freshBusiness(request, {
    products: [
      ["Whole Lechon", "pc", 125000],
      ["Lechon Belly", "pc", 12500],
      ["Tocino", "kg", 320],
    ],
    resellers: [["Aling Rosa", "0917 123 4567"]],
  });
  const lines: Lines = [
    ["Whole Lechon", 3],
    ["Lechon Belly", 2],
    ["Tocino", 30],
  ];
  const orderId = await placeOrder(request, link, lines);
  const quoteId = await draftQuote(request, lines);
  expect((await request.post(`${API}/quotes/${quoteId}/send`, { headers: OWNER })).status()).toBe(200);
  const page = await resellerPhone(browser);
  const broken: string[] = [];
  const cut: string[] = [];
  const overprinted: string[] = [];
  for (const width of [PHONE, 360]) {
    await page.setViewportSize({ width, height: 844 });
    for (const path of [`orders/${orderId}`, `quotes/${quoteId}`]) {
      await page.goto(`${link}/${path}`);
      const table = page.getByRole("table");
      await expect(table.getByRole("cell", { name: "3 pc \u00d7 \u20b1125,000.00", exact: true })).toBeVisible();
      await shot(page, `prices-${width}-${path.replace("/", "-")}`);
      await expectFits(page, `${path} at ${width} px`);
      const at = (text: string) => `${path} at ${width} px: ${text}`;
      broken.push(...(await brokenWords(table)).map(at));
      cut.push(...(await cutOff(table)).map(at));
      overprinted.push(...(await outOfCell(table)).map(at));
    }
  }
  expect(broken, "broken words and figures").toEqual([]);
  expect(cut, "cut off at the card's edge").toEqual([]);
  expect(overprinted, "printed over the next column").toEqual([]);
  await page.context().close();
});

/** The quantities of the lines, the first word of a row's second cell, that are drawn below another line of their cell. */
const belowFirstLine = (table: Locator) =>
  table.evaluate((el) =>
    Array.from(el.querySelectorAll("tbody td:nth-child(2)"), (cell) => {
      const texts = document.createTreeWalker(cell, NodeFilter.SHOW_TEXT);
      const drawn: DOMRect[] = [];
      while (texts.nextNode()) {
        const range = document.createRange();
        range.selectNodeContents(texts.currentNode);
        drawn.push(...range.getClientRects());
      }
      return { text: cell.textContent, below: drawn.some((line) => line.bottom <= drawn[0].top) };
    })
      .filter(({ below }) => below)
      .map(({ text }) => text),
  );

test("a quantity is on the first line of its cell beside a unit with a space, on an order, a quote and a report at 390, 360 and 1280 px", async ({ browser, request }) => {
  const [link] = await freshBusiness(request, { resellers: [["Aling Rosa", "0917 123 4567"]] });
  const sold = [
    ["Ube Jam", "tray of 30 pcs"],
    ["Leche Flan", "box of 12 bottles"],
    ["Tocino", "Malaking garapon"],
  ];
  const added = await addUnits(request, ...sold.map(([, unit]) => unit));
  for (const [i, [name]] of sold.entries()) {
    expect((await request.post(`${API}/products`, { headers: OWNER, data: { name, unitId: added[i], price: 980, active: true } })).status()).toBe(201);
  }
  const lines: Lines = [
    ["Ube Jam", 9],
    ["Leche Flan", 10],
    ["Tocino", 4],
  ];
  const orderId = await placeOrder(request, link, lines);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  await fileReport(request, orderId, [["Ube Jam", 8], ["Leche Flan", 7], ["Tocino", 3]], "Some of it is missing", link);
  const quoteId = await draftQuote(request, lines);
  expect((await request.post(`${API}/quotes/${quoteId}/send`, { headers: OWNER })).status()).toBe(200);
  const page = await resellerPhone(browser);
  const pages: [path: string, cell: string][] = [
    [`orders/${orderId}`, "9 tray of 30 pcs \u00d7 \u20b1980.00"],
    [`quotes/${quoteId}`, "9 tray of 30 pcs \u00d7 \u20b1980.00"],
    [`orders/${orderId}/discrepancy`, "8 of 9 tray of 30 pcs"],
  ];
  const below: string[] = [];
  const broken: string[] = [];
  const cut: string[] = [];
  const overprinted: string[] = [];
  for (const width of [PHONE, 360, 1280]) {
    await page.setViewportSize({ width, height: 844 });
    for (const [path, cell] of pages) {
      await page.goto(`${link}/${path}`);
      const table = page.getByRole("table");
      await expect(table.getByRole("cell", { name: cell, exact: true })).toBeVisible();
      await shot(page, `spaced-units-${width}-${path.replaceAll("/", "-")}`);
      await expectFits(page, `${path} at ${width} px`);
      const at = (text: string | null) => `${path} at ${width} px: ${text}`;
      below.push(...(await belowFirstLine(table)).map(at));
      broken.push(...(await brokenWords(table)).map(at));
      cut.push(...(await cutOff(table)).map(at));
      overprinted.push(...(await outOfCell(table)).map(at));
    }
  }
  expect(below, "quantities below the first line of their cell").toEqual([]);
  expect(broken, "broken words and figures").toEqual([]);
  expect(cut, "cut off at the card's edge").toEqual([]);
  expect(overprinted, "printed over the next column").toEqual([]);
  await page.context().close();
});

test("phone: an order, a quote and a report show every amount inside the card beside words that have no space, at 390 and at 360 px", async ({ browser, request }) => {
  const ordinary = "Strawberry Marshmallow";
  const link = await wideBusiness(request, { seed: { ...WIDE_SEED, products: [...WIDE_SEED.products!, [ordinary, "pack", 120]] } });
  const lines: Lines = [
    [WIDE_NAME, 5],
    [ordinary, 50],
  ];
  const orderId = await placeOrder(request, link, lines);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  await fileReport(request, orderId, [[WIDE_NAME, 3], [ordinary, 48]], "Some of it is missing", link);
  const quoteId = await draftQuote(request, lines);
  expect((await request.post(`${API}/quotes/${quoteId}/send`, { headers: OWNER })).status()).toBe(200);
  const page = await resellerPhone(browser);
  const cut: string[] = [];
  for (const width of [PHONE, 360]) {
    await page.setViewportSize({ width, height: 844 });
    for (const path of [`orders/${orderId}`, `quotes/${quoteId}`, `orders/${orderId}/discrepancy`]) {
      await page.goto(`${link}/${path}`);
      const table = page.getByRole("table");
      await expect(table.getByRole("cell", { name: ordinary })).toBeVisible();
      await shot(page, `wide-amounts-${width}-${path.replaceAll("/", "-")}`);
      await expectFits(page, `${path} at ${width} px`);
      const ordinaryWords = (await brokenWords(table)).filter((word) => !/^W+$/.test(word));
      expect(ordinaryWords, `${path} at ${width} px: broken words`).toEqual([]);
      cut.push(...(await cutOff(table)).map((text) => `${path} at ${width} px: ${text}`));
    }
  }
  expect(cut, "cut off at the card's edge").toEqual([]);
  await page.context().close();
});

test("the printout of the production run keeps an ordinary unit whole beside a long name", async ({ browser, baseURL, request }) => {
  const name = "Longganisa Hamonado with extra garlic and brown sugar from Lucban, Quezon";
  const [link] = await freshBusiness(request, { products: [[name, "pack", 120]], resellers: [["Aling Rosa", "0917 123 4567"]] });
  const productId = await productIdOf(request, name);
  const [unitId] = await addUnits(request, "Garapon");
  expect((await request.put(`${API}/products/${productId}`, { headers: OWNER, data: { name: name, unitId } })).status()).toBe(200);
  await confirmOrder(request, await placeOrder(request, link, [[name, 9999]]));
  const page = await signedIn(browser, baseURL!, PAPER);
  await page.goto("/production-run");
  await expect(page.getByRole("cell", { name: "Garapon" })).toBeVisible();
  await page.emulateMedia({ media: "print" });
  await shot(page, "ordinary-printout");
  await expectFits(page, "the printout");
  expect(await brokenWords(page.getByRole("table")), "broken words").toEqual([]);
});

// The lines of a row (SF3): the price, and what is ordered already, are read one under the other.
// 10:00 on a Wednesday in Manila, so that no run crosses the cut-off between an order and the page that counts it.
const TEN_ON_WEDNESDAY = "2026-12-02T02:00:00Z";

/** Aling Rosa's link to a price list of two products. Of the first, that much is ordered for the date; of the second, nothing. */
async function orderedBusiness(request: APIRequestContext, ordered: number, minOrderQuantity = 0): Promise<{ link: string; orderId: number }> {
  const [link] = await freshBusiness(request, CALENDAR_SEED);
  await pinDay(request, TEN_ON_WEDNESDAY);
  const productId = await productIdOf(request, "Longganisa Hamonado");
  const data = { name: "Longganisa Hamonado", unitId: (await unitIds(request)).pack, minOrderQuantity };
  expect((await request.put(`${API}/products/${productId}`, { headers: OWNER, data })).status()).toBe(200);
  return { link, orderId: await placeOrder(request, link, [["Longganisa Hamonado", ordered]]) };
}

/** Fails unless the last line of one text ends above the first line of the other. An inline text's own box would not tell. */
async function expectAbove(upper: Locator, lower: Locator, what: string) {
  const lines = (text: Locator) =>
    text.evaluate((el) => {
      const range = document.createRange();
      range.selectNodeContents(el);
      return Array.from(range.getClientRects(), ({ top, bottom }) => ({ top, bottom }));
    });
  const end = (await lines(upper)).at(-1)!.bottom;
  const start = (await lines(lower))[0].top;
  expect(end, `${what}: the first text ends at ${end}, the second starts at ${start}`).toBeLessThanOrEqual(start);
}

/** Fails when the row's quantity box is not whole inside the card of the rows. */
async function expectBoxInCard(row: Locator, what: string) {
  const { box, card } = await row.evaluate((el) => {
    const edges = ({ left, right }: DOMRect) => ({ left, right });
    return { box: edges(el.querySelector("input")!.getBoundingClientRect()), card: edges(el.closest(".rows")!.getBoundingClientRect()) };
  });
  expect(box.left, `${what}: the quantity box starts inside the card`).toBeGreaterThanOrEqual(card.left);
  expect(box.right, `${what}: the quantity box ends inside the card`).toBeLessThanOrEqual(card.right);
}

const rowOf = (page: Page, name: string) => page.locator("label.row", { hasText: name });

test("price list: the price of a product and what is already ordered are two lines, at 390 and at 1280 px", async ({ browser, request }) => {
  const { link } = await orderedBusiness(request, 10);
  const page = await resellerPhone(browser);
  for (const width of [PHONE, 1280]) {
    const at = `at ${width} px`;
    await page.setViewportSize({ width, height: 844 });
    await page.goto(link);
    const row = rowOf(page, "Longganisa Hamonado");
    await shot(page, `ordered-${width}`);
    await expectAbove(row.getByText("pack · ₱120.00"), row.getByText("10 pack already ordered"), at);
    expect(await row.innerText(), at).toContain("₱120.00\n10 pack already ordered");
    await expectFits(page, `the price list ${at}`);
    await expectBoxInCard(row, at);
    const [ordered, nothing] = [await row.getByRole("spinbutton").boundingBox(), await rowOf(page, "Tocino").getByRole("spinbutton").boundingBox()];
    expect(ordered!.x, `${at}: the quantity boxes start at one edge`).toBe(nothing!.x);
  }
  await page.context().close();
});

test("price list: a minimum and what is already ordered are two lines, in a refused row too, at 390 and at 1280 px", async ({ browser, request }) => {
  const { link } = await orderedBusiness(request, 20, 20);
  const page = await resellerPhone(browser);
  for (const width of [PHONE, 1280]) {
    await page.setViewportSize({ width, height: 844 });
    await page.goto(link);
    const row = rowOf(page, "Longganisa Hamonado");
    const least = row.getByText("pack · ₱120.00 · minimum 20 pack per delivery date");
    const ordered = row.getByText("20 pack already ordered");
    await shot(page, `ordered-minimum-${width}`);
    await expectAbove(least, ordered, `at ${width} px`);

    // The browser stops a half pack before it is sent; without its check the page refuses it.
    await page.locator("form#order").evaluate((form: HTMLFormElement) => (form.noValidate = true));
    await row.getByRole("spinbutton").fill("1.5");
    await page.getByRole("button", { name: "Place order" }).click();
    await expect(page.getByRole("alert")).toContainText("Enter a whole number from 0 to 9999");
    await expect(row).toHaveClass("row bad");
    await shot(page, `ordered-refused-${width}`);
    await expectAbove(least, ordered, `refused, at ${width} px`);
    for (const text of [least, ordered]) await expect(text).toHaveCSS("color", "rgb(180, 35, 24)");
    await expectFits(page, `a refused order at ${width} px`);
  }
  await page.context().close();
});

test("phone: a delivery report's form keeps what was ordered under the name, and the row its height and its box", async ({ browser, request }) => {
  const { link, orderId } = await orderedBusiness(request, 10);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  const page = await resellerPhone(browser);
  await page.goto(`${link}/orders/${orderId}/discrepancy`);
  const row = rowOf(page, "Longganisa Hamonado");
  await expect(row.getByText("Ordered 10 pack")).toBeVisible();
  await shot(page, "ordered-report-form");
  await expectAbove(row.getByText("Longganisa Hamonado"), row.getByText("Ordered 10 pack"), "the report's form");
  expect((await row.boundingBox())!.height, "the row's height").toBeGreaterThanOrEqual(64);
  await expectBoxInCard(row, "the report's form");
  await page.context().close();
});

test("phone: the delivery banner says the cut-off and today's closing time on two lines", async ({ browser, request }) => {
  const [link] = await freshBusiness(request, CALENDAR_SEED);
  await pinDay(request, TEN_ON_WEDNESDAY);
  const hours = { start: "08:00", end: "17:00", restrictedDays: [] };
  expect((await request.put(`${API}/settings/order-window`, { headers: OWNER, data: hours })).status()).toBe(200);
  const page = await resellerPhone(browser);
  await page.goto(link);
  const banner = page.locator(".banner");
  await shot(page, "banner-closes-today");
  await expectAbove(banner.getByText("Orders placed after 4:00 PM go to the next delivery day."), banner.getByText("Order by 5:00 PM today."), "the banner");
  expect(await banner.innerText()).toContain("go to the next delivery day.\nOrder by 5:00 PM today.");
  await expectFits(page, "the price list with the time ordering closes");
  await page.context().close();
});

// Not for sale (plan PI13 A, A39): what the business uses and does not sell, on the screens that price
// a unit, and what it takes to make a product.
const PANTRY_SEED: Seed = { products: [["Tocino", "pack", 110]], resellers: [["Aling Rosa", "0917 123 4567"]] };

async function addNotForSale(request: APIRequestContext, name: string, unit: "kg" | "pack" | "pc"): Promise<{ productId: number; variantId: number }> {
  const added = await request.post(`${API}/products/not-for-sale`, { headers: OWNER, data: { name, unitId: (await unitIds(request))[unit] } });
  expect(added.status()).toBe(201);
  const { id, variants } = await added.json();
  return { productId: id, variantId: variants[0].id };
}

const productRow = (page: Page, name: string) => page.getByRole("table").getByRole("row").filter({ hasText: name });
const onSale = (page: Page) => page.getByRole("dialog", { name: /^Put .* on sale\?$/ });

test("not for sale: the owner adds flour without a price, sells it by the Sack, then puts its kg on sale too", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, PANTRY_SEED);
  await addUnits(request, "Sack");
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  await page.goto("/products");
  await page.getByRole("button", { name: "Add product" }).click();
  const add = page.getByRole("dialog", { name: "Add product" });
  await add.getByLabel("Name").fill("Flour");
  await add.getByLabel("Unit").selectOption({ label: "kg" });
  await expect(add.getByRole("switch", { name: "Not for sale" })).toBeVisible();
  await add.getByRole("switch", { name: "Not for sale" }).check();
  await expect(add.getByLabel("Price")).toHaveCount(0);
  await expect(add.getByLabel("Minimum per delivery date")).toHaveCount(0);
  await shot(page, "not-for-sale-add");
  await add.getByRole("button", { name: "Add", exact: true }).click();
  await expect(page.getByText("Flour added")).toBeVisible();

  const flour = productRow(page, "Flour");
  await expect(flour.getByText("Not for sale")).toBeVisible();
  await expect(flour.getByRole("button", { name: "No price" })).toBeVisible();
  await expect(productRow(page, "Tocino").getByText("Not for sale")).toHaveCount(0);
  await shot(page, "not-for-sale");
  const phone = await browser.newPage();
  await phone.goto(link);
  await expect(phone.getByText("Tocino").first()).toBeVisible();
  await expect(phone.getByText("Flour")).toHaveCount(0);

  // By the Sack it is for sale, while its kg still is not.
  await flour.getByRole("button", { name: "Selling units of Flour" }).click();
  const units = page.getByRole("dialog", { name: "Selling units of Flour" });
  const kilo = units.getByRole("listitem").filter({ hasText: "Base unit" });
  await expect(kilo.getByRole("button", { name: "No price" })).toBeVisible();
  await expect(kilo.getByRole("switch")).toHaveCount(0);
  await units.getByLabel("Unit", { exact: true }).selectOption("Sack");
  await units.getByLabel("How many kg it contains").fill("25");
  await units.getByLabel("Price", { exact: true }).fill("1200");
  await units.getByRole("button", { name: "Add", exact: true }).click();
  await expect(units.getByRole("switch", { name: "Sell by the Sack" })).toBeChecked();
  await units.getByRole("button", { name: "Done" }).click();
  await expect(flour.getByText("Not for sale")).toHaveCount(0);
  await expect(flour.getByRole("button", { name: "No price" })).toBeVisible();

  const { id: tierId } = await (await request.post(`${API}/price-tiers`, { headers: OWNER, data: { name: "Gold" } })).json();
  await page.goto(`/price-tiers/${tierId}`);
  await expect(page.getByText("Sack of 25 kg").first()).toBeVisible();
  await expect(page.getByRole("button", { name: /Flour, kg/ })).toHaveCount(0);

  // Its first price is asked about, since every reseller sees it from then on.
  await page.goto("/products");
  const saves: unknown[] = [];
  page.on("request", (sent) => {
    if (sent.method() === "PUT") saves.push(sent.postDataJSON());
  });
  const typePrice = async () => {
    await flour.getByRole("button", { name: "No price" }).click();
    await expect(flour.getByLabel("Price of Flour")).toHaveValue("");
    await flour.getByLabel("Price of Flour").fill("50");
    await flour.getByRole("button", { name: "Save" }).click();
    await expect(onSale(page).getByText("Sell Flour at ₱50.00 per kg? It will be on every reseller's price list.")).toBeVisible();
  };
  await typePrice();
  await shot(page, "put-on-sale");
  await onSale(page).getByRole("button", { name: "Cancel" }).click();
  await expect(onSale(page)).toHaveCount(0);
  await expect(flour.getByRole("button", { name: "No price" })).toBeVisible();
  expect(saves).toEqual([]);
  await typePrice();
  await onSale(page).getByRole("button", { name: "Put on sale" }).click();
  await expect(flour.getByRole("button", { name: "₱50.00" })).toBeVisible();
  expect(saves).toEqual([{ price: 50, active: true }]);
  await phone.reload();
  await expect(phone.getByText("Flour").first()).toBeVisible();
  expect(errors).toEqual([]);
});

test("not for sale: one size of two gets its first price in the selling units dialog, and a refusal is said", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, PANTRY_SEED);
  const { productId } = await addNotForSale(request, "Flour", "kg");
  await labelFirst(request, productId, "White");
  expect((await request.post(`${API}/products/${productId}/variants`, { headers: OWNER, data: { label: "Brown", price: 60 } })).status()).toBe(201);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  const flour = productRow(page, "Flour");
  await expect(flour.getByText("Not for sale")).toHaveCount(0);
  await flour.getByRole("button", { name: "2 variants of Flour" }).first().click();
  await page.getByRole("dialog", { name: "Variants of Flour" }).getByRole("button", { name: "Selling units of Flour · White" }).click();
  const units = page.getByRole("dialog", { name: "Selling units of Flour · White" });
  const kilo = units.getByRole("listitem");
  await expect(kilo).toContainText("Base unit");
  await expect(kilo.getByRole("switch")).toHaveCount(0);

  await kilo.getByRole("button", { name: "No price" }).click();
  await kilo.getByLabel("Price by the kg").fill("55");
  await kilo.getByRole("button", { name: "Save" }).click();
  await expect(onSale(page).getByText("Sell Flour · White at ₱55.00 per kg? It will be on every reseller's price list.")).toBeVisible();
  const saves = /\/selling-units\/\d+$/;
  const refusal = { type: "about:blank", status: 422, detail: "Check the submitted fields", errors: { active: "This variant is already sold by this unit" } };
  await page.route(saves, (route) => route.fulfill({ status: 422, contentType: "application/problem+json", json: refusal }));
  await onSale(page).getByRole("button", { name: "Put on sale" }).click();
  await expect(onSale(page).getByRole("alert")).toHaveText("This variant is already sold by this unit");
  await page.unroute(saves);
  await onSale(page).getByRole("button", { name: "Put on sale" }).click();
  await expect(onSale(page)).toHaveCount(0);
  await expect(kilo.getByRole("button", { name: "₱55.00" })).toBeVisible();
  await expect(kilo.getByRole("switch", { name: "Sell by the kg" })).toBeChecked();
});

test("not for sale: an API from before it says so, and staff see the mark and no control", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, PANTRY_SEED);
  await addNotForSale(request, "Flour", "kg");
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await page.getByRole("button", { name: "Add product" }).click();
  const add = page.getByRole("dialog", { name: "Add product" });
  await add.getByLabel("Name").fill("Sugar");
  await add.getByLabel("Unit").selectOption({ label: "kg" });
  await expect(add.getByRole("switch", { name: "Not for sale" })).toBeVisible();
  await add.getByRole("switch", { name: "Not for sale" }).check();
  await request.post(`${API}/__legacy`);
  await add.getByRole("button", { name: "Add", exact: true }).click();
  await expect(add.getByText("Products that are not for sale are not available yet.")).toBeVisible();
  await request.post(`${API}/__paged`);

  await request.post(`${API}/__role`, { data: { role: "staff" } });
  await page.goto("/products");
  const flour = productRow(page, "Flour");
  await expect(flour.getByText("Not for sale")).toBeVisible();
  await expect(flour.getByText("No price")).toBeVisible();
  await expect(flour.getByRole("button")).toHaveCount(0);
});

test("phone: a product that is not for sale and what puts it on sale fit 390 px", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, PANTRY_SEED);
  const name = unbroken("W", 80);
  await addNotForSale(request, name, "kg");
  await addNotForSale(request, "Flour", "kg");
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/products");
  const card = page.getByRole("listitem").filter({ hasText: "Flour" });
  await expect(card.getByText("Not for sale")).toBeVisible();
  await expectInView(card.getByText("Not for sale"), "the mark");
  await expectFits(page, "Products");
  await shot(page, "not-for-sale-phone");
  const wide = page.getByRole("listitem").filter({ hasText: name });
  await wide.getByRole("button", { name: "No price" }).click();
  await wide.getByLabel(`Price of ${name}`).fill("9999999999.99");
  await wide.getByRole("button", { name: "Save" }).click();
  await expectInView(onSale(page).getByRole("button", { name: "Put on sale" }), "Put on sale");
  const { scrollWidth, clientWidth } = await onSale(page).evaluate((d) => ({ scrollWidth: d.scrollWidth, clientWidth: d.clientWidth }));
  expect(scrollWidth, `the dialog's content is ${scrollWidth} px wide in ${clientWidth} px`).toBeLessThanOrEqual(clientWidth);
});

const recipeHeading = (page: Page, name: string) => page.getByRole("heading", { name: `Recipe of ${name}`, level: 1 });
const ingredientRow = (page: Page, position: number) => page.getByRole("list", { name: "Ingredients" }).getByRole("listitem").nth(position - 1);

/** Opens a product's recipe from its row, or from its card on a phone. */
async function openRecipe(page: Page, name: string) {
  const link = page.getByRole("link", { name: `Recipe of ${name}` }).filter({ visible: true });
  await expect(link).toBeVisible();
  await link.click();
}

async function saveRecipe(request: APIRequestContext, productId: number, variantId: number, makes: number, lines: [variantId: number, quantity: number][]) {
  const data = { yield: makes, lines: lines.map(([ingredientVariantId, quantity]) => ({ ingredientVariantId, quantity })) };
  expect((await request.put(`${API}/products/${productId}/variants/${variantId}/recipe`, { headers: OWNER, data })).status()).toBe(200);
}

test("recipes: the owner writes what a product is made of, from products beyond the first page too, and removes it", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { products: [["Tocino", "pack", 110], ...ITEMS] });
  await addNotForSale(request, "Pork", "kg");
  const casing = await addNotForSale(request, "Casing", "pc");
  await addNotForSale(request, MARKUP, "kg");
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  await page.goto("/products");
  await expect(productRow(page, "Tocino")).toBeVisible();
  await expect(productRow(page, "Pork")).toHaveCount(0);
  await openRecipe(page, "Tocino");
  await expect(recipeHeading(page, "Tocino")).toBeVisible();
  await expect(page.getByText("Enter what you use, trimmings included.")).toBeVisible();

  await page.getByLabel("A batch makes").fill("48");
  const first = ingredientRow(page, 1);
  await first.getByLabel("Ingredient").selectOption("Pork");
  await first.getByLabel("Quantity in kg").fill("10.5");
  await page.getByRole("button", { name: "Add ingredient" }).click();
  const second = ingredientRow(page, 2);
  const offered = await optionsOf(second.getByLabel("Ingredient"));
  expect(offered).toContain("Casing");
  expect(offered).toContain(MARKUP);
  expect(offered).not.toContain("Pork");
  expect(offered).not.toContain("Tocino");
  await second.getByLabel("Ingredient").selectOption("Casing");
  await second.getByLabel("Quantity in pc").fill("1.5");
  await page.getByRole("button", { name: "Add ingredient" }).click();
  await ingredientRow(page, 3).getByLabel("Ingredient").selectOption(MARKUP);
  await ingredientRow(page, 3).getByLabel("Quantity in kg").fill("1");
  await page.getByRole("button", { name: "Save recipe" }).click();
  await expect(second.getByText("Enter a whole number from 1 to 9999999.")).toBeVisible();
  await second.getByLabel("Quantity in pc").fill("50");
  await shot(page, "recipe");
  await page.getByRole("button", { name: "Save recipe" }).click();
  await expect(page.getByText("Recipe saved")).toBeVisible();

  await page.reload();
  await expect(page.getByLabel("A batch makes")).toHaveValue("48");
  await expect(first.getByLabel("Quantity in kg")).toHaveValue("10.5");
  await expect(second.getByLabel("Ingredient").locator("option:checked")).toHaveText("Casing");
  await expect(ingredientRow(page, 3).getByLabel("Ingredient").locator("option:checked")).toHaveText(MARKUP);
  await expect(page.locator('img[src="x"]')).toHaveCount(0);

  // What the API refuses of a line is said on that line.
  const retired = { headers: OWNER, data: { name: "Casing", unitId: (await unitIds(request)).pc, active: false } };
  expect((await request.put(`${API}/products/${casing.productId}`, retired)).status()).toBe(200);
  await first.getByRole("button", { name: "Remove Pork" }).click();
  await page.getByRole("button", { name: "Save recipe" }).click();
  await expect(first.getByText("This ingredient is no longer in use")).toBeVisible();
  await expect(second.getByText("This ingredient is no longer in use")).toHaveCount(0);
  await page.reload();
  await expect(second.getByLabel("Ingredient").locator("option:checked")).toHaveText("Casing (no longer in use)");
  await expect(first.getByLabel("Ingredient").locator("option:checked")).toHaveText("Pork");

  await page.getByRole("button", { name: "Remove recipe" }).click();
  const remove = page.getByRole("dialog", { name: "Remove the recipe of Tocino?" });
  await remove.getByRole("button", { name: "Remove", exact: true }).click();
  await expect(page.getByText("Recipe removed")).toBeVisible();
  await expect(page.getByLabel("A batch makes")).toHaveValue("");
  await expect(page.getByRole("button", { name: "Remove recipe" })).toHaveCount(0);
  await page.reload();
  await expect(page.getByLabel("A batch makes")).toHaveValue("");
  expect(errors.filter((error) => !error.includes("422"))).toEqual([]);
});

/** Tocino in two sizes, of which the first is made of pork and casing. */
async function recipeBusiness(request: APIRequestContext): Promise<{ link: string; tocino: number; small: number; pork: number; casing: number }> {
  const [link] = await freshBusiness(request, PANTRY_SEED);
  const pork = await addNotForSale(request, "Pork", "kg");
  const casing = await addNotForSale(request, "Casing", "pc");
  const tocino = await productIdOf(request, "Tocino");
  await labelFirst(request, tocino, "250 g");
  expect((await request.post(`${API}/products/${tocino}/variants`, { headers: OWNER, data: { label: "500 g", price: 210 } })).status()).toBe(201);
  const small = await variantOf(request, tocino);
  await saveRecipe(request, tocino, small, 48, [[pork.variantId, 10], [casing.variantId, 50]]);
  return { link, tocino, small, pork: pork.variantId, casing: casing.variantId };
}

test("recipes: each size has its own", async ({ browser, baseURL, request }) => {
  const { tocino } = await recipeBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/products/${tocino}/recipe`);
  const size = page.getByLabel("Variant", { exact: true });
  await expect(size.locator("option:checked")).toHaveText("250 g");
  await expect(page.getByLabel("A batch makes")).toHaveValue("48");
  await size.selectOption("500 g");
  await expect(page.getByLabel("A batch makes")).toHaveValue("");
  // One size can go into another, never into itself.
  const offered = await optionsOf(ingredientRow(page, 1).getByLabel("Ingredient"));
  expect(offered).toContain("Tocino · 250 g");
  expect(offered).not.toContain("Tocino · 500 g");
  await size.selectOption("250 g");
  await expect(page.getByLabel("A batch makes")).toHaveValue("48");
});

test("recipes: staff read them and have no control", async ({ browser, baseURL, request }) => {
  const { tocino } = await recipeBusiness(request);
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/products");
  await openRecipe(page, "Tocino");
  await expect(recipeHeading(page, "Tocino")).toBeVisible();
  await expect(page.getByText("A batch makes 48 pack")).toBeVisible();
  await expect(ingredientRow(page, 1)).toHaveText("Pork10 kg");
  await expect(ingredientRow(page, 2)).toHaveText("Casing50 pc");
  await shot(page, "recipe-staff");
  await expect(page.getByRole("textbox")).toHaveCount(0);
  await expect(page.getByRole("main").getByRole("button")).toHaveCount(0);
  await page.getByLabel("Variant", { exact: true }).selectOption("500 g");
  await expect(page.getByText("No recipe yet. The owner writes it.")).toBeVisible();
  expect((await request.delete(`${API}/products/${tocino}/variants/1/recipe`, { headers: OWNER })).status()).toBe(403);
});

test("recipes: a product that is not there says so, as does an API from before recipes, and signed out you sign in", async ({ browser, baseURL, request, page: visitor }) => {
  const { tocino } = await recipeBusiness(request);
  const page = await signedIn(browser, baseURL!);
  for (const id of ["999999", "abc"]) {
    await page.goto(`/products/${id}/recipe`);
    await expect(page.getByRole("heading", { name: "This product no longer exists" })).toBeVisible();
  }
  await request.post(`${API}/__legacy`);
  await page.goto(`/products/${tocino}/recipe`);
  await expect(page.getByRole("heading", { name: "Recipes are not available yet" })).toBeVisible();
  await visitor.goto(`/products/${tocino}/recipe`);
  await expect(visitor.getByRole("button", { name: "Continue with Google" })).toBeVisible();
});

test("phone: a recipe fits 390 px with a name, a label and a unit that have no space", async ({ browser, baseURL, request }) => {
  await wideBusiness(request);
  const productId = await productIdOf(request, WIDE_NAME);
  const madeId = await variantOf(request, productId);
  const flour = await addNotForSale(request, unbroken("M", 80), "kg");
  await saveRecipe(request, productId, madeId, 9999999, [[flour.variantId, 9999999.999]]);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/products");
  await openRecipe(page, WIDE_NAME);
  await expect(ingredientRow(page, 1).getByLabel("Quantity in kg")).toHaveValue("9999999.999");
  await expectFits(page, "the recipe of the owner");
  await expectInView(ingredientRow(page, 1).getByRole("button", { name: /^Remove/ }), "Remove");
  await expectInView(ingredientRow(page, 1).getByLabel("Quantity in kg"), "the quantity");
  await shot(page, "recipe-phone");
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  await page.reload();
  await expect(ingredientRow(page, 1)).toContainText("9999999.999 kg");
  await expectFits(page, "the recipe of staff");
});

const ingredientsNeeded = (page: Page) => page.getByRole("region", { name: "Ingredients for what is left to make" });
const neededRow = (page: Page, name: string) => ingredientsNeeded(page).getByRole("listitem").filter({ hasText: name });

/** A row of what the day makes. */
const dayRow = (page: Page, name: string) => page.getByRole("table").first().getByRole("row").filter({ hasText: name });

/** The day before the one the tests of lots read as today, in Manila. */
const dayBeforeLots = () => new Date(Date.parse(LOTS_DAY) + 8 * 3600_000 - 86_400_000).toISOString().slice(0, 10);

/** 96 packs of the size with a recipe and 4 of the one without, confirmed: Pork is counted by lot, 15 kg good and 4 kg expired; Casing is not tracked. */
async function dayToMake(request: APIRequestContext, page?: Page) {
  const made = await recipeBusiness(request);
  await pinDay(request, LOTS_DAY, page);
  const tocino = await trackStock(request, "Tocino", (index) => [12, 0][index]);
  const { productId, variantIds } = await trackStock(request, "Pork", () => 15);
  await switchLots(request, productId, "start");
  await receiveLot(request, variantIds[0], "OLD", dayBeforeLots(), 4);
  const [small, big] = (await (await request.get(`${API}/products`, { headers: OWNER })).json()).items.find((p: { id: number }) => p.id === tocino.productId).sellingUnits;
  const lines = [{ sellingUnitId: small.id, quantity: 96 }, { sellingUnitId: big.id, quantity: 4 }];
  const order = await request.post(`${resellerApi(made.link)}/orders`, { data: { lines, note: "", idempotencyKey: randomUUID() } });
  expect(order.status()).toBe(201);
  await confirmOrder(request, (await order.json()).id);
  return made;
}

test("recipes: the production run says what everything takes, what there is of it and what is short, also on paper", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  await dayToMake(request, page);
  // The kitchen reads it too.
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  await page.goto("/production-run");
  await expect(dayRow(page, "Tocino · 250 g").getByRole("cell")).toHaveText(["Tocino · 250 gMade", "pack", "96 12 on hand", "1"]);
  await expect(neededRow(page, "Pork")).toContainText("needs 20 kg, 19 on hand, 4 expired, short by 5");
  await expect(neededRow(page, "Casing")).toContainText("needs 100 pc, not tracked");
  await expect(ingredientsNeeded(page).getByText("Not counted, for want of a recipe: Tocino · 500 g")).toBeVisible();
  await shot(page, "ingredients-needed");

  await page.setViewportSize({ width: PAPER, height: 900 });
  await page.emulateMedia({ media: "print" });
  await expect(neededRow(page, "Pork")).toBeVisible();
  await shot(page, "ingredients-printout");
  await expectFits(page, "the printout");
});

test("recipes: a day whose products have none says nothing of ingredients, nor does an API from before them", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const { tocino, small } = await dayToMake(request, page);
  await page.goto("/production-run");
  await expect(ingredientsNeeded(page)).toBeVisible();
  await request.post(`${API}/__legacy`);
  await page.reload();
  await expect(page.getByRole("row", { name: "Tocino · 250 g pack 96 1", exact: true })).toBeVisible();
  await expect(ingredientsNeeded(page)).toHaveCount(0);
  await request.post(`${API}/__paged`);
  expect((await request.delete(`${API}/products/${tocino}/variants/${small}/recipe`, { headers: OWNER })).status()).toBe(204);
  await page.reload();
  await expect(dayRow(page, "Tocino · 250 g").getByRole("cell")).toHaveText(["Tocino · 250 gMade", "pack", "96 12 on hand", "1"]);
  await expect(ingredientsNeeded(page)).toHaveCount(0);
});

test("phone: what the production run needs fits 390 px and the paper, with names, a label and a unit that have no space", async ({ browser, baseURL, request }) => {
  const link = await wideBusiness(request);
  const productId = await productIdOf(request, WIDE_NAME);
  const flour = await addNotForSale(request, unbroken("M", 80), "kg");
  await saveRecipe(request, productId, await variantOf(request, productId), 1, [[flour.variantId, 9999999.999]]);
  await trackStock(request, unbroken("M", 80), () => 9999999.999);
  await trackStock(request, WIDE_NAME, () => 9999999);
  await confirmOrder(request, await placeOrder(request, link, [[WIDE_NAME, 9999]]));
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/production-run");
  const row = ingredientsNeeded(page).getByRole("listitem");
  await expect(row).toContainText("on hand, short by");
  await expectInView(row.getByText(/^needs/), "what is needed");
  await expectFits(page, "the production run");
  await shot(page, "ingredients-phone");
  await page.setViewportSize({ width: PAPER, height: 900 });
  await page.emulateMedia({ media: "print" });
  await expectFits(page, "the printout");
});

// Threat T19 of plan PI13: a name or a label like markup is text on every screen of what is not for
// sale and of recipes, and on the paper.
const MARKUP_LABEL = "<b>Bread</b> flour";
const MARKUP_ITEM = `${MARKUP} · ${MARKUP_LABEL}`;
const MARKUP_MADE = `Tocino ${MARKUP}`;
const MARKUP_WITHOUT = "<b>Longganisa</b>";

/** What is made and what goes into it, each named like markup. The first comes in two sizes, and the one labelled like markup takes 10 kg of the second for 48; one more product has no recipe. */
async function markupBusiness(request: APIRequestContext): Promise<{ link: string; made: number }> {
  const [link] = await freshBusiness(request, { products: [[MARKUP_MADE, "pack", 110], [MARKUP_WITHOUT, "pack", 120]], resellers: PANTRY_SEED.resellers });
  const flour = await addNotForSale(request, MARKUP, "kg");
  await labelFirst(request, flour.productId, MARKUP_LABEL);
  const made = await productIdOf(request, MARKUP_MADE);
  await labelFirst(request, made, MARKUP_LABEL);
  expect((await request.post(`${API}/products/${made}/variants`, { headers: OWNER, data: { label: "500 g", price: 210 } })).status()).toBe(201);
  await saveRecipe(request, made, await variantOf(request, made), 48, [[flour.variantId, 10]]);
  return { link, made };
}

/** Fails when a name or a label became an element of the page, or ran. */
function markupCheck(page: Page) {
  const alerts: string[] = [];
  page.on("dialog", (dialog) => {
    alerts.push(dialog.message());
    void dialog.dismiss();
  });
  return async () => {
    await expect(page.locator("img[src='x'], b")).toHaveCount(0);
    expect(alerts).toEqual([]);
  };
}

test("not for sale: a name and a label like markup are text on the row and in what is asked before a first price", async ({ browser, baseURL, request }) => {
  await markupBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const expectText = markupCheck(page);
  await page.goto("/products");
  const flour = page.getByRole("table").getByRole("row").filter({ has: page.getByRole("button", { name: MARKUP, exact: true }) });
  await expect(flour.getByText(MARKUP, { exact: true })).toBeVisible();
  await expect(flour.getByText("Not for sale")).toBeVisible();
  await expectText();

  await flour.getByRole("button", { name: "No price" }).click();
  await flour.getByLabel(`Price of ${MARKUP}`).fill("50");
  await flour.getByRole("button", { name: "Save" }).click();
  await expect(onSale(page).getByRole("heading")).toHaveText(`Put ${MARKUP} on sale?`);
  await expect(onSale(page).getByText(`Sell ${MARKUP_ITEM} at ₱50.00 per kg? It will be on every reseller's price list.`, { exact: true })).toBeVisible();
  await expectText();
});

test("recipes: names and labels like markup are text to the owner, to staff and on the production run, also on paper", async ({ browser, baseURL, request }) => {
  const { link, made } = await markupBusiness(request);
  await confirmOrder(request, await placeOrder(request, link, [[MARKUP_MADE, 96], [MARKUP_WITHOUT, 1]]));
  const page = await signedIn(browser, baseURL!);
  const expectText = markupCheck(page);
  await page.goto(`/products/${made}/recipe`);
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(`Recipe of ${MARKUP_MADE}`);
  await expect(page.getByLabel("Variant", { exact: true }).getByRole("option")).toHaveText([MARKUP_LABEL, "500 g"]);
  await expect(ingredientRow(page, 1).getByLabel("Ingredient").locator("option:checked")).toHaveText(MARKUP_ITEM);
  await expectText();
  await page.getByRole("button", { name: "Remove recipe" }).click();
  await expect(page.getByRole("dialog").getByRole("heading")).toHaveText(`Remove the recipe of ${MARKUP_MADE} · ${MARKUP_LABEL}?`);
  await expectText();

  await request.post(`${API}/__role`, { data: { role: "staff" } });
  await page.reload();
  await expect(page.getByText("A batch makes 48 pack")).toBeVisible();
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(`Recipe of ${MARKUP_MADE}`);
  await expect(ingredientRow(page, 1).getByText(MARKUP_ITEM, { exact: true })).toBeVisible();
  await expectText();

  await page.goto("/production-run");
  for (const media of ["screen", "print"] as const) {
    await page.emulateMedia({ media });
    await expect(ingredientsNeeded(page).getByText(MARKUP_ITEM, { exact: true })).toBeVisible();
    await expect(ingredientsNeeded(page).getByText(`Not counted, for want of a recipe: ${MARKUP_WITHOUT}`, { exact: true })).toBeVisible();
    await expectText();
  }
});

// Plan PI13 B: what was made. The day, the fake's clock and the page's are those of dayToMake.
const madeButton = (page: Page, name: string) => dayRow(page, name).getByRole("button", { name: `Made, ${name}` });
const madeDialog = (page: Page, name: string) => page.getByRole("dialog", { name: `Made: ${name}` });
const usedLine = (dialog: Locator, name: string) => dialog.getByRole("list", { name: "Ingredients" }).getByRole("listitem").filter({ hasText: name });
const movesOf = (dialog: Locator) => dialog.getByRole("list", { name: "What this changes in the stock" }).getByRole("listitem");
const runsKept = async (request: APIRequestContext) => (await (await request.get(`${API}/production-runs`, { headers: OWNER })).json()).items as { id: number; produced: number; forDate: string | null }[];

/** Loses the answer to the next record of what was made: the API kept it, and the page does not know. */
async function loseRun(page: Page) {
  let lost = false;
  await page.route(/\/production-runs$/, async (route) => {
    if (lost || route.request().method() !== "POST") return route.fallback();
    lost = true;
    await route.fetch();
    await route.abort();
  });
}

test("made: staff record what the day made, and the day, its ingredients and the stock follow", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  await dayToMake(request, page);
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  await page.goto("/production-run");
  const row = dayRow(page, "Tocino · 250 g");
  await expect(row).not.toContainText("made");
  await madeButton(page, "Tocino · 250 g").click();
  const dialog = madeDialog(page, "Tocino · 250 g");
  await expect(dialog.getByLabel("Made in pack")).toHaveValue("96");
  const pork = usedLine(dialog, "Pork");
  await expect(pork.getByLabel("Pork used in kg")).toHaveValue("20");
  await expect(pork).toContainText("Pork: 15 on hand (4 more are expired and are not taken), this takes 20: 5 short");
  await expect(usedLine(dialog, "Casing").getByLabel("Casing used in pc")).toHaveValue("100");
  await expect(movesOf(dialog)).toHaveText(["+96 pack Tocino · 250 g", "-20 kg Pork"]);
  await shot(page, "made-dialog");

  await dialog.getByLabel("Made in pack").fill("48");
  await expect(pork.getByLabel("Pork used in kg")).toHaveValue("10");
  await expect(dialog.getByText("short")).toHaveCount(0);
  await dialog.getByLabel("Made in pack").fill("0");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByText("Enter a whole number from 1 to 9999999.")).toBeVisible();
  await dialog.getByLabel("Made in pack").fill("96");
  // Being short stops nobody. The answer is lost, and the second press makes no second run.
  await loseRun(page);
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText("Could not save, try again");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByText("Recorded 96 pack Tocino · 250 g")).toBeVisible();
  expect(await runsKept(request)).toMatchObject([{ produced: 96, forDate: "2027-02-15" }]);

  // The day was read again: what was made is made, and nothing is needed for it.
  await expect(row).toContainText("made 96 of 96");
  await expect(row).toContainText("108 on hand");
  await expect(ingredientsNeeded(page)).toHaveCount(0);
  await shot(page, "made-day");
  await madeButton(page, "Tocino · 250 g").click();
  await expect(dialog.getByLabel("Made in pack")).toHaveValue("");
  await expect(pork.getByLabel("Pork used in kg")).toHaveValue("");
  await expect(movesOf(dialog)).toHaveCount(0);
  await dialog.getByRole("button", { name: "Cancel" }).click();
  await expect(dialog).toBeHidden();

  // The kitchen reads what is made on the paper, and presses nothing there.
  await page.emulateMedia({ media: "print" });
  await expect(row.getByText("made 96 of 96")).toBeVisible();
  await expect(madeButton(page, "Tocino · 250 g")).toBeHidden();
  await page.emulateMedia({ media: "screen" });

  await page.goto("/stock");
  await expect(stockRow(page, "Tocino · 250 g")).toContainText("108 on hand");
  await expect(stockRow(page, "Pork")).toContainText("-1 on hand");
});

test("made: a run whose answer was lost is not offered again once its dialog was closed", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  await dayToMake(request, page);
  await page.goto("/production-run");
  await loseRun(page);
  await madeButton(page, "Tocino · 250 g").click();
  const dialog = madeDialog(page, "Tocino · 250 g");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText("Could not save, try again");
  await dialog.getByRole("button", { name: "Cancel" }).click();
  await expect(dialog).toBeHidden();
  await expect(dayRow(page, "Tocino · 250 g")).toContainText("made 96 of 96");
  await expect(madeList(page).getByRole("listitem")).toContainText(["96 pack Tocino · 250 g"]);

  // The API kept it. The form starts from that and says so, and pressing Save by habit makes no second run.
  await madeButton(page, "Tocino · 250 g").click();
  await expect(dialog.getByLabel("Made in pack")).toHaveValue("");
  await expect(dialog.getByText("made 96 of 96")).toBeVisible();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByText("Enter a whole number from 1 to 9999999.")).toBeVisible();
  await dialog.getByRole("button", { name: "Cancel" }).click();
  expect(await runsKept(request)).toHaveLength(1);
  await expect(dayRow(page, "Tocino · 250 g")).toContainText("made 96 of 96");
});

test("made: a page that went stale offers what is left now, and nothing when the day cannot be read", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const { small } = await dayToMake(request, page);
  await page.goto("/production-run");
  const row = dayRow(page, "Tocino · 250 g");
  const dialog = madeDialog(page, "Tocino · 250 g");
  await expect(row).toContainText("12 on hand");
  // Another phone records a part, and then the rest.
  for (const [produced, left, made] of [[60, "36", "made 60 of 96"], [36, "", "made 96 of 96"]] as const) {
    await recordRun(request, small, produced, { forDate: "2027-02-15" });
    await expect(row).not.toContainText(made);
    await madeButton(page, "Tocino · 250 g").click();
    await expect(dialog.getByLabel("Made in pack")).toHaveValue(left);
    await expect(dialog.getByText(made)).toBeVisible();
    await dialog.getByRole("button", { name: "Cancel" }).click();
    await expect(row).toContainText(made);
  }

  await page.route(/\/api\/production-run\?/, (route) => route.fulfill({ status: 503, json: {} }));
  await madeButton(page, "Tocino · 250 g").click();
  await expect(dialog.getByRole("status")).toHaveText("Could not load this, try again");
  await expect(dialog.getByRole("textbox")).toHaveCount(0);
  await expect(dialog.getByRole("button", { name: "Save" })).toHaveCount(0);
});

test("made: a part of the day leaves the rest to make, and what went in may be something else", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  await dayToMake(request, page);
  await addNotForSale(request, "Vinegar", "kg");
  await trackStock(request, "Vinegar", () => 3);
  await page.goto("/production-run");
  await madeButton(page, "Tocino · 250 g").click();
  const dialog = madeDialog(page, "Tocino · 250 g");
  await usedLine(dialog, "Pork").getByLabel("Pork used in kg").fill("12");
  await dialog.getByLabel("Made in pack").fill("60");
  await expect(usedLine(dialog, "Pork").getByLabel("Pork used in kg")).toHaveValue("12");
  await dialog.getByRole("button", { name: "Remove Casing" }).click();
  await dialog.getByRole("button", { name: "Add ingredient" }).click();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByText("Choose an ingredient.")).toBeVisible();
  const added = dialog.getByRole("combobox", { name: "Ingredient" });
  // What is on the form already is not offered again, nor is what is made.
  expect(await optionsOf(added)).toEqual(["Casing", "Choose an ingredient", "Tocino · 500 g", "Vinegar"]);
  await added.selectOption("Vinegar");
  await dialog.getByLabel("Vinegar used in kg").fill("0.5");
  await expect(movesOf(dialog)).toHaveText(["+60 pack Tocino · 250 g", "-12 kg Pork", "-0.5 kg Vinegar"]);
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(dayRow(page, "Tocino · 250 g")).toContainText("made 60 of 96");
  await expect(neededRow(page, "Pork")).toContainText("needs 7.5 kg, 7 on hand, 4 expired, short by 4.5");
  await madeButton(page, "Tocino · 250 g").click();
  await expect(dialog.getByLabel("Made in pack")).toHaveValue("36");
});

test("made: a conflict says what moved, else the API's own words, and a spent key is no lot problem", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const made = await dayToMake(request, page);
  await loseRun(page);
  await page.goto("/production-run");
  await madeButton(page, "Tocino · 250 g").click();
  const dialog = madeDialog(page, "Tocino · 250 g");
  await dialog.getByLabel("Made in pack").fill("60");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText("Could not save, try again");
  // It was kept. What is typed now is another run, and the stock is no longer as the form showed it.
  await dialog.getByLabel("Made in pack").fill("61");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText("On hand is now Pork 6.5 (4 expired). It changed since you opened this, or an earlier save went through: check before saving again.");
  await expect(dialog.getByLabel("Made in pack")).toHaveValue("61");
  await expect(usedLine(dialog, "Pork")).toContainText("Pork: 2.5 on hand");
  await dialog.getByRole("button", { name: "Cancel" }).click();
  expect(await runsKept(request)).toHaveLength(1);

  // Of what is not tracked no figure moves: the refusal says it itself, and that the run may be kept.
  await saveRecipe(request, made.tocino, made.small, 48, [[made.casing, 50]]);
  await page.unrouteAll();
  await loseRun(page);
  await page.reload();
  await madeButton(page, "Tocino · 250 g").click();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText("Could not save, try again");
  await dialog.getByLabel("Made in pack").fill("37");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText(
    "Idempotency key already used. An earlier save may have gone through: close this and see what was made before saving again.",
  );
  await expect(dialog.getByText("lot")).toHaveCount(0);
});

test("made: goods tracked by lot enter one, named by the code and the date of the batch", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const { tocino } = await dayToMake(request, page);
  await switchLots(request, tocino, "start");
  await page.goto("/production-run");
  await madeButton(page, "Tocino · 250 g").click();
  const dialog = madeDialog(page, "Tocino · 250 g");
  await expect(dialog.getByText("A lot this product already has is found by its code and date.")).toBeVisible();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByText("Give a lot code or an expiry date.")).toBeVisible();
  await dialog.getByLabel("Lot code").fill("<b>B7</b>");
  await dialog.getByLabel("Expiry date").fill("2072-02-20");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByText("Check the year.")).toBeVisible();
  await dialog.getByLabel("Expiry date").fill("2027-03-20");
  await shot(page, "made-lot");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await page.goto("/stock");
  await stockRow(page, "Tocino · 250 g").getByRole("link", { name: "Tocino · 250 g" }).click();
  await expect(lotLine(page, "<b>B7</b>, expires 20 Mar 2027")).toContainText("96");
  await expect(page.locator("b", { hasText: "B7" })).toHaveCount(0);
});

test("made: a key sent again with its lot's code in other letters made another run", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const { tocino } = await dayToMake(request, page);
  await switchLots(request, tocino, "start");
  await page.goto("/production-run");
  await loseRun(page);
  await madeButton(page, "Tocino · 250 g").click();
  const dialog = madeDialog(page, "Tocino · 250 g");
  await dialog.getByLabel("Lot code").fill("A1");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText("Could not save, try again");
  // It is the same lot, but the run kept "A1" as it was typed: the API answers 409, never the run.
  await dialog.getByLabel("Lot code").fill("a1");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText(/^On hand is now Pork -1 \(4 expired\)\. It changed since you opened this/);
  expect(await runsKept(request)).toHaveLength(1);
});

test("made: an API from before it has no control, and the day's ingredients are for all of it", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  await dayToMake(request, page);
  // The release with recipes and without what was made.
  await page.route(/\/api\/production-run\?/, async (route) => {
    const response = await route.fetch();
    const day = await response.json();
    for (const line of day.lines) for (const field of ["made", "left"]) delete line[field];
    await route.fulfill({ response, json: day });
  });
  await page.goto("/production-run");
  await expect(page.getByRole("region", { name: "Ingredients for everything above" })).toBeVisible();
  await expect(page.getByRole("button", { name: /^Made/ })).toHaveCount(0);
});

const madeList = (page: Page) => page.getByRole("region", { name: "What was made" });
const otherButton = (page: Page) => page.getByRole("button", { name: "Make something else" });
const otherDialog = (page: Page) => page.getByRole("dialog", { name: "Make something else" });

/** Records so much of a variant with nothing that went in. */
async function recordRun(request: APIRequestContext, variantId: number, produced: number, more: object = {}): Promise<number> {
  const made = await request.post(`${API}/production-runs`, { headers: OWNER, data: { variantId, produced, lines: [], idempotencyKey: randomUUID(), ...more } });
  expect(made.status()).toBe(201);
  return (await made.json()).id;
}

test("made: something else is made on a day with nothing to make, and the list says what, for when and by whom", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, PANTRY_SEED);
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, LOTS_DAY, page);
  const vinegar = await addNotForSale(request, "Vinegar", "kg");
  const sauce = await addNotForSale(request, "Sauce", "kg");
  await saveRecipe(request, sauce.productId, sauce.variantId, 10, [[vinegar.variantId, 4]]);
  await trackStock(request, "Vinegar", () => 9);
  await recordRun(request, await variantOf(request, await productIdOf(request, "Tocino")), 5, { forDate: "2027-02-15" });
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  await page.goto("/production-run");
  await expect(page.getByRole("heading", { name: /^Nothing to make for/ })).toBeVisible();
  await expect(madeList(page).getByRole("listitem")).toHaveText([/^5 pack Tocinofor Mon, 15 Feb · E2E \(owner\) · \w{3}, \d{1,2} \w{3} \d{2}:\d{2}$/]);

  await otherButton(page).click();
  const dialog = otherDialog(page);
  await expect(dialog.getByLabel("Made in")).toHaveCount(0);
  const choice = dialog.getByLabel("What was made");
  // The products are read once the dialog is open.
  await expect(choice.getByRole("option")).toHaveCount(4);
  expect(await optionsOf(choice)).toEqual(["Choose a product", "Sauce", "Tocino", "Vinegar"]);
  await choice.selectOption("Tocino");
  await expect(dialog.getByLabel("Made in pack")).toHaveValue("");
  await expect(dialog.getByRole("list", { name: "Ingredients" }).getByRole("listitem")).toHaveCount(0);
  await choice.selectOption("Sauce");
  await dialog.getByLabel("Made in kg").fill("25");
  await expect(usedLine(dialog, "Vinegar").getByLabel("Vinegar used in kg")).toHaveValue("10");
  await expect(dialog.getByText("Vinegar: 9 on hand, this takes 10: 1 short")).toBeVisible();
  await expect(movesOf(dialog)).toHaveText(["-10 kg Vinegar"]);
  await shot(page, "made-other");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  // The newest is the first, and it is for no day.
  await expect(madeList(page).getByRole("listitem")).toHaveText([/^25 kg SauceRamon Cruz \(staff\) · \w{3}, /, /^5 pack Tocino/]);
  expect(await runsKept(request)).toMatchObject([{ produced: 25, forDate: null }, { produced: 5 }]);
  await shot(page, "made-list");
  // Nobody presses anything on the paper.
  await page.emulateMedia({ media: "print" });
  await expect(otherButton(page)).toBeHidden();
  await expect(madeList(page)).toBeHidden();
});

test("made: something else whose answer was lost is in the list once its dialog was closed", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, PANTRY_SEED);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/production-run");
  await expect(madeList(page).getByText("Nothing was recorded yet.")).toBeVisible();
  // The form is for no day, so it cannot say what was made: the list does, however the dialog is closed.
  for (const [kept, leave] of [
    [1, (dialog: Locator) => dialog.getByRole("button", { name: "Cancel" }).click()],
    [2, () => page.keyboard.press("Escape")],
  ] as const) {
    await loseRun(page);
    await otherButton(page).click();
    const dialog = otherDialog(page);
    await dialog.getByLabel("What was made").selectOption("Tocino");
    await dialog.getByLabel("Made in pack").fill("5");
    await dialog.getByRole("button", { name: "Save" }).click();
    await expect(dialog.getByRole("alert")).toHaveText("Could not save, try again");
    await leave(dialog);
    await expect(dialog).toBeHidden();
    await expect(madeList(page).getByRole("listitem")).toHaveCount(kept);
    await expect(madeList(page).getByRole("listitem").first()).toContainText("5 pack Tocino");
    expect(await runsKept(request)).toHaveLength(kept);
  }
});

test("made: a save answered after its dialog was closed leaves something else that is being typed", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, PANTRY_SEED);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/production-run");
  const answer = await holdAnswer(page, "POST", /\/production-runs$/, { times: 1 });
  const dialog = otherDialog(page);
  const type = async (produced: string) => {
    await otherButton(page).click();
    await dialog.getByLabel("What was made").selectOption("Tocino");
    await dialog.getByLabel("Made in pack").fill(produced);
  };
  await type("5");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect.poll(() => runsKept(request)).toHaveLength(1);
  await dialog.getByRole("button", { name: "Cancel" }).click();
  await expect(dialog).toBeHidden();

  await type("7");
  answer();
  await expect(page.getByText("Recorded 5 pack Tocino")).toBeVisible();
  await expect(dialog.getByLabel("Made in pack")).toHaveValue("7");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(madeList(page).getByRole("listitem")).toContainText(["7 pack Tocino", "5 pack Tocino"]);
});

test("made: the list is there under what the day makes, 50 at a time, and follows what a row records", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const { small } = await dayToMake(request, page);
  for (let made = 1; made <= 51; made += 1) await recordRun(request, small, made);
  await page.goto("/production-run");
  const items = madeList(page).getByRole("listitem");
  await expect(items).toHaveCount(50);
  await expect(items.first()).toContainText("51 pack Tocino · 250 g");
  await madeList(page).getByRole("button", { name: "Load more" }).click();
  await expect(items).toHaveCount(51);
  await madeButton(page, "Tocino · 250 g").click();
  await madeDialog(page, "Tocino · 250 g").getByRole("button", { name: "Save" }).click();
  await expect(items).toHaveCount(52);
  await expect(items.first()).toContainText("96 pack Tocino · 250 g");
  await expect(otherButton(page)).toBeVisible();
});

test("made: an API from before it has no list and nothing else to make, and says nothing of it", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, PANTRY_SEED);
  await request.post(`${API}/__legacy`);
  const page = await signedIn(browser, baseURL!);
  const read = page.waitForResponse((answer) => answer.url().includes("/production-runs"));
  await page.goto("/production-run");
  expect((await read).status()).toBe(404);
  await expect(page.getByRole("heading", { name: /^Nothing to make for/ })).toBeVisible();
  await expect(otherButton(page)).toHaveCount(0);
  await expect(madeList(page)).toHaveCount(0);
  await expect(page.getByText("Could not load what was made, try again")).toHaveCount(0);
});

const runTitle = (page: Page, what: string) => page.getByRole("heading", { name: what, level: 1 });

test("made: a run opens from the list and by its address, with what was planned beside what was used", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const { small, pork } = await dayToMake(request, page);
  const id = await recordRun(request, small, 96, { forDate: "2027-02-15", lines: [{ ingredientVariantId: pork, used: 18 }] });
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  await page.goto("/production-run");
  await madeList(page).getByRole("link", { name: "96 pack Tocino · 250 g" }).click();
  await expect(page).toHaveURL(new RegExp(`/production-run\\?made=${id}$`));
  await expect(runTitle(page, "96 pack Tocino · 250 g")).toBeVisible();
  await expect(page.getByText(/^for Mon, 15 Feb · E2E \(owner\) · /)).toBeVisible();
  // Casing was not used, and the run says so.
  await expect(page.getByRole("list", { name: "What went in" }).getByRole("listitem")).toHaveText(["Porkplanned 20 kg, used 18 kg", "Casingplanned 100 pc, used 0 pc"]);
  await shot(page, "made-run");
  await page.getByRole("link", { name: "← Production run" }).click();
  await expect(page).toHaveURL(/\/production-run\?date=2027-02-15$/);
  await expect(dayRow(page, "Tocino · 250 g")).toContainText("made 96 of 96");

  for (const other of ["999", "abc", ""]) {
    await page.goto(`/production-run?made=${other}`);
    await expect(page.getByRole("heading", { name: "Nothing was made under this address" })).toBeVisible();
  }
});

test("made: a lot and the history of its product say which run made it and which used it", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const { tocino, small } = await dayToMake(request, page);
  await switchLots(request, tocino, "start");
  const tray = await addNotForSale(request, "Party tray", "pc");
  const first = await recordRun(request, small, 96, { lotCode: "<b>B7</b>", expiresOn: "2027-03-20" });
  const second = await recordRun(request, tray.variantId, 2, { lines: [{ ingredientVariantId: small, used: 6 }] });

  await page.goto(`/stock/${small}?product=${tocino}`);
  const check = async () => {
    await expect(movedLine(page, /^Made · the run.*\+96/).getByRole("link", { name: "the run" })).toHaveAttribute("href", `/production-run?made=${first}`);
    await expect(movedLine(page, /^Used to make · the run.*-6/).getByRole("link", { name: "the run" })).toHaveAttribute("href", `/production-run?made=${second}`);
  };
  await check();
  await lotLine(page, "<b>B7</b>, expires 20 Mar 2027").getByRole("link").first().click();
  await expect(page.getByRole("heading", { name: "<b>B7</b>, expires 20 Mar 2027" })).toBeVisible();
  await check();
  await shot(page, "made-lot-page");
  await movedLine(page, /^Made/).getByRole("link", { name: "the run" }).click();
  await expect(runTitle(page, "96 pack Tocino · 250 g")).toBeVisible();
  await expect(page.getByText("Lot: <b>B7</b>, expires 20 Mar 2027")).toBeVisible();
  await expect(page.locator("b", { hasText: "B7" })).toHaveCount(0);
  await page.goto(`/production-run?made=${second}`);
  await expect(page.getByRole("list", { name: "What went in" }).getByRole("listitem")).toHaveText(["Tocino · 250 gused 6 pack"]);
});

test("made: a run that cannot be read says so, and Try again reads it", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const { small } = await dayToMake(request, page);
  const id = await recordRun(request, small, 5);
  await page.route(/\/production-runs\/\d+$/, (route) => route.fulfill({ status: 503, json: {} }));
  await page.goto(`/production-run?made=${id}`);
  await expect(page.getByRole("main").getByRole("alert")).toHaveText("What was made could not be loaded.");
  await page.unrouteAll();
  await page.getByRole("button", { name: "Try again" }).click();
  await expect(runTitle(page, "5 pack Tocino · 250 g")).toBeVisible();
});

/** Fails when a dialog scrolls sideways or a button of it is outside the screen. */
async function expectDialogFits(page: Page, dialog: Locator, what: string) {
  const { scrollWidth, clientWidth } = await dialog.evaluate((el) => ({ scrollWidth: el.scrollWidth, clientWidth: el.clientWidth }));
  expect(scrollWidth, what).toBeLessThanOrEqual(clientWidth);
  for (const button of await dialog.getByRole("button").all()) await expectInView(button, `${what}: ${await button.innerText()}`);
  for (const box of await dialog.getByRole("textbox").all()) await expectInView(box, `${what}: a field`);
  await expectFits(page, what);
}

for (const [what, wide] of [["ordinary names", false], ["names, a label, a unit and a lot code without a space", true]] as const) {
  test(`phone: what was made, its dialogs, its list and a run fit 390 px with ${what}`, async ({ browser, baseURL, request }) => {
    const [made, ingredient] = wide ? [WIDE_NAME, unbroken("M", 80)] : ["Tocino", "Pork shoulder"];
    const code = wide ? unbroken("W", 40) : "B7";
    const link = wide ? await wideBusiness(request) : (await freshBusiness(request, PANTRY_SEED))[0];
    const productId = await productIdOf(request, made);
    if (!wide) await labelFirst(request, productId, "250 g");
    const variantId = await variantOf(request, productId);
    const full = `${made} · ${wide ? WIDE_LABEL : "250 g"}`;
    const flour = await addNotForSale(request, ingredient, "kg");
    await saveRecipe(request, productId, variantId, 1, [[flour.variantId, 1000]]);
    await trackStock(request, ingredient, () => 9999.125);
    await trackStock(request, made, () => 0);
    await switchLots(request, productId, "start");
    await confirmOrder(request, await placeOrder(request, link, [[made, 9999]]));
    const page = await signedIn(browser, baseURL!, PHONE);
    await page.goto("/production-run");
    const open = madeButton(page, full);
    await expect(open).toBeVisible();
    await expectInView(open, "Made");
    await expectInView(otherButton(page), "Make something else");
    await expectFits(page, "the day");

    await open.click();
    const dialog = madeDialog(page, full);
    await expect(dialog.getByRole("textbox").first()).toHaveValue("9999");
    await expect(dialog.getByText(/9989000\.875 short$/)).toBeVisible();
    await dialog.getByRole("button", { name: "Add ingredient" }).click();
    await dialog.getByLabel("Lot code").fill(code);
    await expectDialogFits(page, dialog, "the dialog");
    await expectInView(dialog.getByText(/9989000\.875 short$/), "what is short");
    await expectInView(movesOf(dialog).first(), "what it changes");
    await shot(page, `made-dialog-phone-${wide}`);
    await dialog.getByRole("button", { name: "Remove this line" }).click();
    await dialog.getByRole("button", { name: "Save" }).click();
    await expect(dialog).toBeHidden();
    await expectInView(page.getByText(/^Recorded 9999 /), "what the save says");
    await expect(dayRow(page, full)).toContainText("made 9999 of 9999");
    const item = madeList(page).getByRole("listitem");
    await expect(item).toContainText("E2E (owner)");
    await expectInView(item.getByRole("link"), "a run of the list");
    await expectInView(item.getByText("E2E (owner)"), "who made it");
    await expectFits(page, "the day once it is made");
    await shot(page, `made-day-phone-${wide}`);

    await otherButton(page).click();
    const other = otherDialog(page);
    await other.getByLabel("What was made").selectOption(full);
    await expect(other.getByLabel("Lot code")).toBeVisible();
    await expectDialogFits(page, other, "the dialog for something else");
    await other.getByRole("button", { name: "Cancel" }).click();

    await item.getByRole("link").click();
    await expect(page.getByText(`Lot: ${code}, no expiry date`)).toBeVisible();
    await expectFits(page, "a run");
    await expectInView(page.getByText(/^planned /), "what was planned and used");
    await shot(page, `made-run-phone-${wide}`);
    await page.goto(`/stock/${variantId}?product=${productId}`);
    await expect(movedLine(page, /Made · the run/)).toBeVisible();
    await expectInView(movedLine(page, /Made · the run/).getByRole("link", { name: "the run" }), "the run of a movement");
    await expectFits(page, "the history");
  });
}

test("made: names and labels like markup are text in the dialogs, in the list and in a run", async ({ browser, baseURL, request }) => {
  const { link, made } = await markupBusiness(request);
  await trackStock(request, MARKUP, () => 1);
  await trackStock(request, MARKUP_MADE, () => 0);
  await confirmOrder(request, await placeOrder(request, link, [[MARKUP_MADE, 96]]));
  const page = await signedIn(browser, baseURL!);
  const expectText = markupCheck(page);
  const full = `${MARKUP_MADE} · ${MARKUP_LABEL}`;
  await page.goto("/production-run");
  await madeButton(page, full).click();
  const dialog = madeDialog(page, full);
  await expect(dialog.getByText(`${MARKUP_ITEM}: 1 on hand, this takes 20: 19 short`, { exact: true })).toBeVisible();
  await expect(movesOf(dialog)).toHaveText([`+96 pack ${full}`, `-20 kg ${MARKUP_ITEM}`]);
  await expectText();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(page.getByText(`Recorded 96 pack ${full}`)).toBeVisible();
  await expectText();
  await otherButton(page).click();
  await otherDialog(page).getByLabel("What was made").selectOption(full);
  await expect(usedLine(otherDialog(page), MARKUP_ITEM)).toBeVisible();
  await expectText();
  await otherDialog(page).getByRole("button", { name: "Cancel" }).click();
  await madeList(page).getByRole("link", { name: `96 pack ${full}` }).click();
  await expect(runTitle(page, `96 pack ${full}`)).toBeVisible();
  await expect(page.getByRole("list", { name: "What went in" }).getByText(MARKUP_ITEM, { exact: true })).toBeVisible();
  await expectText();
  await page.goto(`/stock/${await variantOf(request, made)}?product=${made}`);
  await expect(page.getByRole("link", { name: "the run" }).filter({ visible: true })).toHaveCount(1);
  await expectText();
});

// Purchasing (plan PI14, E1): suppliers and what is ordered of them, the owner's alone.

interface SupplierSeed {
  name: string;
  contactName?: string;
  mobile?: string;
  email?: string;
  address?: string;
  note?: string;
}

async function addSupplier(request: APIRequestContext, supplier: SupplierSeed): Promise<number> {
  const added = await request.post(`${API}/suppliers`, { headers: OWNER, data: supplier });
  expect(added.status()).toBe(201);
  return (await added.json()).id;
}

const supplierRow = (page: Page, name: string) => lineOf(page, name).filter({ visible: true });
const supplierDialog = (page: Page, title: string) => page.getByRole("dialog", { name: title, exact: true });

test("suppliers: the owner adds one, is told what does not check, changes it, retires it and restores it", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  const expectText = markupCheck(page);
  await page.goto("/stock/suppliers");
  await expect(page.getByRole("heading", { name: "Suppliers", level: 1 })).toBeVisible();
  await expect(page.getByRole("heading", { name: "No suppliers yet" })).toBeVisible();

  await page.getByRole("button", { name: "Add supplier" }).first().click();
  const adding = supplierDialog(page, "Add supplier");
  await adding.getByLabel("Mobile number (optional)").fill("12345");
  await adding.getByRole("button", { name: "Add", exact: true }).click();
  await expect(adding.getByText("Enter a name.")).toBeVisible();
  await expect(adding.getByText("Enter a Philippine mobile number")).toBeVisible();
  await adding.getByLabel("Name", { exact: true }).fill("<b>Acme</b> Flour");
  await adding.getByLabel("Contact person (optional)").fill("Ms. Reyes");
  await adding.getByLabel("Mobile number (optional)").fill("0917 555 0101");
  await adding.getByLabel("Email address (optional)").fill("orders@example.com");
  await adding.getByLabel("Address (optional)", { exact: true }).fill("12 Mabini St, Lucban");
  await adding.getByLabel("Note (optional)").fill("Delivers on Tuesdays");
  await adding.getByRole("button", { name: "Add", exact: true }).click();
  await expect(adding).toBeHidden();
  await expect(page.getByText("<b>Acme</b> Flour added")).toBeVisible();
  const acme = supplierRow(page, "<b>Acme</b> Flour");
  await expect(acme).toContainText("Ms. Reyes");
  await expect(acme).toContainText("0917 555 0101");
  await expect(acme).toContainText("Active");
  await expectText();
  await shot(page, "suppliers");

  // A name is taken once among those in use, and the dialog keeps what was typed.
  await page.getByRole("button", { name: "Add supplier" }).first().click();
  await adding.getByLabel("Name", { exact: true }).fill("<B>ACME</B> flour");
  await adding.getByRole("button", { name: "Add", exact: true }).click();
  await expect(adding.getByText("An active supplier already has this name")).toBeVisible();
  await expect(adding.getByLabel("Name", { exact: true })).toHaveValue("<B>ACME</B> flour");
  await adding.getByRole("button", { name: "Cancel" }).click();
  await expect(adding).toBeHidden();

  await acme.getByRole("button", { name: "<b>Acme</b> Flour", exact: true }).click();
  const changing = supplierDialog(page, "Change <b>Acme</b> Flour");
  await expect(changing.getByLabel("Email address (optional)")).toHaveValue("orders@example.com");
  await changing.getByLabel("Name", { exact: true }).fill("Acme");
  await changing.getByLabel("Note (optional)").fill("");
  await changing.getByRole("button", { name: "Save", exact: true }).click();
  await expect(changing).toBeHidden();
  const renamed = supplierRow(page, "Acme");
  await expect(renamed).toContainText("Ms. Reyes");

  await renamed.getByRole("button", { name: "Retire" }).click();
  await expect(renamed).toContainText("Retired");
  await renamed.getByRole("button", { name: "Restore" }).click();
  await expect(renamed).toContainText("Active");
  const stored = await (await request.get(`${API}/suppliers`, { headers: OWNER })).json();
  expect(stored).toEqual([{ id: 1, name: "Acme", contactName: "Ms. Reyes", mobile: "0917 555 0101", email: "orders@example.com", address: "12 Mabini St, Lucban", note: "", active: true }]);
  expect(errors).toEqual([]);
});

test("suppliers: staff see why not and ask for nothing, and an older API says it has none", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  await addSupplier(request, { name: "Acme" });
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  const page = await signedIn(browser, baseURL!);
  const asked: string[] = [];
  page.on("request", (r) => {
    if (/\/api\/(suppliers|purchase-orders)/.test(r.url())) asked.push(r.url());
  });
  await page.goto("/stock/suppliers");
  await expect(page.getByRole("heading", { name: "Only the owner can open this page" })).toBeVisible();
  await expect(page.getByText("Acme")).toHaveCount(0);
  expect(asked).toEqual([]);

  await request.post(`${API}/__role`, { data: { role: "owner" } });
  await request.post(`${API}/__legacy`);
  await page.goto("/stock/suppliers");
  await expect(page.getByText("Suppliers are not available yet. Try again in a few minutes.")).toBeVisible();
});

test("phone: suppliers and their dialog fit 390 px with ordinary details and with words that have no space", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const long = unbroken("W", 200);
  await addSupplier(request, { name: "Acme Flour Mills", contactName: "Ms. Reyes", mobile: "09175550101", email: "orders@example.com" });
  await addSupplier(request, { name: WIDE_NAME, contactName: unbroken("M", 80), mobile: "09175550102", email: `${unbroken("w", 64)}@${unbroken("w", 60)}.example.com`, address: long, note: long });
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/stock/suppliers");
  await expect(page.getByRole("heading", { name: "Suppliers", level: 1 })).toBeVisible();
  for (const name of ["Acme Flour Mills", WIDE_NAME]) {
    const card = supplierRow(page, name);
    await expectInView(card.getByRole("button", { name, exact: true }), name);
    await expectInView(card.getByRole("button", { name: "Retire" }), `Retire ${name}`);
    await card.getByRole("button", { name, exact: true }).click();
    const dialog = supplierDialog(page, `Change ${name}`);
    await expectDialogFits(page, dialog, `the dialog of ${name}`);
    await dialog.getByRole("button", { name: "Cancel" }).click();
  }
  await shot(page, "suppliers-phone");
  await expectFits(page, "Suppliers");
});

/** Flour by the kg and casings by the piece, neither for sale, a Sack to buy by, and Acme to buy from. */
async function buyingBusiness(request: APIRequestContext, seed: Seed = {}) {
  await freshBusiness(request, seed);
  const flour = await addNotForSale(request, "Flour", "kg");
  const casing = await addNotForSale(request, "Casing", "pc");
  const [sack] = await addUnits(request, "Sack");
  const units = await unitIds(request);
  const acme = await addSupplier(request, { name: "Acme", contactName: "Ms. Reyes", mobile: "09175550101", email: "orders@example.com" });
  return { flour, casing, sack, acme, kg: units.kg, pc: units.pc };
}

interface PurchaseLineSeed {
  variantId: number;
  unitId: number;
  contains: number;
  quantity: number;
  cost: number;
}

/** A purchase order of these lines, taken as far as `then` says. */
async function buy(request: APIRequestContext, supplierId: number, lines: PurchaseLineSeed[], { then = [], ...more }: { branchId?: number; note?: string; expectedOn?: string; then?: ("order" | "close" | "cancel")[] } = {}): Promise<number> {
  const made = await request.post(`${API}/purchase-orders`, { headers: OWNER, data: { supplierId, lines, idempotencyKey: randomUUID(), ...more } });
  expect(made.status()).toBe(201);
  const { id, revision } = await made.json();
  for (const action of then) {
    expect((await request.post(`${API}/purchase-orders/${id}/${action}`, { headers: OWNER, data: action === "order" ? { revision } : undefined })).status()).toBe(200);
  }
  return id;
}

const stockTabs = (page: Page) => page.getByRole("navigation", { name: "Stock" });
const purchaseHeading = (page: Page, number: number) => page.getByRole("heading", { name: `Purchase order ${number}`, level: 1 });
const itemRow = (page: Page, position: number) => page.getByRole("list", { name: "Items" }).getByRole("listitem").nth(position - 1);
const purchaseRow = (page: Page, number: number) =>
  lineOf(page, new RegExp(`Purchase order ${number}(?!\\d)`)).filter({ visible: true });
const storedPurchase = async (request: APIRequestContext, id: number) => (await request.get(`${API}/purchase-orders/${id}`, { headers: OWNER })).json();

async function openNewPurchase(page: Page) {
  await page.goto("/stock/purchase-orders/new");
  await expect(page.getByRole("heading", { name: "New purchase order", level: 1 })).toBeVisible();
}

/** What the page sent to save a purchase order, oldest first. */
function purchaseSaves(page: Page) {
  const sent: { method: string; path: string; body: { idempotencyKey?: string; lines?: PurchaseLineSeed[] } }[] = [];
  page.on("request", (r) => {
    if (/\/api\/purchase-orders/.test(r.url()) && r.method() !== "GET") sent.push({ method: r.method(), path: new URL(r.url()).pathname, body: r.postDataJSON() });
  });
  return sent;
}

test("purchase orders: the owner writes a draft, finds it in the list and changes it", async ({ browser, baseURL, request }) => {
  const { flour, casing, sack, acme, kg, pc } = await buyingBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  const sent = purchaseSaves(page);
  await page.goto("/stock");
  await expect(stockTabs(page).getByRole("link")).toHaveText(["On hand", "Expiring", "Receiving", "Purchase orders"]);
  await stockTabs(page).getByRole("link", { name: "Purchase orders" }).click();
  await expect(page).toHaveURL(/\/stock\/purchase-orders$/);
  await expect(page.getByRole("heading", { name: "No purchase orders yet" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Suppliers", exact: true })).toHaveAttribute("href", "/stock/suppliers");

  await page.getByRole("link", { name: "New purchase order" }).first().click();
  await expect(page).toHaveURL(/\/stock\/purchase-orders\/new$/);
  await expect(stockTabs(page).getByRole("link", { name: "Purchase orders" })).toHaveAttribute("aria-current", "page");
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByText("Choose a supplier.")).toBeVisible();
  await expect(page.getByText("Choose an item.")).toBeVisible();
  expect(sent).toEqual([]);

  await page.getByLabel("Supplier", { exact: true }).selectOption("Acme");
  const first = itemRow(page, 1);
  await first.getByLabel("Item").selectOption("Flour");
  // It starts in the product's own unit, which contains one of itself.
  await expect(first.getByLabel("Unit").locator("option:checked")).toHaveText("kg");
  await expect(first.getByLabel(/^kg in one/)).toHaveCount(0);
  await first.getByLabel("Unit").selectOption("Sack");
  await first.getByLabel("kg in one Sack").fill("25");
  await first.getByLabel("Quantity").fill("10");
  await first.getByLabel("Cost of one Sack").fill("1,250");
  await expect(first).toContainText("10 Sack of 25 kg = 250 kg: ₱12,500.00");
  await page.getByRole("button", { name: "Add item" }).click();
  const second = itemRow(page, 2);
  // Nothing is on two lines.
  await expect(second.getByLabel("Item").getByRole("option")).toHaveText(["Choose an item", "Casing"]);
  await second.getByLabel("Item").selectOption("Casing");
  await second.getByLabel("Quantity").fill("100");
  await second.getByLabel("Cost of one pc").fill("2");
  await expect(page.getByText("Total ₱12,700.00")).toBeVisible();
  const expectedOn = new Date(Date.now() + 8 * 3600_000 + 7 * 86_400_000).toISOString().slice(0, 10);
  await page.getByLabel("Expected (optional)").fill(expectedOn);
  await page.getByLabel("Note for the supplier (optional)").fill("Deliver to the back gate");
  await shot(page, "purchase-order-new");
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page).toHaveURL(/\/stock\/purchase-orders\/1$/);
  await expect(purchaseHeading(page, 1)).toBeVisible();
  await expect(page.getByText("Purchase order 1 saved as a draft")).toBeVisible();
  const lines = [
    { variantId: flour.variantId, unitId: sack, contains: 25, quantity: 10, cost: 1250 },
    { variantId: casing.variantId, unitId: pc, contains: 1, quantity: 100, cost: 2 },
  ];
  expect(sent).toEqual([{ method: "POST", path: "/api/purchase-orders", body: { branchId: BRANCH, supplierId: acme, expectedOn, note: "Deliver to the back gate", lines, idempotencyKey: expect.any(String) } }]);

  await page.reload();
  await expect(itemRow(page, 1).getByLabel("Quantity")).toHaveValue("10");
  await expect(itemRow(page, 1).getByLabel("Cost of one Sack")).toHaveValue("1250.00");
  await itemRow(page, 2).getByRole("button", { name: "Remove Casing" }).click();
  await itemRow(page, 1).getByLabel("Unit").selectOption("kg");
  await itemRow(page, 1).getByLabel("Quantity").fill("12.5");
  await itemRow(page, 1).getByLabel("Cost of one kg").fill("52");
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page.getByText("Purchase order 1 saved", { exact: true })).toBeVisible();
  expect(sent.at(-1)).toEqual({
    method: "PUT",
    path: "/api/purchase-orders/1",
    body: { supplierId: acme, expectedOn, note: "Deliver to the back gate", lines: [{ variantId: flour.variantId, unitId: kg, contains: 1, quantity: 12.5, cost: 52 }] },
  });

  await page.getByRole("link", { name: "← Purchase orders" }).click();
  const row = purchaseRow(page, 1);
  await expect(row).toContainText("Acme");
  await expect(row).toContainText("Draft");
  await expect(row).toContainText("₱650.00");
  await shot(page, "purchase-orders");
  expect(errors).toEqual([]);
});

test("purchase orders: a line is filled in by how it was last bought of the supplier", async ({ browser, baseURL, request }) => {
  const { flour, sack, acme } = await buyingBusiness(request);
  await buy(request, acme, [{ variantId: flour.variantId, unitId: sack, contains: 25, quantity: 10, cost: 1250 }], { then: ["order"] });
  const page = await signedIn(browser, baseURL!);
  await openNewPurchase(page);
  const last = page.waitForResponse(/\/last-lines$/);
  await page.getByLabel("Supplier", { exact: true }).selectOption("Acme");
  await onScreen(page, last);
  const first = itemRow(page, 1);
  await first.getByLabel("Item").selectOption("Flour");
  await expect(first.getByLabel("Unit").locator("option:checked")).toHaveText("Sack");
  await expect(first.getByLabel("kg in one Sack")).toHaveValue("25");
  await expect(first.getByLabel("Cost of one Sack")).toHaveValue("1250.00");
});

test("purchase orders: a first press whose answer is lost is told apart from the figures typed after it", async ({ browser, baseURL, request }) => {
  await buyingBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const sent = purchaseSaves(page);
  let lost = false;
  await page.route(/\/purchase-orders$/, async (route) => {
    if (lost || route.request().method() !== "POST") return route.fallback();
    lost = true;
    await route.fetch();
    await route.abort();
  });
  await openNewPurchase(page);
  await page.getByLabel("Supplier", { exact: true }).selectOption("Acme");
  const first = itemRow(page, 1);
  await first.getByLabel("Item").selectOption("Flour");
  await first.getByLabel("Quantity").fill("10");
  await first.getByLabel("Cost of one kg").fill("50");
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText("Could not save, try again");

  await first.getByLabel("Quantity").fill("12");
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByText("An earlier press was saved as PO 1. Your later changes are not in it: check them and press Save")).toBeVisible();
  await expect(first.getByLabel("Quantity")).toHaveValue("12");
  expect(new Set(sent.map(({ body }) => body.idempotencyKey)).size).toBe(1);
  expect((await storedPurchase(request, 1)).lines[0].quantity).toBe(10);

  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page).toHaveURL(/\/stock\/purchase-orders\/1$/);
  await expect(itemRow(page, 1).getByLabel("Quantity")).toHaveValue("12");
  expect(sent.map(({ method }) => method)).toEqual(["POST", "POST", "PUT"]);
  const rows = await (await request.get(`${API}/purchase-orders`, { headers: OWNER })).json();
  expect(rows.items).toHaveLength(1);
  expect((await storedPurchase(request, 1)).lines[0].quantity).toBe(12);
});

test("purchase orders: the list is by status, which its address keeps, and has more than one page", async ({ browser, baseURL, request }) => {
  const { flour, acme, kg } = await buyingBusiness(request);
  const line = { variantId: flour.variantId, unitId: kg, contains: 1, quantity: 1, cost: 50 };
  await buy(request, acme, [line], { then: ["order"] });
  await buy(request, acme, [line], { then: ["cancel"] });
  for (let i = 0; i < 50; i += 1) await buy(request, acme, [line]);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/purchase-orders");
  await expect(purchaseRow(page, 52)).toBeVisible();
  await expect(purchaseRow(page, 1)).toHaveCount(0);
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(purchaseRow(page, 1)).toContainText("Ordered");
  await expect(purchaseRow(page, 2)).toContainText("Cancelled");

  const statuses = page.getByRole("group", { name: "Filter by status" });
  await expect(statuses.getByRole("button")).toHaveText(["All", "Draft", "Ordered", "Closed", "Cancelled"]);
  await statuses.getByRole("button", { name: "Ordered" }).click();
  await expect(page).toHaveURL(/\/stock\/purchase-orders\?status=ordered$/);
  await expect(purchaseRow(page, 1)).toBeVisible();
  await expect(purchaseRow(page, 52)).toHaveCount(0);
  await page.reload();
  await expect(statuses.getByRole("button", { name: "Ordered" })).toHaveAttribute("aria-pressed", "true");
  await expect(purchaseRow(page, 1)).toBeVisible();
  await statuses.getByRole("button", { name: "Closed" }).click();
  await expect(page.getByText("No closed purchase orders.")).toBeVisible();
  await expect(page.getByRole("heading", { name: "No purchase orders yet" })).toHaveCount(0);
});

test("purchase orders: staff see no tab and why not at each address, and an older API says it has none", async ({ browser, baseURL, request }) => {
  const { flour, acme, kg } = await buyingBusiness(request);
  await buy(request, acme, [{ variantId: flour.variantId, unitId: kg, contains: 1, quantity: 1, cost: 50 }]);
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  const page = await signedIn(browser, baseURL!);
  const asked: string[] = [];
  page.on("request", (r) => {
    if (/\/api\/(suppliers|purchase-orders)/.test(r.url())) asked.push(r.url());
  });
  for (const path of ["/stock", "/stock/expiring"]) {
    await page.goto(path);
    await expect(stockTabs(page).getByRole("link")).toHaveText(["On hand", "Expiring", "Receiving"]);
  }
  for (const path of ["", "/new", "/1"]) {
    await page.goto(`/stock/purchase-orders${path}`);
    await expect(page.getByRole("heading", { name: "Only the owner can open this page" })).toBeVisible();
  }
  expect(asked).toEqual([]);

  await request.post(`${API}/__role`, { data: { role: "owner" } });
  await page.goto("/stock/purchase-orders/99");
  await expect(page.getByRole("heading", { name: "Purchase order not found" })).toBeVisible();
  await request.post(`${API}/__legacy`);
  await page.goto("/stock/purchase-orders");
  await expect(page.getByText("Purchase orders are not available yet. Try again in a few minutes.")).toBeVisible();
});

for (const [what, wide] of [["ordinary names", false], ["names, a label and units without a space", true]] as const) {
  test(`phone: a new purchase order, a draft and the list fit 390 px with ${what}`, async ({ browser, baseURL, request }) => {
    if (wide) await wideBusiness(request);
    else await freshBusiness(request, { products: [["Tocino", "pack", 210]] });
    const [name, item, unit] = wide ? [WIDE_NAME, `${WIDE_NAME} · ${WIDE_LABEL}`, unbroken("M", 20)] : ["Acme Flour Mills", "Tocino", "Sack"];
    await addSupplier(request, { name });
    await addUnits(request, unit);
    const page = await signedIn(browser, baseURL!, PHONE);
    await openNewPurchase(page);
    await page.getByLabel("Supplier", { exact: true }).selectOption(name);
    const first = itemRow(page, 1);
    await first.getByLabel("Item").selectOption(item);
    await first.getByLabel("Unit").selectOption(unit);
    await first.getByLabel(new RegExp(`in one ${unit}`)).fill("1000");
    await first.getByLabel("Quantity").fill("9999");
    await first.getByLabel(`Cost of one ${unit}`).fill("999999.99");
    await expectFits(page, "a new purchase order");
    await expectInView(first.getByText(/= 9999000 /), "what the line comes to");
    for (const field of await first.getByRole("textbox").or(first.getByRole("combobox")).all()) await expectInView(field, "a field of the line");
    await expectInView(page.getByText(/^Total ₱9,998,999,900\.01$/), "the total");
    await shot(page, `purchase-order-new-phone-${wide}`);
    await page.getByRole("button", { name: "Save draft" }).click();
    await expect(purchaseHeading(page, 1)).toBeVisible();
    await expect(page.getByText("Purchase order 1 saved as a draft")).toBeVisible();
    await expectFits(page, "a draft");
    await page.goto("/stock/purchase-orders");
    await expectInView(purchaseRow(page, 1).getByText("₱9,998,999,900.01"), "a total of the list");
    await expectFits(page, "the list");
    await shot(page, `purchase-orders-phone-${wide}`);
  });
}

const paperOf = (page: Page, number: number) => page.getByRole("region", { name: `Purchase order ${number}`, exact: true });

/** Fails unless only the paper is printed: no tab, no way back, no button and no field. */
async function expectOnlyPaper(page: Page) {
  await expect(stockTabs(page)).toBeHidden();
  await expect(page.getByRole("link", { name: "← Purchase orders" })).toBeHidden();
  for (const control of ["button", "textbox", "combobox", "alert", "status"] as const) {
    await expect(page.getByRole("main").getByRole(control)).toHaveCount(0);
  }
}

test("purchase orders: only what is stored is ordered, then it is printed and copied as text", async ({ browser, baseURL, request }) => {
  const { flour, casing, sack, acme, pc } = await buyingBusiness(request);
  await buy(
    request,
    acme,
    [
      { variantId: flour.variantId, unitId: sack, contains: 25, quantity: 10, cost: 1250 },
      { variantId: casing.variantId, unitId: pc, contains: 1, quantity: 100, cost: 2 },
    ],
    { note: "Deliver to the back gate" },
  );
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  const sent = purchaseSaves(page);
  await page.addInitScript(() => {
    window.print = () => document.body.setAttribute("data-printed", "yes");
  });
  await page.context().grantPermissions(["clipboard-read", "clipboard-write"]);
  await page.goto("/stock/purchase-orders/1");
  const order = page.getByRole("button", { name: "Order", exact: true });
  await expect(order).toBeEnabled();
  await expect(page.getByRole("button", { name: "Print" })).toHaveCount(0);
  await itemRow(page, 1).getByLabel("Quantity").fill("12");
  await expect(order).toBeDisabled();
  await expect(page.getByText("Save your changes first")).toBeVisible();
  // The same figure typed another way is no change.
  await itemRow(page, 1).getByLabel("Quantity").fill("10.0");
  await expect(order).toBeEnabled();
  await itemRow(page, 1).getByLabel("Quantity").fill("12");
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(order).toBeEnabled();
  await expect(page.getByText("Save your changes first")).toHaveCount(0);
  await shot(page, "purchase-order-draft");
  await order.click();
  await expect(page.getByText("Purchase order 1 ordered")).toBeVisible();
  expect(sent.at(-1)).toEqual({ method: "POST", path: "/api/purchase-orders/1/order", body: { revision: 2 } });
  await expect(page.getByText("Ordered", { exact: true })).toBeVisible();
  await expect(page.getByLabel("Quantity")).toHaveCount(0);
  await expect(page.getByRole("main").getByRole("button")).toHaveText(["Cancel purchase order", "Close", "Copy as text", "Print"]);
  await shot(page, "purchase-order-ordered");

  await page.getByRole("button", { name: "Print" }).click();
  await expect(page.locator("body")).toHaveAttribute("data-printed", "yes");
  await page.getByRole("button", { name: "Copy as text" }).click();
  await expect(page.getByText("Purchase order copied")).toBeVisible();
  const copied = await page.evaluate(() => navigator.clipboard.readText());
  for (const line of ["Purchase order 1", "From: Nena's Longganisa", "To: Acme", "1. Flour: 12 Sack of 25 kg = 300 kg, at ₱1,250.00: ₱15,000.00", "2. Casing: 100 pc, at ₱2.00: ₱200.00", "Total: ₱15,200.00", "Note: Deliver to the back gate"]) {
    expect(copied.split(/\r?\n/)).toContain(line);
  }

  await page.emulateMedia({ media: "print" });
  const paper = paperOf(page, 1);
  for (const text of ["Nena's Longganisa", "Purchase order 1", "Acme", "Deliver to the back gate", "12 Sack of 25 kg = 300 kg", "100 pc", "₱1,250.00", "₱15,000.00", "₱15,200.00"]) {
    await expect(paper.getByText(text, { exact: true }).filter({ visible: true })).toBeVisible();
  }
  for (const text of ["DRAFT, not ordered", "CANCELLED"]) await expect(page.getByText(text)).toHaveCount(0);
  // How to reach the supplier is the business's own.
  for (const text of ["Ms. Reyes", "0917", "orders@example.com"]) await expect(page.getByText(text)).toHaveCount(0);
  await expectOnlyPaper(page);
  await shot(page, "purchase-order-paper");
  expect(errors).toEqual([]);
});

test("purchase orders: a draft that another window changed is shown as it is now, and is not ordered", async ({ browser, baseURL, request }) => {
  const { flour, acme, kg } = await buyingBusiness(request);
  const line = { variantId: flour.variantId, unitId: kg, contains: 1, quantity: 10, cost: 50 };
  await buy(request, acme, [line]);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/purchase-orders/1");
  await expect(itemRow(page, 1).getByLabel("Quantity")).toHaveValue("10");
  expect((await request.put(`${API}/purchase-orders/1`, { headers: OWNER, data: { supplierId: acme, lines: [{ ...line, quantity: 99 }] } })).status()).toBe(200);
  await expect(page.getByRole("button", { name: "Order", exact: true })).toBeEnabled();
  await page.getByRole("button", { name: "Order", exact: true }).click();
  const notice = page.getByRole("main").getByRole("alert");
  await expect(notice).toHaveText("This draft was changed in another window: check it before ordering");
  await expect(itemRow(page, 1).getByLabel("Quantity")).toHaveValue("99");
  expect((await storedPurchase(request, 1)).status).toBe("draft");
  await page.getByRole("button", { name: "Order", exact: true }).click();
  await expect(page.getByText("Purchase order 1 ordered")).toBeVisible();
  await expect(notice).toHaveCount(0);

  // The other window cancels it: a save says so, and what is left is the paper.
  await buy(request, acme, [line]);
  await page.goto("/stock/purchase-orders/2");
  await itemRow(page, 1).getByLabel("Quantity").fill("11");
  expect((await request.post(`${API}/purchase-orders/2/cancel`, { headers: OWNER })).status()).toBe(200);
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(notice).toHaveText("This purchase order is now cancelled: your changes were not saved");
  await expect(page.getByLabel("Quantity")).toHaveCount(0);
  await expect(page.getByText("Cancelled", { exact: true })).toBeVisible();
});

test("purchase orders: a date begun and not finished is neither saved nor ordered around", async ({ browser, baseURL, request }) => {
  const { flour, acme, kg } = await buyingBusiness(request);
  await buy(request, acme, [{ variantId: flour.variantId, unitId: kg, contains: 1, quantity: 10, cost: 50 }]);
  const page = await signedIn(browser, baseURL!);
  const sent = purchaseSaves(page);
  await page.goto("/stock/purchase-orders/1");
  await expect(page.getByRole("button", { name: "Order", exact: true })).toBeEnabled();
  await page.getByLabel("Expected (optional)").focus();
  await page.keyboard.type("02");
  for (const name of ["Order", "Save"]) {
    await page.getByRole("button", { name, exact: true }).click();
    await expect(page.getByText("Enter the whole date, or clear it.")).toBeVisible();
  }
  expect(sent).toEqual([]);
});

test("purchase orders: a draft and a cancelled one say so on paper, and a closed one is as it was ordered", async ({ browser, baseURL, request }) => {
  const { flour, acme, kg } = await buyingBusiness(request);
  const line = { variantId: flour.variantId, unitId: kg, contains: 1, quantity: 10, cost: 50 };
  await buy(request, acme, [line]);
  await buy(request, acme, [line], { then: ["order"] });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/purchase-orders/1");
  await expect(itemRow(page, 1).getByLabel("Quantity")).toHaveValue("10");
  await expect(paperOf(page, 1)).toHaveCount(0);
  await page.emulateMedia({ media: "print" });
  await expect(paperOf(page, 1).getByText("DRAFT, not ordered", { exact: true })).toBeVisible();
  await expect(paperOf(page, 1).getByText("10 kg", { exact: true }).filter({ visible: true })).toBeVisible();
  await expectOnlyPaper(page);
  await page.emulateMedia({ media: "screen" });

  const asked = page.getByRole("dialog");
  await page.getByRole("button", { name: "Cancel purchase order" }).click();
  await expect(asked.getByRole("heading")).toHaveText("Cancel purchase order 1?");
  await asked.getByRole("button", { name: "Keep it" }).click();
  await expect(asked).toBeHidden();
  await page.getByRole("button", { name: "Cancel purchase order" }).click();
  await asked.getByRole("button", { name: "Cancel purchase order" }).click();
  await expect(page.getByText("Purchase order 1 cancelled")).toBeVisible();
  await expect(page.getByRole("main").getByRole("button")).toHaveCount(0);
  await expect(paperOf(page, 1).getByText("CANCELLED", { exact: true })).toBeHidden();
  await page.emulateMedia({ media: "print" });
  await expect(paperOf(page, 1).getByText("CANCELLED", { exact: true })).toBeVisible();
  await expectOnlyPaper(page);
  await shot(page, "purchase-order-paper-cancelled");
  await page.emulateMedia({ media: "screen" });

  await page.goto("/stock/purchase-orders/2");
  await page.getByRole("button", { name: "Close", exact: true }).click();
  await expect(asked.getByRole("heading")).toHaveText("Close purchase order 2?");
  await asked.getByRole("button", { name: "Close purchase order" }).click();
  await expect(page.getByText("Purchase order 2 closed")).toBeVisible();
  await expect(page.getByRole("main").getByRole("button")).toHaveText(["Copy as text", "Print"]);
  await page.emulateMedia({ media: "print" });
  await expect(paperOf(page, 2).getByText("10 kg", { exact: true }).filter({ visible: true })).toBeVisible();
  await expect(page.getByText(/closed/i).filter({ visible: true })).toHaveCount(0);
  await expectOnlyPaper(page);
});

test("purchase orders: names, a label, a unit and a note like markup are text on every screen, on paper and as text", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const flour = await addNotForSale(request, MARKUP, "kg");
  await labelFirst(request, flour.productId, MARKUP_LABEL);
  const [unit] = await addUnits(request, "<b>Sack</b>");
  const supplier = await addSupplier(request, { name: "<b>Acme</b>" });
  await buy(request, supplier, [{ variantId: flour.variantId, unitId: unit, contains: 25, quantity: 10, cost: 1250 }], { note: MARKUP });
  const page = await signedIn(browser, baseURL!);
  const expectText = markupCheck(page);
  await page.context().grantPermissions(["clipboard-read", "clipboard-write"]);
  await page.goto("/stock/purchase-orders");
  await expect(purchaseRow(page, 1)).toContainText("<b>Acme</b>");
  await expectText();
  await page.goto("/stock/purchase-orders/1");
  await expect(itemRow(page, 1).getByLabel("Item").locator("option:checked")).toHaveText(MARKUP_ITEM);
  await expect(itemRow(page, 1)).toContainText("10 <b>Sack</b> of 25 kg = 250 kg");
  await expectText();
  await expect(page.getByRole("button", { name: "Order", exact: true })).toBeEnabled();
  await page.getByRole("button", { name: "Order", exact: true }).click();
  await expect(page.getByText("Purchase order 1 ordered")).toBeVisible();
  await page.getByRole("button", { name: "Copy as text" }).click();
  await expect(page.getByText("Purchase order copied")).toBeVisible();
  expect(await page.evaluate(() => navigator.clipboard.readText())).toContain(`1. ${MARKUP_ITEM}: 10 <b>Sack</b> of 25 kg = 250 kg, at `);
  for (const media of ["screen", "print"] as const) {
    await page.emulateMedia({ media });
    for (const text of ["<b>Acme</b>", MARKUP_ITEM, MARKUP, "10 <b>Sack</b> of 25 kg = 250 kg"]) await expect(paperOf(page, 1).getByText(text, { exact: true }).filter({ visible: true })).toBeVisible();
    await expectText();
  }
});

for (const [what, wide] of [["ordinary names", false], ["names, a label, units and a note without a space", true]] as const) {
  test(`purchase orders: a draft and an ordered one fit 390 px, and the paper fits A4, with ${what}`, async ({ browser, baseURL, request }) => {
    if (wide) await wideBusiness(request);
    else await freshBusiness(request, { products: [["Tocino", "pack", 210]] });
    const [name, product, unitName, note] = wide ? [unbroken("M", 80), WIDE_NAME, unbroken("M", 20), unbroken("W", 200)] : ["Acme Flour Mills", "Tocino", "Sack", "Deliver to the back gate"];
    const supplier = await addSupplier(request, { name });
    const [unitId] = await addUnits(request, unitName);
    const variantId = await variantOf(request, await productIdOf(request, product));
    await buy(request, supplier, [{ variantId, unitId, contains: 1000, quantity: 9999, cost: 999999.99 }], { note, expectedOn: new Date(Date.now() + 86_400_000).toISOString().slice(0, 10) });
    const page = await signedIn(browser, baseURL!, PHONE);
    await page.goto("/stock/purchase-orders/1");
    await expect(page.getByRole("button", { name: "Order", exact: true })).toBeEnabled();
    for (const button of ["Cancel purchase order", "Save", "Order"]) await expectInView(page.getByRole("button", { name: button, exact: true }), button);
    await expectFits(page, "a draft");
    await shot(page, `purchase-order-draft-phone-${wide}`);
    await page.getByRole("button", { name: "Cancel purchase order" }).click();
    await expectDialogFits(page, page.getByRole("dialog"), "the question");
    await page.getByRole("dialog").getByRole("button", { name: "Keep it" }).click();
    await page.getByRole("button", { name: "Order", exact: true }).click();
    await expect(page.getByText("Purchase order 1 ordered")).toBeVisible();
    for (const button of await page.getByRole("main").getByRole("button").all()) await expectInView(button, await button.innerText());
    for (const amount of await paperOf(page, 1).getByText("₱9,998,999,900.01").filter({ visible: true }).all()) await expectInView(amount, "an amount");
    await expectFits(page, "an ordered one");
    await shot(page, `purchase-order-phone-${wide}`);

    await page.setViewportSize({ width: PAPER, height: 900 });
    await page.emulateMedia({ media: "print" });
    await expect(paperOf(page, 1).getByRole("table")).toBeVisible();
    await expectFits(page, "the paper");
    expect(await outOfCell(paperOf(page, 1).getByRole("table")), "printed over the next column").toEqual([]);
    if (!wide) expect(await brokenWords(paperOf(page, 1)), "broken words").toEqual([]);
    await shot(page, `purchase-order-paper-${wide}`);
  });
}

// The router keeps a page that was left, hidden and with its state: coming back shows it again.
test("purchase orders: after one is saved, the next new one starts empty", async ({ browser, baseURL, request }) => {
  await buyingBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await openNewPurchase(page);
  await page.getByLabel("Supplier", { exact: true }).selectOption("Acme");
  await itemRow(page, 1).getByLabel("Item").selectOption("Flour");
  await itemRow(page, 1).getByLabel("Quantity").fill("10");
  await itemRow(page, 1).getByLabel("Cost of one kg").fill("50");
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(purchaseHeading(page, 1)).toBeVisible();
  await page.getByRole("link", { name: "← Purchase orders" }).click();
  await page.getByRole("link", { name: "New purchase order" }).click();
  await expect(page.getByRole("heading", { name: "New purchase order", level: 1 })).toBeVisible();
  await expect(page.getByLabel("Supplier", { exact: true }).filter({ visible: true })).toHaveValue("");
  await expect(page.getByLabel("Quantity").filter({ visible: true })).toHaveCount(0);
});

test("purchase orders: a draft that is come back to is as it is stored now", async ({ browser, baseURL, request }) => {
  const { flour, acme, kg } = await buyingBusiness(request);
  const line = { variantId: flour.variantId, unitId: kg, contains: 1, quantity: 10, cost: 50 };
  await buy(request, acme, [line]);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/purchase-orders");
  await purchaseRow(page, 1).getByRole("link").click();
  await expect(itemRow(page, 1).getByLabel("Quantity")).toHaveValue("10");
  await page.getByRole("link", { name: "← Purchase orders" }).click();
  await expect(purchaseRow(page, 1)).toContainText("₱500.00");
  expect((await request.put(`${API}/purchase-orders/1`, { headers: OWNER, data: { supplierId: acme, lines: [{ ...line, quantity: 99 }] } })).status()).toBe(200);
  await purchaseRow(page, 1).getByRole("link").click();
  await expect(itemRow(page, 1).getByLabel("Quantity")).toHaveValue("99");
  await expect(page.getByRole("button", { name: "Order", exact: true })).toBeEnabled();
});

test("purchase orders: a refusal is not shown again once its page was left", async ({ browser, baseURL, request }) => {
  const { flour, acme, kg } = await buyingBusiness(request);
  await buy(request, acme, [{ variantId: flour.variantId, unitId: kg, contains: 1, quantity: 10, cost: 50 }]);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/purchase-orders/1");
  await expect(page.getByRole("button", { name: "Order", exact: true })).toBeEnabled();
  expect((await request.put(`${API}/suppliers/${acme}`, { headers: OWNER, data: { name: "Acme", active: false } })).status()).toBe(200);
  await page.getByRole("button", { name: "Order", exact: true }).click();
  const notice = page.getByRole("main").getByRole("alert");
  await expect(notice).toHaveText("This supplier is retired");

  await page.getByRole("link", { name: "← Purchase orders" }).click();
  await page.getByRole("link", { name: "Suppliers" }).click();
  await supplierRow(page, "Acme").getByRole("button", { name: "Restore" }).click();
  await expect(supplierRow(page, "Acme")).toContainText("Active");
  await page.getByRole("link", { name: "← Purchase orders" }).click();
  await purchaseRow(page, 1).getByRole("link").click();
  await expect(purchaseHeading(page, 1)).toBeVisible();
  await expect(notice).toHaveCount(0);
  await page.getByRole("button", { name: "Order", exact: true }).click();
  await expect(page.getByText("Purchase order 1 ordered")).toBeVisible();
});

test("purchase orders: a save's refusal is not shown again once its page was left, and what was typed is kept", async ({ browser, baseURL, request }) => {
  const { flour, acme, kg } = await buyingBusiness(request);
  await buy(request, acme, [{ variantId: flour.variantId, unitId: kg, contains: 1, quantity: 10, cost: 50 }]);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/purchase-orders/1");
  await expect(page.getByRole("button", { name: "Order", exact: true })).toBeEnabled();
  expect((await request.put(`${API}/suppliers/${acme}`, { headers: OWNER, data: { name: "Acme", active: false } })).status()).toBe(200);
  const note = page.getByLabel("Note for the supplier (optional)");
  await note.fill("Back gate");
  await page.getByRole("button", { name: "Save", exact: true }).click();
  const supplier = page.getByLabel("Supplier", { exact: true });
  const refusal = page.getByRole("main").getByText("This supplier is retired");
  await expect(refusal).toBeVisible();
  await expect(supplier).toHaveAttribute("aria-invalid", "true");

  await page.getByRole("link", { name: "← Purchase orders" }).click();
  await page.getByRole("link", { name: "Suppliers" }).click();
  await supplierRow(page, "Acme").getByRole("button", { name: "Restore" }).click();
  await expect(supplierRow(page, "Acme")).toContainText("Active");
  await page.getByRole("link", { name: "← Purchase orders" }).click();
  await purchaseRow(page, 1).getByRole("link").click();
  await expect(purchaseHeading(page, 1)).toBeVisible();
  await expect(note).toHaveValue("Back gate");
  await expect(refusal).toHaveCount(0);
  await expect(supplier).toHaveAttribute("aria-invalid", "false");
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page.getByText("Purchase order 1 saved")).toBeVisible();
});

test("suppliers: those in use come first, from the first look at them", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const acme = await addSupplier(request, { name: "Acme" });
  for (const name of ["Zamora", "bayan"]) await addSupplier(request, { name });
  expect((await request.put(`${API}/suppliers/${acme}`, { headers: OWNER, data: { name: "Acme", active: false } })).status()).toBe(200);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/suppliers");
  await expect(page.getByRole("table").locator("tbody tr").locator("td:first-child")).toHaveText(["bayan", "Zamora", "Acme"]);
});

test("suppliers: the tabs of Stock are on the page, under Purchase orders", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/suppliers");
  await expect(page.getByRole("heading", { name: "Suppliers", level: 1 })).toBeVisible();
  const tabs = stockTabs(page).getByRole("link");
  await expect(tabs).toHaveText(["On hand", "Expiring", "Receiving", "Purchase orders"]);
  await expect(tabs.and(page.locator('[aria-current="page"]'))).toHaveText(["Purchase orders"]);
  await stockTabs(page).getByRole("link", { name: "Expiring" }).click();
  await expect(page).toHaveURL(/\/stock\/expiring$/);
});

// Receiving (plan PI14, E3): every member receives what was ordered.
const toReceive = (page: Page) => page.getByRole("list", { name: "To receive" }).getByRole("listitem");
const receivingRow = (page: Page, number: number) => toReceive(page).filter({ hasText: new RegExp(`Purchase order ${number}(?!\\d)`) });
const receiveDialog = (page: Page, number: number) => page.getByRole("dialog", { name: `Receive purchase order ${number}`, exact: true });
const arrivalLine = (dialog: Locator, name: string) => dialog.getByRole("list", { name: "Items" }).getByRole("listitem").filter({ hasText: name });
const addsOf = (dialog: Locator) => dialog.getByRole("list", { name: "What this adds to the stock" }).getByRole("listitem");
const receiptsOf = (scope: Locator) => scope.getByRole("list", { name: "Receipts" }).getByRole("listitem");
const RECEIVED_MOVED = "Received so far changed since you opened this, or an earlier save went through: check the receipts below before saving again";

async function openReceiving(page: Page, number: number): Promise<Locator> {
  await page.goto("/stock/receiving");
  await receivingRow(page, number).getByRole("button", { name: "Receive" }).click();
  const dialog = receiveDialog(page, number);
  await expect(dialog.getByRole("button", { name: "Save" })).toBeVisible();
  return dialog;
}

const receivingOf = async (request: APIRequestContext, id: number) => (await request.get(`${API}/receiving/${id}`, { headers: OWNER })).json();

/** What another phone receives of the first line of a purchase order, in the product's own unit. */
async function receiveFirst(request: APIRequestContext, id: number, baseQuantity: number, lot: { lotCode?: string; expiresOn?: string } = {}) {
  const [line] = (await receivingOf(request, id)).lines as { id: number; received: number }[];
  const data = { lines: [{ lineId: line.id, baseQuantity, expectedReceived: line.received, ...lot }], idempotencyKey: randomUUID() };
  expect((await request.post(`${API}/receiving/${id}/receipts`, { headers: OWNER, data })).status()).toBe(201);
}

/** Loses the answer to the next receipt: the API kept it, and the page does not know. */
async function loseReceipt(page: Page) {
  let lost = false;
  await page.route(/\/receiving\/\d+\/receipts$/, async (route) => {
    if (lost) return route.fallback();
    lost = true;
    await route.fetch();
    await route.abort();
  });
}

/** Ten sacks of 25 kg of flour, which is tracked, are ordered of Acme. */
async function receivingBusiness(request: APIRequestContext) {
  const bought = await buyingBusiness(request);
  const { flour, sack, acme } = bought;
  await trackStock(request, "Flour", () => 5);
  await buy(request, acme, [{ variantId: flour.variantId, unitId: sack, contains: 25, quantity: 10, cost: 1250 }], { then: ["order"] });
  return bought;
}

test("receiving: staff receive a part, then more than the rest, and the purchase order leaves the list", async ({ browser, baseURL, request }) => {
  const { flour, casing, sack, acme, pc } = await buyingBusiness(request);
  await trackStock(request, "Flour", () => 5);
  await buy(
    request,
    acme,
    [
      { variantId: flour.variantId, unitId: sack, contains: 25, quantity: 10, cost: 1250 },
      { variantId: casing.variantId, unitId: pc, contains: 1, quantity: 100, cost: 2 },
    ],
    { note: "Deliver to the back gate", then: ["order"] },
  );
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  const { refused } = watch(page);
  await page.goto("/stock");
  await expect(stockRow(page, "Flour")).toContainText("5 on hand, 0 promised, 5 available, 250 on order");
  await stockTabs(page).getByRole("link", { name: "Receiving" }).click();
  await expect(page.getByRole("heading", { name: "Receiving", level: 1 })).toBeVisible();
  await expect(receivingRow(page, 1)).toContainText("Acme");
  await expect(receivingRow(page, 1)).toContainText("Nothing came yet");

  await receivingRow(page, 1).getByRole("button", { name: "Receive" }).click();
  const dialog = receiveDialog(page, 1);
  const ofFlour = arrivalLine(dialog, "Flour");
  const ofCasing = arrivalLine(dialog, "Casing");
  await expect(ofFlour.getByLabel("Quantity")).toHaveValue("10");
  await expect(ofFlour.getByLabel("Unit").locator("option:checked")).toHaveText("Sack");
  await expect(ofFlour).toContainText("10 Sack = 250 kg");
  await expect(ofFlour).toContainText("0 of 250 kg received, 250 kg outstanding");
  await expect(ofCasing.getByLabel("Quantity in pc")).toHaveValue("100");
  await expect(addsOf(dialog)).toHaveText(["+250 kg Flour", "100 pc Casing, not added to stock: it is not tracked"]);
  await expect(receiptsOf(dialog)).toHaveCount(0);
  // Staff see nothing of what it costs, nor of what the owner told the supplier.
  await expect(page.getByText(/₱|back gate|Reyes/)).toHaveCount(0);
  await shot(page, "receiving-dialog");

  await ofFlour.getByLabel("Quantity").fill("four");
  await ofCasing.getByLabel("Quantity in pc").fill("");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(ofFlour.getByText("Enter a number with up to 3 decimals that comes to at most 9999999.999 kg.")).toBeVisible();
  await ofFlour.getByLabel("Quantity").fill("");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText("Enter how much came of at least one item.");
  await ofFlour.getByLabel("Quantity").fill("4");
  await dialog.getByLabel("Supplier's delivery receipt no. (optional)").fill("DR 118");
  await expect(addsOf(dialog)).toHaveText(["+100 kg Flour"]);
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByText("Purchase order 1: received")).toBeVisible();
  await expect(receivingRow(page, 1)).toContainText("Partly received");
  await shot(page, "receiving-list");

  await receivingRow(page, 1).getByRole("button", { name: "Receive" }).click();
  await expect(ofFlour).toContainText("100 of 250 kg received, 150 kg outstanding");
  await expect(ofFlour.getByLabel("Quantity")).toHaveValue("6");
  await expect(ofCasing.getByLabel("Quantity in pc")).toHaveValue("100");
  await expect(receiptsOf(dialog)).toHaveCount(1);
  for (const text of ["100 kg Flour", "Ramon Cruz (staff)", "DR 118"]) await expect(receiptsOf(dialog)).toContainText(text);
  await ofFlour.getByLabel("Unit").selectOption("kg");
  await expect(ofFlour.getByLabel("Quantity")).toHaveValue("150");
  await ofFlour.getByLabel("Quantity").fill("162");
  await expect(addsOf(dialog)).toHaveText(["+162 kg Flour, 12 kg more than ordered", "100 pc Casing, not added to stock: it is not tracked"]);
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByText("Purchase order 1: all of it was received")).toBeVisible();
  await expect(receivingRow(page, 1)).toHaveCount(0);
  await expect(page.getByRole("heading", { name: "Nothing is on its way" })).toBeVisible();

  await page.goto("/stock");
  await expect(stockRow(page, "Flour")).toContainText("267 on hand, 0 promised, 267 available");
  await expect(stockRow(page, "Flour")).not.toContainText("on order");
  await stockRow(page, "Flour").getByRole("link", { name: "Flour" }).click();
  await expect(historyRow(page, /Received from Acme, purchase order 1.*\+162/)).toContainText("Ramon Cruz (staff)");
  await expect(historyRow(page, /Received from Acme, purchase order 1.*\+100/)).toBeVisible();
  expect(refused).toEqual([]);
  expect(errors).toEqual([]);
});

test("receiving: what someone received meanwhile is shown, and the next press goes by it", async ({ browser, baseURL, request }) => {
  await receivingBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const dialog = await openReceiving(page, 1);
  await receiveFirst(request, 1, 100);
  await arrivalLine(dialog, "Flour").getByLabel("Quantity").fill("3");
  await dialog.getByLabel("Supplier's delivery receipt no. (optional)").fill("DR 119");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText(RECEIVED_MOVED);
  await expect(receiptsOf(dialog)).toContainText(["100 kg Flour"]);
  await expect(arrivalLine(dialog, "Flour")).toContainText("100 of 250 kg received, 150 kg outstanding");
  await expect(arrivalLine(dialog, "Flour").getByLabel("Quantity")).toHaveValue("3");
  await expect(dialog.getByLabel("Supplier's delivery receipt no. (optional)")).toHaveValue("DR 119");
  await shot(page, "receiving-changed");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  const now = await receivingOf(request, 1);
  expect(now.lines[0].received).toBe(175);
  expect(now.receipts.map(({ reference }: { reference: string }) => reference)).toEqual(["", "DR 119"]);
});

test("receiving: a rule is said in its own words, and the goods then go into a lot that is there", async ({ browser, baseURL, request }) => {
  const { flour } = await receivingBusiness(request);
  await switchLots(request, flour.productId, "start");
  for (let i = 1; i <= 50; i += 1) await receiveLot(request, flour.variantId, `L${i}`, "2027-02-20", 1);
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, LOTS_DAY, page);
  const dialog = await openReceiving(page, 1);
  const line = arrivalLine(dialog, "Flour");
  await expect(line.getByText("A lot this product already has is found by its code and date.")).toBeVisible();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(line.getByText("Give a lot code or an expiry date.")).toBeVisible();
  await line.getByLabel("Expiry date").focus();
  await page.keyboard.type("02");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(line.getByText("Enter the whole date, or clear it.")).toBeVisible();
  await line.getByLabel("Lot code").fill("L51");
  await line.getByLabel("Expiry date").fill("2027-02-20");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText("This variant already has 50 lots with stock");
  await expect(line.getByLabel("Lot code")).toHaveValue("L51");
  await expect(line.getByLabel("Expiry date")).toHaveValue("2027-02-20");
  await expect(line.getByLabel("Quantity")).toHaveValue("10");
  await expect(receiptsOf(dialog)).toHaveCount(0);
  await line.getByLabel("Lot code").fill("l7");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await page.goto(`/stock/${flour.variantId}?product=${flour.productId}`);
  await expect(lotLine(page, "L7, expires 20 Feb 2027")).toContainText("251");
  await expect(movedLine(page, /Received from Acme, purchase order 1.*\+250/)).toContainText("L7, expires 20 Feb 2027");
});

test("receiving: once it is closed or cancelled there is no form, and the list is read again", async ({ browser, baseURL, request }) => {
  const { flour, acme, sack } = await receivingBusiness(request);
  await buy(request, acme, [{ variantId: flour.variantId, unitId: sack, contains: 25, quantity: 1, cost: 1250 }], { then: ["order"] });
  const page = await signedIn(browser, baseURL!);
  await loseReceipt(page);
  const dialog = await openReceiving(page, 1);
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText("Could not save, try again");
  // It was kept, and was all of it. What is typed now is another receipt.
  await arrivalLine(dialog, "Flour").getByLabel("Quantity").fill("9");
  await dialog.getByRole("button", { name: "Save" }).click();
  const over = "Purchase order 1 is now closed: nothing more can be received. If you pressed Save before, that receipt is below";
  await expect(dialog.getByText(over)).toBeVisible();
  await expect(receiptsOf(dialog)).toHaveCount(1);
  for (const text of ["250 kg Flour", "(owner)"]) await expect(receiptsOf(dialog)).toContainText(text);
  await expect(dialog.getByRole("textbox")).toHaveCount(0);
  await expect(dialog.getByRole("button")).toHaveText(["Close"]);
  await shot(page, "receiving-closed");
  await dialog.getByRole("button", { name: "Close" }).click();
  await expect(receivingRow(page, 1)).toHaveCount(0);

  // The owner cancels the other while its dialog is open; the list behind it does not know yet.
  await receivingRow(page, 2).getByRole("button", { name: "Receive" }).click();
  const second = receiveDialog(page, 2);
  await expect(second.getByRole("button", { name: "Save" })).toBeVisible();
  expect((await request.post(`${API}/purchase-orders/2/cancel`, { headers: OWNER })).status()).toBe(200);
  await second.getByRole("button", { name: "Save" }).click();
  await expect(second.getByText("This purchase order was cancelled.")).toBeVisible();
  await expect(second.getByRole("textbox")).toHaveCount(0);
  await second.getByRole("button", { name: "Close" }).click();
  await expect(page.getByRole("heading", { name: "Nothing is on its way" })).toBeVisible();
});

test("receiving: the same press sent again after a lost answer is received once", async ({ browser, baseURL, request }) => {
  await receivingBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await loseReceipt(page);
  const dialog = await openReceiving(page, 1);
  await arrivalLine(dialog, "Flour").getByLabel("Quantity").fill("4");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByRole("alert")).toHaveText("Could not save, try again");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(receivingRow(page, 1)).toContainText("Partly received");
  const now = await receivingOf(request, 1);
  expect([now.receipts.length, now.lines[0].received]).toEqual([1, 100]);
});

test("receiving: what is expected first comes first, 50 at a time, and an older API says it has none", async ({ browser, baseURL, request }) => {
  const { flour, acme, kg } = await buyingBusiness(request);
  const line = { variantId: flour.variantId, unitId: kg, contains: 1, quantity: 1, cost: 1 };
  for (let i = 1; i <= 51; i += 1) await buy(request, acme, [line], { then: ["order"] });
  const day = new Date(Date.now() + 5 * 86_400_000).toISOString().slice(0, 10);
  await buy(request, acme, [line], { expectedOn: day, then: ["order"] });
  await buy(request, acme, [line]);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/receiving");
  await expect(toReceive(page)).toHaveCount(50);
  await expect(toReceive(page).first()).toContainText("Purchase order 52");
  await expect(toReceive(page).first()).toContainText("expected ");
  await expect(toReceive(page).nth(1)).toContainText("Purchase order 1");
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(toReceive(page)).toHaveCount(52);
  await expect(receivingRow(page, 53)).toHaveCount(0);

  await request.post(`${API}/__legacy`);
  await page.reload();
  await expect(page.getByText("Receiving is not available yet. Try again in a few minutes.")).toBeVisible();
  await expect(page.getByRole("heading", { name: "Nothing is on its way" })).toHaveCount(0);
});

test("receiving: a purchase order that cannot be read says so and has no form", async ({ browser, baseURL, request }) => {
  await receivingBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.route(/\/api\/receiving\/1$/, (route) => route.fulfill({ status: 503, json: {} }));
  await page.goto("/stock/receiving");
  await receivingRow(page, 1).getByRole("button", { name: "Receive" }).click();
  const dialog = receiveDialog(page, 1);
  await expect(dialog.getByRole("status")).toHaveText("Could not load this, try again");
  await expect(dialog.getByRole("textbox")).toHaveCount(0);
  await dialog.getByRole("button", { name: "Close" }).click();
  await expect(dialog).toBeHidden();
});

for (const [what, wide] of [["ordinary names", false], ["names, a label, a unit, a lot code and a reference without a space", true]] as const) {
  test(`phone: Receiving, its dialog and its receipts fit 390 px with ${what}`, async ({ browser, baseURL, request }) => {
    if (wide) await wideBusiness(request);
    else await freshBusiness(request, { products: [["Tocino", "pack", 210]] });
    const [name, product, item, unitName, code, reference] = wide
      ? [unbroken("M", 80), WIDE_NAME, `${WIDE_NAME} · ${WIDE_LABEL}`, unbroken("M", 20), unbroken("W", 40), unbroken("W", 40)]
      : ["Acme Flour Mills", "Tocino", "Tocino", "Sack", "A1", "DR 118"];
    const supplier = await addSupplier(request, { name });
    const [unitId] = await addUnits(request, unitName);
    const { productId, variantIds } = await trackStock(request, product, () => 0);
    await switchLots(request, productId, "start");
    await buy(request, supplier, [{ variantId: variantIds[0], unitId, contains: 1000, quantity: 9999, cost: 1 }], { expectedOn: new Date(Date.now() + 86_400_000).toISOString().slice(0, 10), then: ["order"] });
    const page = await signedIn(browser, baseURL!, PHONE);
    await page.goto("/stock/receiving");
    await expectInView(receivingRow(page, 1).getByRole("button", { name: "Receive" }), "Receive");
    for (const tab of await stockTabs(page).getByRole("link").all()) await expectInView(tab, await tab.innerText());
    await expectFits(page, "Receiving");
    await shot(page, `receiving-phone-${wide}`);
    await receivingRow(page, 1).getByRole("button", { name: "Receive" }).click();
    const dialog = receiveDialog(page, 1);
    const line = arrivalLine(dialog, item);
    await line.getByLabel("Quantity").fill("9998.999");
    await line.getByLabel("Lot code").fill(code);
    await dialog.getByLabel("Supplier's delivery receipt no. (optional)").fill(reference);
    await expectDialogFits(page, dialog, "the dialog");
    await expectInView(line.getByLabel("Unit"), "the unit");
    await expectInView(addsOf(dialog), "what it adds");
    await shot(page, `receiving-dialog-phone-${wide}`);
    await dialog.getByRole("button", { name: "Save" }).click();
    await expect(dialog).toBeHidden();
    await expect(receivingRow(page, 1)).toContainText("Partly received");
    await receivingRow(page, 1).getByRole("button", { name: "Receive" }).click();
    await expect(receiptsOf(dialog)).toContainText(code);
    await expectDialogFits(page, dialog, "the dialog with a receipt");
    await expectInView(receiptsOf(dialog), "the receipt");
    await shot(page, `receiving-receipt-phone-${wide}`);
  });
}

test("receiving: names, a label, a unit, a lot code and a reference like markup are text", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const flour = await addNotForSale(request, MARKUP, "kg");
  await labelFirst(request, flour.productId, MARKUP_LABEL);
  await trackStock(request, MARKUP, () => 0);
  await switchLots(request, flour.productId, "start");
  const [unit] = await addUnits(request, "<b>Sack</b>");
  const supplier = await addSupplier(request, { name: "<b>Acme</b>" });
  await buy(request, supplier, [{ variantId: flour.variantId, unitId: unit, contains: 25, quantity: 10, cost: 1250 }], { then: ["order"] });
  const page = await signedIn(browser, baseURL!);
  const expectText = markupCheck(page);
  const dialog = await openReceiving(page, 1);
  await expect(receivingRow(page, 1)).toContainText("<b>Acme</b>");
  await expect(addsOf(dialog)).toHaveText([`+250 kg ${MARKUP_ITEM}`]);
  await expect(arrivalLine(dialog, MARKUP_ITEM)).toContainText("10 <b>Sack</b> = 250 kg");
  await dialog.getByLabel("Quantity").fill("4");
  await dialog.getByLabel("Lot code").fill("<b>A1</b>");
  await dialog.getByLabel("Supplier's delivery receipt no. (optional)").fill("<b>DR</b>");
  await expectText();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await receivingRow(page, 1).getByRole("button", { name: "Receive" }).click();
  for (const text of [`100 kg ${MARKUP_ITEM}: <b>A1</b>, no expiry date`, "<b>DR</b>"]) await expect(receiptsOf(dialog)).toContainText(text);
  await expectText();
  await page.goto(`/stock/${flour.variantId}?product=${flour.productId}`);
  await expect(movedLine(page, /Received from/)).toContainText("Received from <b>Acme</b>, purchase order 1");
  await expectText();
});

// What came, on the owner's page of a purchase order (plan PI14, E3).
const cameOf = (page: Page) => page.getByRole("region", { name: "What came" });

test("purchase orders: the owner reads what came and who closed it, and none of it is on the paper", async ({ browser, baseURL, request }) => {
  const { flour } = await receivingBusiness(request);
  await switchLots(request, flour.productId, "start");
  await pinDay(request, LOTS_DAY);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/purchase-orders/1");
  await expect(cameOf(page).getByText("0 of 250 kg received, 250 kg outstanding")).toBeVisible();
  await expect(receiptsOf(cameOf(page))).toHaveCount(0);
  await expect(page.getByText(/^Closed by/)).toHaveCount(0);

  await receiveFirst(request, 1, 100, { lotCode: "A1", expiresOn: "2027-02-20" });
  await page.reload();
  await expect(cameOf(page).getByText("100 of 250 kg received, 150 kg outstanding")).toBeVisible();
  await expect(receiptsOf(cameOf(page))).toContainText(["100 kg Flour: A1, expires 20 Feb 2027"]);
  // It can no longer be cancelled, and the API's own words say what to do.
  await page.getByRole("button", { name: "Cancel purchase order" }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Cancel purchase order" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText("Goods were received: close it instead");

  await request.post(`${API}/__role`, { data: { role: "staff" } });
  await receiveFirst(request, 1, 162, { lotCode: "A2" });
  await request.post(`${API}/__role`, { data: { role: "owner" } });
  await page.reload();
  await expect(cameOf(page).getByText("262 of 250 kg received, 12 kg more than ordered")).toBeVisible();
  await expect(cameOf(page).getByText("Closed by Ramon Cruz (staff)")).toBeVisible();
  await expect(receiptsOf(cameOf(page))).toHaveCount(2);
  await expect(receiptsOf(cameOf(page)).last()).toContainText("Ramon Cruz (staff)");
  await shot(page, "purchase-order-received");

  await page.emulateMedia({ media: "print" });
  await expect(paperOf(page, 1).getByText("10 Sack of 25 kg = 250 kg", { exact: true }).filter({ visible: true })).toBeVisible();
  await expect(page.locator("main").getByText(/received|outstanding|receipt|closed|what came|Ramon|A1/i).filter({ visible: true })).toHaveCount(0);
  await expectOnlyPaper(page);
  await shot(page, "purchase-order-received-paper");
});

test("purchase orders: closed short, it says what did not come; a draft and a cancelled one say nothing of it", async ({ browser, baseURL, request }) => {
  const { flour, acme, kg } = await receivingBusiness(request);
  await receiveFirst(request, 1, 100);
  const line = { variantId: flour.variantId, unitId: kg, contains: 1, quantity: 10, cost: 50 };
  await buy(request, acme, [line]);
  await buy(request, acme, [line], { then: ["order", "cancel"] });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock/purchase-orders/1");
  await page.getByRole("button", { name: "Close", exact: true }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Close purchase order" }).click();
  await expect(cameOf(page).getByText("Closed by E2E (owner)")).toBeVisible();
  await expect(cameOf(page).getByText("100 of 250 kg received, 150 kg outstanding")).toBeVisible();
  for (const [id, shown] of [[2, "Total ₱500.00"], [3, "Cancelled"]] as const) {
    await page.goto(`/stock/purchase-orders/${id}`);
    await expect(page.getByText(shown, { exact: true }).filter({ visible: true }).first()).toBeVisible();
    await expect(cameOf(page)).toHaveCount(0);
  }
});

test("purchase orders: an API from before receiving shows an ordered one without what came", async ({ browser, baseURL, request }) => {
  await receivingBusiness(request);
  await receiveFirst(request, 1, 100);
  const page = await signedIn(browser, baseURL!);
  await page.route(/\/api\/purchase-orders\/1$/, async (route) => {
    const order = await (await route.fetch()).json();
    for (const name of ["progress", "receipts", "closedByName", "closedByRole"]) delete order[name];
    for (const line of order.lines) for (const name of ["received", "outstanding"]) delete line[name];
    await route.fulfill({ json: order });
  });
  await page.goto("/stock/purchase-orders/1");
  await expect(paperOf(page, 1).getByText("10 Sack of 25 kg = 250 kg", { exact: true }).filter({ visible: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "Print" })).toBeVisible();
  await expect(cameOf(page)).toHaveCount(0);
});

for (const [what, wide] of [["ordinary names", false], ["names, a label, a unit and a lot code without a space", true]] as const) {
  test(`phone: what came of a purchase order fits 390 px with ${what}`, async ({ browser, baseURL, request }) => {
    if (wide) await wideBusiness(request);
    else await freshBusiness(request, { products: [["Tocino", "pack", 210]] });
    const supplier = await addSupplier(request, { name: "Acme" });
    const [unitId] = await addUnits(request, "Sack");
    const { productId, variantIds } = await trackStock(request, wide ? WIDE_NAME : "Tocino", () => 0);
    await switchLots(request, productId, "start");
    await buy(request, supplier, [{ variantId: variantIds[0], unitId, contains: 1000, quantity: 9999, cost: 1 }], { then: ["order"] });
    await receiveFirst(request, 1, 9998999, { lotCode: wide ? unbroken("W", 40) : "A1" });
    const page = await signedIn(browser, baseURL!, PHONE);
    await page.goto("/stock/purchase-orders/1");
    await expectInView(receiptsOf(cameOf(page)), "the receipt");
    await expectInView(cameOf(page).getByText(/^9998999 of 9999000 /), "how much came");
    await expectFits(page, "what came");
    await shot(page, `purchase-order-received-phone-${wide}`);
  });
}

// Branches (plan PI15 B, B-E1). The fake keeps a calendar, a stock and the resellers of each, as the API does.
const WEEK = [1, 2, 3, 4, 5];
/** The Saturday after the day the tests of lots read as today, a Sunday. */
const SATURDAY = "2027-02-20";

/** Adds a branch that delivers on these days up to a cut-off of 10:00, beside the first one's Monday to Friday and 16:00. */
async function openBranch(request: APIRequestContext, name = "Cebu", deliveryDays = [6, 7]): Promise<number> {
  expect((await request.put(`${API}/settings`, { headers: OWNER, data: { name: "Nena's Longganisa", cutoff: "16:00", deliveryDays: WEEK } })).status()).toBe(200);
  const added = await request.post(`${API}/branches`, { headers: OWNER, data: { name } });
  expect(added.status()).toBe(201);
  const { id } = await added.json();
  expect((await request.put(`${API}/branches/${id}`, { headers: OWNER, data: { name, cutoff: "10:00", deliveryDays } })).status()).toBe(200);
  return id;
}

/** Tocino, 12 kg at Main and 4 kg at Cebu, of 2 kg of Pork for each 10, 1 kg of it at Main and 9 kg at Cebu; and Aling Rosa, who is at Main. */
async function twoBranches(request: APIRequestContext) {
  const [link] = await freshBusiness(request, STAFF_SEED);
  const cebu = await openBranch(request);
  const pork = await addNotForSale(request, "Pork", "kg");
  const { productId, variantIds } = await trackStock(request, "Tocino", (index) => [12, 4][index]);
  await trackStock(request, "Pork", (index) => [1, 9][index]);
  await saveRecipe(request, productId, variantIds[0], 10, [[pork.variantId, 2]]);
  return { link, cebu, productId, variantId: variantIds[0], pork: pork.variantId };
}

const branchSelect = (scope: Page | Locator) => scope.getByLabel("Branch", { exact: true });
const branchCard = (page: Page, name: string) => page.getByRole("list", { name: "Branches" }).getByRole("listitem").filter({ hasText: name });
/** The row of a product at a branch on Stock. */
const levelRow = (page: Page, name: string, branch: string) => stockRow(page, name).filter({ has: page.getByRole("cell", { name: branch, exact: true }) });

test("branches: with one, no page says the word but the button that adds another", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const { small, tocino } = await dayToMake(request, page);
  await recordRun(request, small, 5);
  const supplier = await addSupplier(request, { name: "Acme" });
  const { pc } = await unitIds(request);
  const casing = (await (await request.get(`${API}/products`, { headers: OWNER })).json()).items.find((p: { name: string }) => p.name === "Casing").variants[0].id;
  await buy(request, supplier, [{ variantId: casing, unitId: pc, contains: 1, quantity: 10, cost: 1 }], { then: ["order"] });
  const lots = (await (await request.get(`${API}/lots/expiring`, { headers: OWNER })).json()).items as { id: number }[];
  for (const [path, heading] of [
    ["/orders", "Orders"],
    [`/orders/${await orderIdOf(request, 1)}`, "Order #1"],
    ["/reports", "Reports"],
    ["/production-run", "Production run"],
    ["/production-run?made=1", "5 pack Tocino · 250 g"],
    ["/products", "Products"],
    [`/products/${tocino}/recipe`, "Recipe of Tocino"],
    ["/resellers", "Resellers"],
    ["/import", "Import"],
    ["/stock", "Stock"],
    [`/stock/${small}?product=${tocino}`, "Tocino · 250 g"],
    ["/stock/expiring", "Expiring"],
    [`/stock/lots/${lots[0].id}`, /^OLD, expires/],
    ["/stock/receiving", "Receiving"],
    ["/stock/purchase-orders", "Purchase orders"],
    ["/stock/purchase-orders/1", "Purchase order 1"],
    ["/stock/purchase-orders/new", "New purchase order"],
    ["/notifications", "Notifications"],
    ["/audit-log", "Audit log"],
    ["/settings", "Settings"],
  ] as const) {
    await page.goto(path);
    await expect(page.getByRole("heading", { name: heading, level: 1 })).toBeVisible();
    await expect(page.getByText("Loading")).toHaveCount(0);
    const said = (await page.getByRole("main").innerText()).split("\n").filter((line) => /branch/i.test(line));
    expect(said, path).toEqual(path === "/settings" ? ["Add a branch"] : []);
  }
  // Nothing can be moved from one place to another, so there is no such tab.
  await page.goto("/stock");
  await expect(stockTabs(page).getByRole("link")).toHaveText(["On hand", "Expiring", "Receiving", "Purchase orders"]);
  await page.goto("/stock/transfers");
  await expect(page.getByText("There is only one place that keeps stock, so nothing can be moved.")).toBeVisible();
  // Nor does a dialog that has a select of them once there are two.
  await page.goto("/resellers");
  await page.getByRole("button", { name: "Add reseller" }).first().click();
  await expect(page.getByRole("dialog").getByLabel("Name")).toBeVisible();
  await expect(page.getByRole("dialog").getByText(/branch/i)).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Move to another branch" })).toHaveCount(0);
});

test("branches: the owner adds one, each keeps its own cut-off, and a new name of the business leaves them", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const expectText = markupCheck(page);
  await page.goto("/settings");
  await expect(page.getByLabel("Cut-off time")).toBeVisible();
  await page.getByRole("button", { name: "Add a branch" }).click();
  const adding = page.getByRole("dialog", { name: "Add a branch" });
  await adding.getByRole("button", { name: "Add", exact: true }).click();
  await expect(adding.getByText("Enter a name.")).toBeVisible();
  await adding.getByLabel("Branch name").fill("main");
  await adding.getByRole("button", { name: "Add", exact: true }).click();
  await expect(adding.getByText("An open branch already has this name")).toBeVisible();
  await adding.getByLabel("Branch name").fill("<b>Cebu</b>");
  await adding.getByRole("button", { name: "Add", exact: true }).click();
  await expect(adding).toBeHidden();
  await expect(branchCard(page, "<b>Cebu</b>")).toContainText("Cut-off 4:00 PM");
  await expectText();

  // The business form keeps its name alone, and each card has the rest.
  await expect(page.getByLabel("Cut-off time")).toHaveCount(0);
  await page.getByRole("button", { name: "Change Main" }).click();
  const main = page.getByRole("dialog", { name: "Change Main" });
  await main.getByLabel("Cut-off time").fill("14:00");
  await main.getByRole("button", { name: "Save" }).click();
  await expect(main).toBeHidden();
  await expect(branchCard(page, "Main")).toContainText("Cut-off 2:00 PM");
  await page.getByLabel("Business name").fill("Nena's Kitchen");
  await page.getByRole("button", { name: "Save", exact: true }).first().click();
  await expect(page.getByText("Saved", { exact: true })).toBeVisible();
  await page.reload();
  await expect(page.getByLabel("Business name")).toHaveValue("Nena's Kitchen");
  await expect(branchCard(page, "Main")).toContainText("Cut-off 2:00 PM");
  await expect(branchCard(page, "<b>Cebu</b>")).toContainText("Cut-off 4:00 PM");
  await shot(page, "branches-settings");
});

test("branches: each has cut-offs by day of its own", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const cebu = await openBranch(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/settings");
  const calendar = page.getByRole("region", { name: "Delivery calendar" });
  await branchSelect(calendar).selectOption("Cebu");
  await calendar.getByLabel("Sat", { exact: true }).fill("08:00");
  await calendar.getByRole("button", { name: "Save cut-offs" }).click();
  await expect.poll(async () => (await (await request.get(`${API}/settings/delivery-calendar?branchId=${cebu}`, { headers: OWNER })).json()).cutoffs).toEqual([{ day: 6, cutoff: "08:00:00" }]);
  expect((await (await request.get(`${API}/settings/delivery-calendar`, { headers: OWNER })).json()).cutoffs).toEqual([]);
});

/** The page cannot read the branches: it opens, and names none to choose from. */
const branchesUnread = (page: Page) => page.route(/\/api\/branches$/, (route) => route.fulfill({ status: 503, json: {} }));

test("branches: a new reseller is refused for want of one while the page could not read them, and says so", async ({ browser, baseURL, request }) => {
  const { cebu } = await twoBranches(request);
  const page = await signedIn(browser, baseURL!);
  await page.clock.install();
  await branchesUnread(page);
  await page.goto("/resellers");
  await page.getByRole("button", { name: "Add reseller" }).first().click();
  const add = page.getByRole("dialog", { name: "Add reseller" });
  await add.getByLabel("Name").fill("Mila");
  await add.getByLabel("Mobile number").fill("0917 123 4570");
  await expect(branchSelect(add)).toHaveCount(0);
  await expect(add.getByText(/branch/i)).toHaveCount(0);
  await add.getByRole("button", { name: "Add", exact: true }).click();
  await expect(add.getByText("Choose a branch", { exact: true })).toBeVisible();
  await expect(branchSelect(add)).toHaveCount(0);

  // The next poll reads them, and what was typed is still there.
  await page.unroute(/\/api\/branches$/);
  await page.clock.runFor(31_000);
  await branchSelect(add).selectOption("Cebu");
  await add.getByRole("button", { name: "Add", exact: true }).click();
  await expect(page.getByRole("dialog", { name: "Send this link to Mila" })).toBeVisible();
  const { items } = await (await request.get(`${API}/resellers`, { headers: OWNER })).json();
  expect(items.find((reseller: { name: string }) => reseller.name === "Mila")).toMatchObject({ branchId: cebu });
});

test("branches: a new purchase order is refused for want of one while the page could not read them, and says so", async ({ browser, baseURL, request }) => {
  await buyingBusiness(request);
  await openBranch(request);
  const page = await signedIn(browser, baseURL!);
  await branchesUnread(page);
  await openNewPurchase(page);
  await page.getByLabel("Supplier", { exact: true }).selectOption("Acme");
  await itemRow(page, 1).getByLabel("Item").selectOption("Flour");
  await itemRow(page, 1).getByLabel("Quantity").fill("10");
  await itemRow(page, 1).getByLabel(/^Cost of one/).fill("50");
  await expect(page.getByRole("main").getByText(/branch/i)).toHaveCount(0);
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByRole("main").getByText("Choose a branch", { exact: true })).toBeVisible();
  await expect(branchSelect(page)).toHaveCount(0);
});

test("branches: the owner moves a reseller, who then has the days of the other branch", async ({ browser, baseURL, request }) => {
  const { cebu } = await twoBranches(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  const rosa = page.getByRole("row", { name: /Aling Rosa/ });
  await expect(rosa.getByText("Main", { exact: true })).toBeVisible();
  await rosa.getByRole("button", { name: "Move to another branch" }).click();
  const moving = page.getByRole("dialog", { name: "Move Aling Rosa to another branch" });
  await moving.getByRole("button", { name: "Move" }).click();
  await expect(moving.getByText("Choose a branch.")).toBeVisible();
  expect(await optionsOf(branchSelect(moving))).toEqual(["Cebu", "Choose a branch"]);
  await branchSelect(moving).selectOption("Cebu");
  await moving.getByRole("button", { name: "Move" }).click();
  await expect(moving).toBeHidden();
  await expect(page.getByText("Aling Rosa is now at Cebu")).toBeVisible();
  await expect(rosa.getByText("Cebu", { exact: true })).toBeVisible();

  await rosa.getByRole("button", { name: "Delivery days" }).click();
  const days = page.getByRole("dialog", { name: "Delivery days for Aling Rosa" });
  await expect(days.getByRole("checkbox")).toHaveCount(2);
  await days.getByLabel("Sat").check();
  await days.getByRole("button", { name: "Save" }).click();
  await expect(rosa.getByText("Delivered Sat")).toBeVisible();
  await shot(page, "branches-resellers");
  const [stored] = (await (await request.get(`${API}/resellers`, { headers: OWNER })).json()).items;
  expect(stored).toMatchObject({ name: "Aling Rosa", branchId: cebu, deliveryDays: [6] });
});

test("branches: the production day has the stock of the branch that is chosen, and what is made is made there", async ({ browser, baseURL, request }) => {
  const { link, cebu, variantId, pork } = await twoBranches(request);
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, LOTS_DAY, page);
  const { items } = await (await request.get(`${API}/resellers`, { headers: OWNER })).json();
  expect((await request.put(`${API}/resellers/${items[0].id}/branch`, { headers: OWNER, data: { branchId: cebu } })).status()).toBe(200);
  await confirmOrder(request, await placeOrder(request, link, [["Tocino", 10]]));

  // Every open branch's days are stepped through until one is chosen: Main delivers on no Saturday.
  await page.goto("/production-run?date=2027-02-19");
  await page.getByRole("button", { name: "Next delivery day" }).click();
  await expect(page).toHaveURL(new RegExp(`date=${SATURDAY}`));
  const asks = page.getByText("Choose a branch to see what is on hand and what is short.");
  await expect(dayRow(page, "Tocino")).toBeVisible();
  await expect(asks).toBeVisible();
  await expect(dayRow(page, "Tocino")).not.toContainText("on hand");
  await expect(neededRow(page, "Pork")).toContainText(/needs 2 kg$/);

  await branchSelect(page).selectOption("Cebu");
  await expect(dayRow(page, "Tocino")).toContainText("4 on hand");
  await expect(neededRow(page, "Pork")).toContainText("needs 2 kg, 9 on hand");
  await expect(asks).toHaveCount(0);

  await madeButton(page, "Tocino").click();
  const dialog = madeDialog(page, "Tocino");
  await expect(branchSelect(dialog).locator("option:checked")).toHaveText("Cebu");
  await expect(dialog.getByLabel("Made in kg")).toHaveValue("10");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(madeList(page).getByRole("link", { name: "10 kg Tocino at Cebu" })).toBeVisible();
  await expect(dayRow(page, "Tocino")).toContainText("14 on hand");
  for (const [id, onHand] of [[variantId, [12, 14]], [pork, [1, 7]]] as const) {
    const { items: levels } = await (await request.get(`${API}/stock`, { headers: OWNER })).json();
    expect((levels as { id: number; onHand: number }[]).filter((level) => level.id === id).map((level) => level.onHand)).toEqual(onHand);
  }
  await shot(page, "branches-production");

  await page.emulateMedia({ media: "print" });
  await expect(page.getByText("Nena's Longganisa · Cebu · Production run · Sat, 20 Feb 2027")).toBeVisible();
  await expect(branchSelect(page)).toBeHidden();
  await page.emulateMedia({ media: "screen" });
  await madeList(page).getByRole("link", { name: "10 kg Tocino at Cebu" }).click();
  await expect(runTitle(page, "10 kg Tocino at Cebu")).toBeVisible();

  // The other branch made nothing of it.
  await page.goto(`/production-run?date=${SATURDAY}&branch=1`);
  await expect(page.getByRole("heading", { name: /^Nothing to make/ })).toBeVisible();
  await expect(madeList(page).getByText("Nothing was recorded yet.")).toBeVisible();
});

test("branches: Orders is of the one that is chosen, each order says where it is, and the day counts that one's alone", async ({ browser, baseURL, request }) => {
  const { link: rosa, cebu } = await twoBranches(request);
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, LOTS_DAY, page);
  const added = await request.post(`${API}/resellers`, { headers: OWNER, data: { name: "Mang Ben", mobile: "0918 765 4321", branchId: cebu } });
  expect(added.status()).toBe(201);
  const ben = (await added.json()).orderLink as string;
  // The next day of Main is Monday and that of Cebu is Saturday; each has one order for it, and Main one not confirmed.
  const atMain = await placeOrder(request, rosa, [["Tocino", 2]]);
  await placeOrder(request, rosa, [["Tocino", 1]]);
  const atCebu = await placeOrder(request, ben, [["Tocino", 1]]);
  await confirmOrder(request, atMain);
  await confirmOrder(request, atCebu);
  const orderRow = (name: string) => page.getByRole("table").getByRole("row").filter({ hasText: name });
  const MONDAY = "2027-02-15";

  await page.goto(`/orders?date=${MONDAY}`);
  await expect(orderRow("Aling Rosa").first().getByRole("cell", { name: "Main", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "All 2" })).toBeVisible();
  await branchSelect(page).selectOption("Cebu");
  await expect(page).toHaveURL(new RegExp(`branch=${cebu}`));
  await expect(page.getByRole("heading", { name: "No orders for Mon, 15 Feb" })).toBeVisible();
  await expect(page.getByText("Orders placed before 10:00 AM today will show here.")).toBeVisible();
  // Cebu delivers on weekends, so the arrow goes to its Saturday.
  await page.getByRole("button", { name: "Next delivery day" }).click();
  await expect(page).toHaveURL(new RegExp(`date=${SATURDAY}`));
  await expect(orderRow("Mang Ben").getByRole("cell", { name: "Cebu", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "All 1" })).toBeVisible();
  await shot(page, "branches-orders");

  // With no day in the address it opens on the first that has an open order of the branch.
  await page.goto(`/orders?branch=${cebu}`);
  await expect(orderRow("Mang Ben")).toHaveCount(1);
  await orderRow("Mang Ben").getByRole("link", { name: "#3" }).click();
  await expect(page.getByRole("heading", { name: "Order #3", level: 1 })).toBeVisible();
  await expect(page.getByRole("complementary").filter({ visible: true })).toContainText(/Branch\s*Cebu/);

  await page.goto(`/production-run?date=${MONDAY}&branch=1`);
  await expect(page.getByText("1 confirmed order · ₱640.00")).toBeVisible();
  await page.getByRole("link", { name: "1 order is not yet confirmed and is not included." }).click();
  await expect(page).toHaveURL(new RegExp(`/orders\\?date=${MONDAY}&status=placed&branch=1$`));
  await expect(orderRow("Aling Rosa")).toHaveCount(1);
});

test("branches: Reports saves the files of the one that is chosen", async ({ browser, baseURL, request }) => {
  const { link, cebu } = await twoBranches(request);
  await pinDay(request, LOTS_DAY);
  const orderId = await placeOrder(request, link, [["Tocino", 2]]);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/reports");
  await typePeriod(page, "2027-02-01", "2027-02-28");
  const lines = async (label: string) => {
    const saved = page.waitForEvent("download");
    await page.getByRole("button", { name: label, exact: true }).click();
    return (await readFile((await (await saved).path())!)).toString("utf8").trim().split("\r\n");
  };
  const [header, line] = await lines("Orders");
  expect(header).toMatch(/,"Variant","Branch"$/);
  expect(line).toMatch(/,"Main"$/);
  await branchSelect(page).selectOption("Cebu");
  await expect(page).toHaveURL(new RegExp(`branch=${cebu}$`));
  // The dates that were typed stay.
  await expect(page.getByLabel("From")).toHaveValue("2027-02-01");
  for (const label of ["Orders", "Sales by reseller", "Sales by product", "Sales by delivery date"]) expect(await lines(label), label).toHaveLength(1);
  await branchSelect(page).selectOption("Main");
  await expect(page).toHaveURL(/branch=1$/);
  expect(await lines("Sales by product")).toHaveLength(2);
});

test("branches: Stock has a row for each, and what is done to one leaves the other", async ({ browser, baseURL, request }) => {
  const { cebu } = await twoBranches(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/stock");
  await expect(stockRow(page, "Tocino")).toHaveCount(2);
  await expect(levelRow(page, "Tocino", "Main")).toContainText("12 on hand");
  await levelRow(page, "Tocino", "Cebu").getByRole("button", { name: "Received or removed" }).click();
  const adjust = page.getByRole("dialog", { name: "Received or removed: Tocino at Cebu" });
  await expect(adjust.getByText("4 on hand, 0 promised, 4 available")).toBeVisible();
  await adjust.getByLabel("Reason").selectOption("Received");
  await adjust.getByLabel("Quantity in kg").fill("3");
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(adjust).toBeHidden();
  await expect(levelRow(page, "Tocino", "Cebu")).toContainText("7 on hand");
  await expect(levelRow(page, "Tocino", "Main")).toContainText("12 on hand");
  await shot(page, "branches-stock");

  await levelRow(page, "Tocino", "Cebu").getByRole("link", { name: "Tocino" }).click();
  await expect(page).toHaveURL(new RegExp(`&branch=${cebu}$`));
  await expect(page.getByRole("heading", { name: "Tocino at Cebu", level: 1 })).toBeVisible();
  await expect(visibleText(page, "7 on hand, 0 promised, 7 available")).toBeVisible();
  await expect(historyRow(page, /^Received \+3 7 /)).toBeVisible();
  await expect(historyRow(page, /^First count/)).toHaveCount(1);
  await expect(historyRow(page, /^First count \+4 4 /)).toBeVisible();
  await page.getByRole("button", { name: "Count", exact: true }).click();
  const count = page.getByRole("dialog", { name: "Count Tocino at Cebu" });
  await count.getByLabel("Counted in kg").fill("6");
  await count.getByRole("button", { name: "Save" }).click();
  await expect(visibleText(page, "6 on hand, 0 promised, 6 available")).toBeVisible();

  await page.goto("/stock");
  await branchSelect(page).selectOption("Main");
  await expect(stockRow(page, "Tocino")).toHaveCount(1);
  await expect(levelRow(page, "Tocino", "Main")).toContainText("12 on hand");
});

/** The dialog that moves stock, opened from the list of what was moved. */
async function openMove(page: Page): Promise<Locator> {
  await page.goto("/stock/transfers");
  await page.getByRole("button", { name: "Move stock" }).click();
  return page.getByRole("dialog", { name: "Move stock" });
}
const movedList = (page: Page) => page.getByRole("list", { name: "What was moved" }).getByRole("listitem");
const moveRow = (dialog: Locator, position: number) => dialog.getByRole("list", { name: "Items" }).getByRole("listitem").nth(position - 1);

test("branches: the owner moves stock from one to the other, and the history of both says so", async ({ browser, baseURL, request }) => {
  const { cebu, productId, variantId } = await twoBranches(request);
  const page = await signedIn(browser, baseURL!);
  const expectText = markupCheck(page);
  await page.goto("/stock");
  await stockTabs(page).getByRole("link", { name: "Transfers" }).click();
  await expect(page.getByRole("heading", { name: "Transfers", level: 1 })).toBeVisible();
  await expect(page.getByText("Nothing was moved yet.")).toBeVisible();
  const dialog = await openMove(page);
  await dialog.getByRole("button", { name: "Move", exact: true }).click();
  await expect(dialog.getByText("Choose a branch.")).toHaveCount(2);
  await dialog.getByLabel("From").selectOption("Main");
  // There is one other branch, so that is where it goes.
  await expect(dialog.getByLabel("To", { exact: true }).locator("option:checked")).toHaveText("Cebu");
  await moveRow(dialog, 1).getByLabel("Item").selectOption("Tocino (12 kg)");
  await moveRow(dialog, 1).getByLabel("Quantity in kg").fill("20");
  await dialog.getByLabel("Note (optional)").fill(MARKUP);
  await dialog.getByRole("button", { name: "Move", exact: true }).click();
  await expect(moveRow(dialog, 1).getByText("Only 12 on hand: count the stock instead")).toBeVisible();
  await moveRow(dialog, 1).getByLabel("Quantity in kg").fill("5");
  await dialog.getByRole("button", { name: "Add item" }).click();
  await moveRow(dialog, 2).getByLabel("Item").selectOption("Pork (1 kg)");
  await moveRow(dialog, 2).getByLabel("Quantity in kg").fill("0.5");
  await shot(page, "branches-transfer-dialog");
  await dialog.getByRole("button", { name: "Move", exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByText("Stock moved to Cebu")).toBeVisible();
  await expect(movedList(page)).toHaveCount(1);
  for (const said of ["From Main to Cebu", "5 kg Tocino", "0.5 kg Pork", MARKUP, "E2E (owner)"]) await expect(movedList(page)).toContainText(said);
  await expectText();
  await shot(page, "branches-transfers");

  await page.goto(`/stock/${variantId}?product=${productId}&branch=1`);
  await expect(historyRow(page, /^Moved to Cebu -5 7 /)).toBeVisible();
  await page.goto(`/stock/${variantId}?product=${productId}&branch=${cebu}`);
  await expect(historyRow(page, /^Moved from Main \+5 9 /)).toBeVisible();
});

test("branches: a transfer whose answer was lost is made once, and what was typed since is not", async ({ browser, baseURL, request }) => {
  await twoBranches(request);
  const page = await signedIn(browser, baseURL!);
  let lost = false;
  await page.route(/\/stock\/transfers$/, async (route) => {
    if (lost || route.request().method() !== "POST") return route.fallback();
    lost = true;
    await route.fetch();
    await route.abort();
  });
  const dialog = await openMove(page);
  await dialog.getByLabel("From").selectOption("Main");
  await moveRow(dialog, 1).getByLabel("Item").selectOption("Tocino (12 kg)");
  await moveRow(dialog, 1).getByLabel("Quantity in kg").fill("5");
  await dialog.getByRole("button", { name: "Move", exact: true }).click();
  await expect(dialog.getByText("Could not save, try again")).toBeVisible();
  await moveRow(dialog, 1).getByLabel("Quantity in kg").fill("6");
  await dialog.getByRole("button", { name: "Move", exact: true }).click();
  await expect(dialog.getByText(/An earlier save may have gone through: close this and check the transfers before saving again\.$/)).toBeVisible();
  await moveRow(dialog, 1).getByLabel("Quantity in kg").fill("5");
  await dialog.getByRole("button", { name: "Move", exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(movedList(page)).toHaveCount(1);
  await expect(movedList(page)).toContainText("5 kg Tocino");
  await page.goto("/stock");
  await expect(levelRow(page, "Tocino", "Main")).toContainText("7 on hand");
  await expect(levelRow(page, "Tocino", "Cebu")).toContainText("9 on hand");
});

test("branches: staff move a lot, and its page says where else it is", async ({ browser, baseURL, request }) => {
  const { cebu, productId, variantId } = await twoBranches(request);
  await switchLots(request, productId, "start");
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, LOTS_DAY, page);
  const lot = await receiveLot(request, variantId, "A1", SATURDAY, 5);
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  const dialog = await openMove(page);
  await dialog.getByLabel("From").selectOption("Main");
  await moveRow(dialog, 1).getByLabel("Item").selectOption("Tocino (17 kg)");
  await moveRow(dialog, 1).getByLabel("Quantity in kg").fill("2");
  await dialog.getByRole("button", { name: "Move", exact: true }).click();
  await expect(moveRow(dialog, 1).getByText("Choose a lot.")).toBeVisible();
  expect(await optionsOf(moveRow(dialog, 1).getByLabel("Lot"))).toEqual(["A1, expires 20 Feb 2027 (5 kg)", "Choose a lot", "Without a lot (12 kg)"]);
  await moveRow(dialog, 1).getByLabel("Lot").selectOption("A1, expires 20 Feb 2027 (5 kg)");
  await dialog.getByRole("button", { name: "Move", exact: true }).click();
  await expect(dialog).toBeHidden();
  await expect(movedList(page)).toContainText("2 kg Tocino: A1, expires 20 Feb 2027");
  await expect(movedList(page)).toContainText("Ramon Cruz (staff)");

  await page.goto(`/stock/lots/${lot}`);
  await expect(page.getByText("3 kg in this lot")).toBeVisible();
  await expect(historyRow(page, /^Moved to Cebu -2 /)).toBeVisible();
  await shot(page, "branches-lot-also-at");
  await page.getByRole("region", { name: "Also at" }).getByRole("link", { name: "Cebu, 2 kg" }).click();
  await expect(page.getByRole("link", { name: "Tocino at Cebu" }).filter({ visible: true })).toBeVisible();
  await expect(historyRow(page, /^Moved from Main \+2 /).filter({ visible: true })).toBeVisible();
  await page.goto(`/stock/${variantId}?product=${productId}&branch=${cebu}`);
  await expect(lotLine(page, "A1")).toContainText("2");
});

test("branches: goods come into a lot at one, and Expiring and the lot's page say which", async ({ browser, baseURL, request }) => {
  const { productId } = await twoBranches(request);
  await switchLots(request, productId, "start");
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, LOTS_DAY, page);
  await page.goto("/stock");
  await levelRow(page, "Tocino", "Cebu").getByRole("link", { name: "Receive into a lot" }).click();
  await page.getByRole("button", { name: "Receive into a lot" }).click();
  const receive = page.getByRole("dialog", { name: "Receive into a lot: Tocino at Cebu" });
  await receive.getByLabel("Reason").selectOption("Received");
  await receive.getByLabel("Quantity in kg").fill("5");
  await receive.getByLabel("Lot code").fill("A1");
  await receive.getByLabel("Expiry date").fill(SATURDAY);
  await receive.getByRole("button", { name: "Save" }).click();
  await expect(receive).toBeHidden();
  await lotLine(page, "A1").getByRole("link", { name: /^A1/ }).click();
  await expect(page.getByRole("heading", { name: /^A1/, level: 1 })).toBeVisible();
  await expect(page.getByRole("link", { name: "Tocino at Cebu" })).toBeVisible();

  await page.goto("/stock/expiring");
  await expect(lineOf(page.getByRole("region", { name: "Expires soon" }), "A1").getByRole("link", { name: "Tocino at Cebu" })).toBeVisible();
  await expect(page.getByRole("region", { name: "Without a lot" }).getByRole("link")).toHaveText(["Tocino at Main", "Tocino at Cebu"]);
});

test("branches: a purchase order is for one, and Receiving books its goods there", async ({ browser, baseURL, request }) => {
  const { flour, sack, acme } = await buyingBusiness(request);
  const cebu = await openBranch(request);
  await trackStock(request, "Flour", () => 5);
  const page = await signedIn(browser, baseURL!);
  await openNewPurchase(page);
  await page.getByLabel("Supplier", { exact: true }).selectOption("Acme");
  await itemRow(page, 1).getByLabel("Item").selectOption("Flour");
  await itemRow(page, 1).getByLabel("Quantity").fill("10");
  await itemRow(page, 1).getByLabel(/^Cost of one/).fill("50");
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByText("Choose a branch.")).toBeVisible();
  await branchSelect(page).selectOption("Cebu");
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByRole("heading", { name: "Purchase order 1 at Cebu", level: 1 })).toBeVisible();
  // The router keeps the page that was left, out of sight.
  await expect(branchSelect(page).filter({ visible: true })).toHaveCount(0);
  await buy(request, acme, [{ variantId: flour.variantId, unitId: sack, contains: 25, quantity: 1, cost: 1250 }], { branchId: cebu, then: ["order"] });
  await page.goto("/stock/purchase-orders");
  await expect(purchaseRow(page, 1).getByRole("link", { name: "Purchase order 1 at Cebu" })).toBeVisible();

  await page.goto("/stock/receiving");
  await expect(receivingRow(page, 2)).toContainText("Purchase order 2 at Cebu");
  await receivingRow(page, 2).getByRole("button", { name: "Receive" }).click();
  const dialog = page.getByRole("dialog", { name: "Receive purchase order 2 at Cebu" });
  await arrivalLine(dialog, "Flour").getByLabel("Quantity").fill("1");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await page.goto("/stock");
  await expect(levelRow(page, "Flour", "Cebu")).toContainText("30 on hand");
  await expect(levelRow(page, "Flour", "Main")).toContainText("5 on hand");
});

test("branches: the owner closes an empty one, and its history is read from Stock", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, STAFF_SEED);
  const cebu = await openBranch(request);
  const { variantIds } = await trackStock(request, "Tocino", () => 4);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/settings");
  await expect(page.getByRole("button", { name: "Close Main" })).toHaveCount(0);
  await page.getByRole("button", { name: "Close Cebu" }).click();
  const closing = page.getByRole("dialog", { name: "Close Cebu?" });
  await closing.getByRole("button", { name: "Close", exact: true }).click();
  await expect(closing.getByText("This branch still has stock: bring every count and every lot to 0 first")).toBeVisible();
  expect((await request.post(`${API}/stock/${variantIds[0]}/counts`, { headers: OWNER, data: { branchId: cebu, counted: 0, expectedOnHand: 4, idempotencyKey: randomUUID() } })).status()).toBe(201);
  await closing.getByRole("button", { name: "Close", exact: true }).click();
  await expect(closing).toBeHidden();
  await expect(branchCard(page, "Cebu")).toContainText("Closed");

  await page.goto("/stock");
  await expect(stockRow(page, "Tocino")).toHaveCount(1);
  await branchSelect(page).selectOption("Cebu (closed)");
  const closed = levelRow(page, "Tocino", "Cebu");
  await expect(closed).toContainText("0 on hand");
  await expect(closed.getByRole("button")).toHaveCount(0);
  await closed.getByRole("link", { name: "Tocino" }).click();
  await expect(page.getByRole("heading", { name: "Tocino at Cebu", level: 1 })).toBeVisible();
  await expect(historyRow(page, /^Counted -4 0 /)).toBeVisible();
  await expect(historyRow(page, /^First count \+4 4 /)).toBeVisible();
  await expect(page.getByRole("button", { name: "Count", exact: true })).toHaveCount(0);
});

test("branches: staff choose one on Stock and move no reseller", async ({ browser, baseURL, request }) => {
  await twoBranches(request);
  await request.post(`${API}/__role`, { data: { role: "staff" } });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  const rosa = page.getByRole("row", { name: /Aling Rosa/ });
  await expect(rosa.getByText("Main", { exact: true })).toBeVisible();
  await expect(rosa.getByRole("button", { name: "Move to another branch" })).toHaveCount(0);
  await page.goto("/stock");
  await branchSelect(page).selectOption("Cebu");
  await expect(stockRow(page, "Tocino")).toHaveCount(1);
  await expect(levelRow(page, "Tocino", "Cebu")).toContainText("4 on hand");
});

for (const [what, name] of [["an ordinary name", "Cebu"], ["a name without a space", unbroken("W", 40)]] as const) {
  test(`phone: every screen that names a branch fits 390 px with ${what}`, async ({ browser, baseURL, request }) => {
    const wide = name !== "Cebu";
    const link = wide ? await wideBusiness(request) : (await freshBusiness(request, STAFF_SEED))[0];
    const product = wide ? WIDE_NAME : "Tocino";
    const page = await signedIn(browser, baseURL!, PHONE);
    await pinDay(request, LOTS_DAY, page);
    const branchId = await openBranch(request, name);
    const { productId, variantIds } = await trackStock(request, product, () => 9999999);
    await switchLots(request, productId, "start");
    const lot = await request.post(`${API}/stock/${variantIds[0]}/lots`, { headers: OWNER, data: { branchId, reason: "received", quantity: 1, code: "A1", expiresOn: SATURDAY, idempotencyKey: randomUUID() } });
    expect(lot.status()).toBe(201);
    const supplier = await addSupplier(request, { name: "Acme" });
    const [unitId] = await addUnits(request, "Sack");
    await buy(request, supplier, [{ variantId: variantIds[0], unitId, contains: 25, quantity: 1, cost: 1 }], { branchId, then: ["order"] });
    const made = await recordRun(request, variantIds[0], 5, { branchId, lotCode: "B2" });
    const { items } = await (await request.get(`${API}/resellers`, { headers: OWNER })).json();
    expect((await request.put(`${API}/resellers/${items[0].id}/branch`, { headers: OWNER, data: { branchId } })).status()).toBe(200);
    await confirmOrder(request, await placeOrder(request, link, [[product, 5]]));
    const lotId = (await lot.json()).lot.id;
    const moved = await request.post(`${API}/stock/transfers`, { headers: OWNER, data: { fromBranchId: branchId, toBranchId: BRANCH, note: wide ? unbroken("N", 200) : "By van", lines: [{ variantId: variantIds[0], quantity: 5 }], lotLines: [{ lotId, quantity: 1 }], idempotencyKey: randomUUID() } });
    expect(moved.status()).toBe(201);

    for (const [path, shown] of [
      ["/settings", branchCard(page, name)],
      ["/resellers", page.getByRole("listitem").getByText(name, { exact: true })],
      [`/orders?date=${SATURDAY}`, page.getByRole("listitem").getByText(name, { exact: true })],
      [`/orders?date=${SATURDAY}&branch=${branchId}`, branchSelect(page)],
      [`/orders/${await orderIdOf(request, 1)}`, page.getByRole("complementary").getByText(name, { exact: true })],
      ["/reports", branchSelect(page)],
      ["/production-run", branchSelect(page)],
      [`/production-run?date=${SATURDAY}&branch=${branchId}`, dayRow(page, product).getByRole("button", { name: /^Made, / })],
      [`/production-run?made=${made}`, page.getByRole("heading", { name: new RegExp(` at ${name}$`), level: 1 })],
      ["/stock", page.getByRole("listitem").getByRole("link", { name: new RegExp(` at ${name}$`) }).first()],
      [`/stock/${variantIds[0]}?product=${productId}&branch=${branchId}`, page.getByRole("heading", { name: new RegExp(` at ${name}$`), level: 1 })],
      [`/stock/lots/${lotId}`, page.getByRole("link", { name: new RegExp(` at ${name}$`) })],
      ["/stock/expiring", page.getByRole("listitem").getByRole("link", { name: new RegExp(` at ${name}$`) }).first()],
      ["/stock/purchase-orders", page.getByRole("link", { name: `Purchase order 1 at ${name}` }).filter({ visible: true })],
      ["/stock/purchase-orders/1", page.getByRole("heading", { name: `Purchase order 1 at ${name}`, level: 1 })],
      ["/stock/purchase-orders/new", branchSelect(page)],
      ["/stock/receiving", page.getByText(`Purchase order 1 at ${name}`)],
      ["/stock/transfers", movedList(page)],
    ] as const) {
      await page.goto(path);
      await expect(shown).toBeVisible();
      await expectInView(shown, path);
      await expectFits(page, path);
      await shot(page, `branches-phone-${wide}-${path.replace(/\W+/g, "-")}`);
    }
    for (const [path, button, title] of [
      ["/settings", "Add a branch", "Add a branch"],
      ["/settings", `Change ${name}`, `Change ${name}`],
      ["/settings", `Close ${name}`, `Close ${name}?`],
      ["/resellers", "Move to another branch", /^Move .* to another branch$/],
      ["/stock/receiving", `Receive purchase order 1 at ${name}`, `Receive purchase order 1 at ${name}`],
      [`/production-run?date=${SATURDAY}&branch=${branchId}`, /^Made, /, /^Made: /],
      ["/production-run", "Make something else", "Make something else"],
      ["/stock/transfers", "Move stock", "Move stock"],
    ] as const) {
      await page.goto(path);
      await page.getByRole("button", { name: button, exact: typeof button === "string" }).filter({ visible: true }).first().click();
      const dialog = page.getByRole("dialog", { name: title });
      await expect(dialog.getByRole("button", { name: "Cancel" })).toBeVisible();
      await expectDialogFits(page, dialog, `${title}`);
      await shot(page, `branches-phone-${wide}-dialog-${String(button).replace(/\W+/g, "-").slice(0, 30)}`);
    }
  });
}

// Payments (plan PI16, B-E1): what is paid of an order is recorded as a payment, with its amount and how it was paid.
// The day is Saturday 13 June 2099 in Manila. An order of ORDINARY_LINES is due on Sunday 14 June.
const SUNDAY = "2099-06-14";
const TEN_PACKS: Lines = [["Longganisa Hamonado", 10]];

/** A business with one reseller and one order of ₱1,200.00 for Sunday, confirmed. */
async function confirmedOrder(request: APIRequestContext): Promise<{ link: string; orderId: number }> {
  const [link] = await freshBusiness(request, CALENDAR_SEED);
  await pinDay(request, SATURDAY_13_JUNE_2099);
  const orderId = await placeOrder(request, link, TEN_PACKS);
  await confirmOrder(request, orderId);
  return { link, orderId };
}

type Paid = { amount: number; unapplied: number; method: string; allocations: { orderId: number; amount: number }[]; voided: { reason: string } | null; reference: string; note: string };

/** What the API holds of a reseller's payments, the newest first. */
async function paymentsOf(request: APIRequestContext, resellerName = "Aling Rosa"): Promise<Paid[]> {
  const id = await resellerIdOf(request, resellerName);
  return (await (await request.get(`${API}/resellers/${id}/payments`, { headers: OWNER })).json()).items;
}

/** The path and the body of every request that changes something. */
function changesSent(page: Page) {
  const sent: { path: string; body: unknown }[] = [];
  page.on("request", (r) => r.method() === "POST" && new URL(r.url()).pathname.startsWith("/api/") && sent.push({ path: new URL(r.url()).pathname, body: r.postDataJSON() }));
  return sent;
}

test("payments: Deliver delivers and asks nothing of money, and the row then offers Record payment", async ({ browser, baseURL, request }) => {
  const { orderId } = await confirmedOrder(request);
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  const errors = failures(page);
  const sent = changesSent(page);
  await page.goto(`/orders?date=${SUNDAY}`);
  const row = page.getByRole("row", { name: /#1/ });
  await expect(row.getByRole("button")).toHaveText(["Cancel", "Deliver"]);
  await row.getByRole("button", { name: "Deliver" }).click();
  const dialog = deliverDialog(page, 1);
  await expect(dialog.getByRole("button")).toHaveText(["Deliver and record payment", "Deliver"]);
  await shot(page, "payments-deliver");
  await dialog.getByRole("button", { name: "Deliver", exact: true }).click();
  await expect(page.getByRole("status").getByText("Order #1 delivered")).toBeVisible();
  await expect(row.getByText("Unpaid", { exact: true })).toBeVisible();
  await expect(row.getByRole("button")).toHaveText(["Record payment"]);
  await expect(paymentDialog(page, 1)).toHaveCount(0);
  expect(sent).toEqual([{ path: expect.stringMatching(new RegExp(`/orders/${orderId}/deliver$`)), body: { paid: false } }]);
  expect(await paymentsOf(request)).toEqual([]);
  expect(errors).toEqual([]);
});

test("payments: Deliver and record payment opens the form with what the order owes; a part of it shows Part paid, the rest Paid", async ({ browser, baseURL, request }) => {
  const { orderId } = await confirmedOrder(request);
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  const errors = failures(page);
  const sent = changesSent(page);
  await page.goto(`/orders?date=${SUNDAY}`);
  const row = page.getByRole("row", { name: /#1/ });
  await row.getByRole("button", { name: "Deliver" }).click();
  await deliverDialog(page, 1).getByRole("button", { name: "Deliver and record payment" }).click();
  const form = paymentDialog(page, 1);
  await expect(form.getByLabel("Amount")).toHaveValue("1200.00");
  await expect(form.getByLabel("Paid on")).toHaveValue("2099-06-13");
  await expect(form.getByLabel("Order #1")).toHaveValue("1200.00");
  await expect(form.getByText("₱1,200.00 left to pay")).toBeVisible();
  // It is delivered whatever becomes of the form.
  await expect(row.getByText("Delivered")).toBeVisible();

  // Nothing is sent until it says how it was paid.
  await form.getByLabel("Amount").fill("400");
  await expect(form.getByLabel("Order #1")).toHaveValue("400.00");
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(form.getByText("Choose how it was paid")).toBeVisible();
  await expect(form.getByLabel("Paid by")).toHaveAttribute("aria-invalid", "true");
  await shot(page, "payments-form");
  await form.getByLabel("Paid by").selectOption("GCash");
  await form.getByLabel("Reference (optional)").fill("GC-1");
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(page.getByRole("status").getByText("Payment of ₱400.00 recorded")).toBeVisible();
  await expect(form).toHaveCount(0);
  await expect(row.getByText("Part paid", { exact: true })).toBeVisible();
  await shot(page, "payments-part-paid");

  await row.getByRole("button", { name: "Record payment" }).click();
  await expect(form.getByLabel("Amount")).toHaveValue("800.00");
  await expect(form.getByText("₱800.00 left to pay")).toBeVisible();
  await form.getByLabel("Paid by").selectOption("Cash");
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(row.getByText("Paid", { exact: true })).toBeVisible();
  await expect(row.getByRole("button")).toHaveCount(0);

  const held = await paymentsOf(request);
  expect(held.map(({ amount, method, reference, allocations }) => [amount, method, reference, allocations.map((line) => [line.orderId, line.amount])])).toEqual([
    [800, "cash", "", [[orderId, 800]]],
    [400, "gcash", "GC-1", [[orderId, 400]]],
  ]);
  expect(sent.map(({ path }) => path.replace(/^\/api/, "").replace(/\d+/, "N"))).toEqual(["/orders/N/deliver", "/resellers/N/payments", "/resellers/N/payments"]);
  expect(errors).toEqual([]);
});

test("payments: an order can be paid before it is delivered, on its own page, which says what is paid and left", async ({ browser, baseURL, request }) => {
  const { orderId } = await confirmedOrder(request);
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  await page.goto(`/orders/${orderId}`);
  const facts = page.getByRole("complementary");
  const fact = (term: string) => facts.locator("div").filter({ has: page.locator("dt", { hasText: new RegExp(`^${term}$`) }) }).getByRole("definition");
  await expect(fact("Paid")).toHaveText("₱0.00");
  await expect(fact("Left to pay")).toHaveText("₱1,200.00");
  await expect(page.getByRole("main").getByText("Unpaid")).toHaveCount(0);

  await page.getByRole("button", { name: "Record payment" }).click();
  const form = paymentDialog(page, 1);
  await expect(form.getByText("not delivered yet")).toBeVisible();
  await form.getByLabel("Paid by").selectOption("Maya");
  // More than the order's is left as credit, and the form says so before it is saved.
  await form.getByLabel("Amount").fill("1500");
  await expect(form.getByLabel("Order #1")).toHaveValue("1200.00");
  await expect(form.getByText("₱300.00 is left as credit")).toBeVisible();
  await form.getByLabel("Order #1").fill("200");
  await expect(form.getByText("₱1,300.00 is left as credit")).toBeVisible();
  await form.getByLabel("Amount").fill("200");
  await expect(form.getByText("is left as credit")).toHaveCount(0);
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(fact("Paid")).toHaveText("₱200.00");
  await expect(fact("Left to pay")).toHaveText("₱1,000.00");
  await expect(page.getByRole("main").getByText("Part paid", { exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "Deliver" })).toBeVisible();
  await shot(page, "payments-order");

  // Paid in full before it goes out, its delivery has no money left to ask for.
  await page.getByRole("button", { name: "Record payment" }).click();
  await form.getByLabel("Paid by").selectOption("Cash");
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(page.getByRole("button", { name: "Record payment" })).toHaveCount(0);
  await page.getByRole("button", { name: "Deliver" }).click();
  await expect(deliverDialog(page, 1).getByRole("button")).toHaveText(["Deliver"]);
});

test("payments: a colleague's payment that comes first is told in the form, which goes by what is left, and leaves nothing to save once it is all paid", async ({ browser, baseURL, request }) => {
  const { orderId } = await confirmedOrder(request);
  await deliverOrder(request, orderId);
  const resellerId = await resellerIdOf(request, "Aling Rosa");
  const colleague = async (amount: number) => {
    const data = { amount, method: "cash", paidOn: "2099-06-13", allocations: [{ orderId, amount }], idempotencyKey: randomUUID() };
    expect((await request.post(`${API}/resellers/${resellerId}/payments`, { headers: OWNER, data })).status()).toBe(201);
  };
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  await page.goto(`/orders?date=${SUNDAY}`);
  const row = page.getByRole("row", { name: /#1/ });
  await row.getByRole("button", { name: "Record payment" }).click();
  const form = paymentDialog(page, 1);
  await form.getByLabel("Paid by").selectOption("Cash");
  await colleague(500);
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(form.getByRole("alert")).toContainText("Order 1 has 700.00 left to pay");
  await expect(form.getByText("₱700.00 left to pay")).toBeVisible();
  // What was typed stays: the money that came is a fact.
  await expect(form.getByLabel("Amount")).toHaveValue("1200.00");
  expect(await paymentsOf(request)).toHaveLength(1);

  await colleague(700);
  await form.getByLabel("Amount").fill("700");
  await form.getByLabel("Order #1").fill("700");
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(form).toHaveCount(0);
  await expect(page.getByRole("status").getByText("Order 1 has 0.00 left to pay")).toBeVisible();
  await expect(row.getByText("Paid", { exact: true })).toBeVisible();
  expect(await paymentsOf(request)).toHaveLength(2);
});

test("payments: against an API of before them an order is delivered as it was, and its payment says to reload", async ({ browser, baseURL, request }) => {
  const { orderId } = await confirmedOrder(request);
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  const errors = failures(page);
  await page.goto(`/orders/${orderId}`);
  await page.getByRole("button", { name: "Deliver" }).click();
  await deliverDialog(page, 1).getByRole("button", { name: "Deliver", exact: true }).click();
  await expect(page.getByRole("main").getByText("Unpaid", { exact: true })).toBeVisible();
  await expect(page.getByRole("complementary").getByText("Left to pay")).toHaveCount(0);
  await page.getByRole("button", { name: "Record payment" }).click();
  const form = paymentDialog(page, 1);
  await form.getByLabel("Paid by").selectOption("Cash");
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(form.getByRole("alert")).toHaveText("Payments are not available yet, or this record no longer exists. Reload and try again.");
  expect(errors).toEqual([]);
});

test("phone: the delivery, the payment form of an order and its money fit 390 px", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, { products: [["Tocino", "kg", 99_999_999.99]], resellers: [[unbroken("R", 80), "0917 123 4567"]] });
  await pinDay(request, SATURDAY_13_JUNE_2099);
  const orderId = await placeOrder(request, link, [["Tocino", 100]]);
  await confirmOrder(request, orderId);
  const page = await signedIn(browser, baseURL!, PHONE);
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  await page.goto(`/orders?date=${SUNDAY}`);
  const card = page.getByRole("listitem").filter({ hasText: "#1" });
  await card.getByRole("button", { name: "Deliver" }).click();
  await expectDialogFits(page, deliverDialog(page, 1), "Deliver order #1?");
  await deliverDialog(page, 1).getByRole("button", { name: "Deliver and record payment" }).click();
  const form = paymentDialog(page, 1);
  await form.getByLabel("Amount").fill("9999999999.99");
  await form.getByLabel("Order #1").fill("1");
  await form.getByLabel("Paid by").selectOption("Bank transfer");
  await form.getByLabel("Reference (optional)").fill(unbroken("W", 60));
  await expect(form.getByText("₱9,999,999,998.99 is left as credit")).toBeVisible();
  await expectDialogFits(page, form, "Record payment for order #1");
  await shot(page, "payments-phone-form");
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(card.getByText("Part paid", { exact: true })).toBeVisible();
  await expectFits(page, "Orders with an order that is part paid");
  await expectInView(card.getByRole("button", { name: "Record payment" }), "Record payment");
  await page.goto(`/orders/${orderId}`);
  await expect(page.getByRole("complementary").getByText("₱9,999,999,998.00")).toBeVisible();
  await expectFits(page, "an order that is part paid");
  await expectInView(page.getByRole("button", { name: "Record payment" }), "Record payment");
  await shot(page, "payments-phone-order");
});

/** Records a payment as the API is asked to: what of it is for which order. */
async function pay(request: APIRequestContext, resellerId: number, amount: number, allocations: [orderId: number, amount: number][], more: Record<string, unknown> = {}): Promise<number> {
  const data = { amount, method: "cash", paidOn: "2099-06-13", allocations: allocations.map(([orderId, part]) => ({ orderId, amount: part })), idempotencyKey: randomUUID(), ...more };
  const recorded = await request.post(`${API}/resellers/${resellerId}/payments`, { headers: OWNER, data });
  expect(recorded.status()).toBe(201);
  return (await recorded.json()).id;
}

test("payments: Deliver and record payment opens no form when a colleague recorded all of it meanwhile", async ({ browser, baseURL, request }) => {
  const { orderId } = await confirmedOrder(request);
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  await page.goto(`/orders?date=${SUNDAY}`);
  const row = page.getByRole("row", { name: /#1/ });
  await row.getByRole("button", { name: "Deliver" }).click();
  await pay(request, await resellerIdOf(request, "Aling Rosa"), 1200, [[orderId, 1200]]);
  const delivered = page.waitForResponse(/\/deliver$/);
  await deliverDialog(page, 1).getByRole("button", { name: "Deliver and record payment" }).click();
  await onScreen(page, delivered);
  await expect(page.getByRole("status").getByText("Order #1 delivered")).toBeVisible();
  await expect(row.getByText("Paid", { exact: true })).toBeVisible();
  await expect(paymentDialog(page, 1)).toHaveCount(0);
});

/** One reseller with order #1 delivered and #2 confirmed, ₱1,200.00 each, on the orders of Sunday. */
async function twoOrders(page: Page, request: APIRequestContext) {
  const { link, orderId } = await confirmedOrder(request);
  await confirmOrder(request, await placeOrder(request, link, TEN_PACKS));
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  const row = (number: number) => page.getByRole("row", { name: new RegExp(`#${number}`) });
  return { orderId, row };
}

test("payments: an answer that comes after its form was closed leaves the dialog that is open then", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const { orderId, row } = await twoOrders(page, request);
  await deliverOrder(request, orderId);
  await page.goto(`/orders?date=${SUNDAY}`);
  await row(1).getByRole("button", { name: "Record payment" }).click();
  await paymentDialog(page, 1).getByLabel("Paid by").selectOption("Cash");
  const answer = await holdAnswer(page, "POST", /\/payments$/, { times: 1 });
  await save(paymentDialog(page, 1));
  await page.keyboard.press("Escape");
  await expect(paymentDialog(page, 1)).toHaveCount(0);
  await row(2).getByRole("button", { name: "Deliver" }).click();
  await expect(deliverDialog(page, 2)).toBeVisible();
  await letIn(page, /\/payments$/, answer);
  await expect(page.getByRole("status").getByText("Payment of ₱1,200.00 recorded")).toBeAttached();
  await expect(row(1).getByText("Paid", { exact: true })).toBeAttached();
  await expect(deliverDialog(page, 2)).toBeVisible();
});

test("payments: a delivery that is answered late opens its form over no other dialog", async ({ browser, baseURL, request }) => {
  const page = await signedIn(browser, baseURL!);
  const { row } = await twoOrders(page, request);
  await page.goto(`/orders?date=${SUNDAY}`);
  await row(1).getByRole("button", { name: "Deliver" }).click();
  const answer = await holdAnswer(page, "POST", /\/deliver$/, { times: 1 });
  await deliverDialog(page, 1).getByRole("button", { name: "Deliver and record payment" }).click();
  await row(2).getByRole("button", { name: "Deliver" }).click();
  await letIn(page, /\/deliver$/, answer);
  await expect(row(1).getByText("Delivered")).toBeAttached();
  await expect(deliverDialog(page, 2)).toBeVisible();
  await expect(paymentDialog(page, 1)).toHaveCount(0);
});

/** Aling Rosa with ₱1,200.00 and ₱640.00 delivered, and ₱320.00 confirmed, all for Sunday. */
async function owingReseller(request: APIRequestContext): Promise<{ resellerId: number; orders: [number, number, number] }> {
  const { link, orderId } = await confirmedOrder(request);
  await deliverOrder(request, orderId);
  const second = await placeOrder(request, link, [["Tocino", 2]]);
  await confirmOrder(request, second);
  await deliverOrder(request, second);
  const third = await placeOrder(request, link, [["Tocino", 1]]);
  await confirmOrder(request, third);
  return { resellerId: await resellerIdOf(request, "Aling Rosa"), orders: [orderId, second, third] };
}

/** The payments page of a reseller, opened on that Saturday. */
async function paymentsPage(page: Page, request: APIRequestContext, resellerId: number) {
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  await page.goto(`/resellers/${resellerId}/payments`);
  return {
    balance: page.getByRole("region", { name: "Balance" }),
    owing: page.getByRole("list", { name: "Orders that owe" }).getByRole("listitem"),
    rows: page.getByRole("list", { name: "Payments" }).getByRole("listitem"),
    record: page.getByRole("button", { name: "Record payment" }),
    form: page.getByRole("dialog", { name: "Record payment", exact: true }),
    useCredit: page.getByRole("button", { name: "Use credit" }),
  };
}

/** Pressing the button of an open form. */
const save = (form: Locator, name = "Record payment") => form.getByRole("button", { name, exact: true }).click();

test("payments page: the balance, what is proposed for the oldest orders changed by hand, and the rest left as credit", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await owingReseller(request);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  const { balance, owing, rows, record, form } = await paymentsPage(page, request, resellerId);
  await expect(page.getByRole("heading", { name: "Payments of Aling Rosa", level: 1 })).toBeVisible();
  await expect(balance).toContainText("Owes ₱1,840.00");
  await expect(owing).toHaveText([/#1.*₱1,200\.00 left of ₱1,200\.00/, /#2.*₱640\.00 left of ₱640\.00/, /#3.*₱320\.00 left of ₱320\.00.*not delivered yet/]);
  await expect(owing.nth(0).getByRole("link", { name: "#1" })).toHaveAttribute("href", `/orders/${orders[0]}`);
  await expect(page.getByText("No payments yet")).toBeVisible();

  await record.click();
  await expect(form.getByLabel("Amount")).toHaveValue("");
  await form.getByLabel("Amount").fill("₱1,500");
  await expect(form.getByLabel("Order #1")).toHaveValue("1200.00");
  await expect(form.getByLabel("Order #2")).toHaveValue("300.00");
  await expect(form.getByLabel("Order #3")).toHaveValue("");
  await form.getByLabel("Order #2").fill("700");
  await form.getByLabel("Paid by").selectOption("Cheque");
  await form.getByLabel("Reference (optional)").fill("Check 0042");
  await form.getByLabel("Note (optional)").fill("Handed over at the market");
  await save(form);
  await expect(form.getByText("Order 2 has 640.00 left to pay")).toBeVisible();
  await form.getByLabel("Order #2").fill("100");
  await expect(form.getByText("₱200.00 is left as credit")).toBeVisible();
  await shot(page, "payments-page-form");
  await save(form);

  await expect(page.getByRole("status").getByText("Payment of ₱1,500.00 recorded")).toBeVisible();
  await expect(balance).toContainText("Owes ₱340.00");
  await expect(balance).toContainText("₱540.00");
  await expect(balance).toContainText("₱200.00");
  await expect(owing).toHaveText([/#2.*₱540\.00 left of ₱640\.00/, /#3/]);
  await expect(rows).toHaveCount(1);
  for (const said of ["₱1,500.00", "Cheque", "Sat, 13 Jun 2099", "₱1,200.00 for order #1", "₱100.00 for order #2", "₱200.00 is credit", "Check 0042", "Handed over at the market", /Recorded .* by E2E/]) {
    await expect(rows.first()).toContainText(said);
  }
  // The number the API knows it by is no number of the business.
  await expect(page.locator("body")).not.toContainText("77000");
  await shot(page, "payments-page");
  expect(errors).toEqual([]);
});

test("payments page: the money of an order that a colleague paid meanwhile is said as credit before it is saved", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await owingReseller(request);
  const page = await signedIn(browser, baseURL!);
  const { rows, record, form } = await paymentsPage(page, request, resellerId);
  await record.click();
  await form.getByLabel("Amount").fill("1840");
  await form.getByLabel("Paid by").selectOption("Cash");
  await expect(form.getByLabel("Order #1")).toHaveValue("1200.00");
  await expect(form.getByText("is left as credit")).toHaveCount(0);
  await pay(request, resellerId, 1200, [[orders[0], 1200]]);
  await save(form);
  await expect(form.getByRole("alert")).toContainText("Order 1 has 0.00 left to pay");
  await expect(form.getByLabel("Order #1")).toHaveCount(0);
  await expect(form.getByLabel("Order #2")).toHaveValue("640.00");
  await expect(form.getByText("₱1,200.00 is left as credit")).toBeVisible();
  await save(form);
  await expect(rows).toHaveCount(2);
  await expect(rows.first()).toContainText("₱640.00 for order #2");
  await expect(rows.first()).toContainText("₱1,200.00 is credit");
});

test("payments page: the money of an order that a colleague paid meanwhile is proposed for the next one that owes", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await owingReseller(request);
  const page = await signedIn(browser, baseURL!);
  const { rows, record, form } = await paymentsPage(page, request, resellerId);
  await record.click();
  await form.getByLabel("Amount").fill("1200");
  await form.getByLabel("Paid by").selectOption("Cash");
  await expect(form.getByLabel("Order #2")).toHaveValue("");
  await pay(request, resellerId, 1200, [[orders[0], 1200]]);
  await save(form);
  await expect(form.getByRole("alert")).toContainText("Order 1 has 0.00 left to pay");
  await expect(form.getByLabel("Order #2")).toHaveValue("640.00");
  await expect(form.getByLabel("Order #3")).toHaveValue("");
  await expect(form.getByText("₱560.00 is left as credit")).toBeVisible();
  await save(form);
  await expect(rows.first()).toContainText("₱640.00 for order #2");
  await expect(rows.first()).toContainText("₱560.00 is credit");
});

test("payments page: what is typed while a payment is saved stays when an order has moved", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await owingReseller(request);
  const page = await signedIn(browser, baseURL!);
  const { record, form } = await paymentsPage(page, request, resellerId);
  await record.click();
  await form.getByLabel("Amount").fill("1840");
  await form.getByLabel("Paid by").selectOption("Cash");
  await pay(request, resellerId, 1200, [[orders[0], 1200]]);
  const answer = await holdAnswer(page, "POST", /\/payments$/, { times: 1 });
  await save(form);
  await form.getByLabel("Reference (optional)").fill("GC-9");
  await form.getByLabel("Amount").fill("2000");
  answer();
  await expect(form.getByRole("alert")).toContainText("Order 1 has 0.00 left to pay");
  await expect(form.getByLabel("Reference (optional)")).toHaveValue("GC-9");
  await expect(form.getByLabel("Amount")).toHaveValue("2000");
  await expect(form.getByText("₱1,360.00 is left as credit")).toBeVisible();
});

test("payments page: an answer that comes after its dialog was closed leaves the one that is open then", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await owingReseller(request);
  await pay(request, resellerId, 100, [[orders[0], 100]]);
  const page = await signedIn(browser, baseURL!);
  const { rows, record, form } = await paymentsPage(page, request, resellerId);
  const toVoid = page.getByRole("dialog", { name: "Void the payment of ₱100.00?" });

  // A payment is on its way, and the next one is half typed.
  await record.click();
  await form.getByLabel("Amount").fill("50");
  await form.getByLabel("Paid by").selectOption("Cash");
  const paid = await holdAnswer(page, "POST", /\/payments$/, { times: 1 });
  await save(form);
  await page.keyboard.press("Escape");
  await record.click();
  await form.getByLabel("Amount").fill("70");
  await letIn(page, /\/payments$/, paid);
  await expect(rows).toHaveCount(2);
  await expect(form.getByLabel("Amount")).toHaveValue("70");
  await page.keyboard.press("Escape");

  // A payment is on its way, and a void is half typed.
  await record.click();
  await form.getByLabel("Amount").fill("60");
  await form.getByLabel("Paid by").selectOption("Cash");
  const paidLater = await holdAnswer(page, "POST", /\/payments$/, { times: 1 });
  await save(form);
  await page.keyboard.press("Escape");
  await rows.filter({ hasText: "₱100.00 for" }).getByRole("button", { name: "Void" }).click();
  await toVoid.getByLabel("Reason").fill("Not ours");
  await letIn(page, /\/payments$/, paidLater);
  await expect(rows).toHaveCount(3);
  await expect(toVoid.getByLabel("Reason")).toHaveValue("Not ours");
  await page.keyboard.press("Escape");

  // A void is on its way, and a payment is half typed.
  await rows.filter({ hasText: "₱100.00 for" }).getByRole("button", { name: "Void" }).click();
  await toVoid.getByLabel("Reason").fill("Typed twice");
  const voided = await holdAnswer(page, "POST", /\/void$/, { times: 1 });
  await save(toVoid, "Void payment");
  await page.keyboard.press("Escape");
  await expect(toVoid).toHaveCount(0);
  await record.click();
  await form.getByLabel("Amount").fill("80");
  await letIn(page, /\/void$/, voided);
  await expect(page.getByRole("status").getByText("Payment voided")).toBeAttached();
  await expect(form.getByLabel("Amount")).toHaveValue("80");
});

test("payments page: a payment whose answer is lost is saved once, and money that is for no order is credit", async ({ browser, baseURL, request }) => {
  const { resellerId } = await owingReseller(request);
  const page = await signedIn(browser, baseURL!);
  const { balance, rows, record, form } = await paymentsPage(page, request, resellerId);
  await record.click();
  await form.getByLabel("Amount").fill("2000");
  await form.getByLabel("Paid by").selectOption("Cash");
  // Saved, and the answer never arrives: the same button again must not record it twice.
  await page.route(/\/payments$/, async (route) => {
    await route.fetch();
    await route.abort();
  });
  await save(form);
  await expect(form.getByRole("alert")).toHaveText("Could not save, try again");
  expect(await paymentsOf(request)).toHaveLength(1);
  await page.unroute(/\/payments$/);
  await save(form);
  await expect(form).toHaveCount(0);
  await expect(rows).toHaveCount(1);
  await expect(balance).toContainText("In credit ₱160.00");
  expect(await paymentsOf(request)).toHaveLength(1);
});

test("payments page: the owner voids a payment with a reason, and it stays on the page and on the order, struck through", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await owingReseller(request);
  await pay(request, resellerId, 1840, [[orders[0], 1200], [orders[1], 640]]);
  const page = await signedIn(browser, baseURL!);
  const { balance, rows } = await paymentsPage(page, request, resellerId);
  await expect(balance).toContainText("Settled");
  await rows.first().getByRole("button", { name: "Void" }).click();
  const dialog = page.getByRole("dialog", { name: "Void the payment of ₱1,840.00?" });
  await save(dialog, "Void payment");
  await expect(dialog.getByText("Enter a reason")).toBeVisible();
  await expect(rows.first().locator("del")).toHaveCount(0);
  await dialog.getByLabel("Reason").fill("The cheque bounced");
  await shot(page, "payments-void");
  await save(dialog, "Void payment");
  await expect(page.getByRole("status").getByText("Payment voided")).toBeVisible();
  await expect(rows.first().locator("del")).toContainText("₱1,840.00");
  await expect(rows.first()).toContainText("The cheque bounced");
  await expect(rows.first()).toContainText(/Voided .* by E2E/);
  await expect(rows.first().getByRole("button")).toHaveCount(0);
  await expect(balance).toContainText("Owes ₱1,840.00");
  await shot(page, "payments-voided");

  await page.goto(`/orders/${orders[0]}`);
  const onOrder = page.getByRole("region", { name: "Payments" }).getByRole("listitem");
  await expect(onOrder).toHaveCount(1);
  await expect(onOrder.locator("del")).toContainText("₱1,200.00 for order #1");
  await expect(onOrder).toContainText("The cheque bounced");
  await expect(page.getByRole("main").getByText("Unpaid", { exact: true })).toBeVisible();
  // Voiding is of the payment as a whole, so it is done where the whole of it is.
  await expect(onOrder.getByRole("button")).toHaveCount(0);
});

/** The money of the third order, ₱320.00, which is then cancelled. */
async function cancelledMoney(request: APIRequestContext) {
  const { resellerId, orders } = await owingReseller(request);
  await pay(request, resellerId, 320, [[orders[2], 320]]);
  expect((await request.post(`${API}/orders/${orders[2]}/cancel`, { headers: OWNER })).status()).toBe(200);
  return { resellerId, orders };
}

test("payments page: the money of a cancelled order is credit, Use credit puts it on another, and no button is left without credit", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await owingReseller(request);
  await pay(request, resellerId, 320, [[orders[2], 320]]);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  const { balance, owing, rows, useCredit } = await paymentsPage(page, request, resellerId);
  await expect(owing).toHaveCount(2);
  await expect(useCredit).toHaveCount(0);

  expect((await request.post(`${API}/orders/${orders[2]}/cancel`, { headers: OWNER })).status()).toBe(200);
  await page.reload();
  await expect(balance).toContainText("₱1,840.00 owed for deliveries · ₱320.00 credit");
  await expect(rows.first()).toContainText("₱320.00 for order #3, cancelled");
  await expect(owing.getByRole("button", { name: "Use credit" })).toHaveCount(2);
  // It acts at once, so its name says which order the money goes on.
  for (const number of [1, 2]) {
    await expect(owing.nth(number - 1).getByRole("button", { name: `Use credit on order #${number}`, exact: true })).toHaveText("Use credit");
  }
  await shot(page, "payments-credit");
  const sent = changesSent(page);
  await owing.nth(1).getByRole("button", { name: "Use credit" }).click();
  await expect(page.getByRole("status").getByText("Credit used on order #2")).toBeVisible();
  await expect(owing).toHaveText([/#1.*₱1,200\.00 left of ₱1,200\.00/, /#2.*₱320\.00 left of ₱640\.00/]);
  await expect(balance).toContainText("₱1,520.00 owed for deliveries · ₱0.00 credit");
  await expect(rows.first()).toContainText(/₱320\.00 for order #2, credit used \w+, \d+ \w+ \d{4}, \d\d:\d\d by E2E \(owner\)/);
  await expect(rows.first()).not.toContainText("is credit");
  await expect(useCredit).toHaveCount(0);
  await shot(page, "payments-credit-used");
  // How much is the API's to say.
  expect(sent).toEqual([{ path: `/api/orders/${orders[1]}/credit`, body: { idempotencyKey: expect.any(String) } }]);

  await page.goto(`/orders/${orders[1]}`);
  await expect(page.getByRole("main").getByText("Part paid", { exact: true })).toBeVisible();
  await expect(page.getByRole("region", { name: "Payments" }).getByRole("listitem")).toContainText("₱320.00 for order #2");
  expect(errors).toEqual([]);
});

test("payments page: credit whose answer is lost is used once, and what comes later is used under a key of its own", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await cancelledMoney(request);
  const page = await signedIn(browser, baseURL!);
  const { balance, owing, useCredit } = await paymentsPage(page, request, resellerId);
  await expect(useCredit).toHaveCount(2);
  const sent = changesSent(page);
  // Used, but neither that nor the figures after it arrive.
  await page.route(/\/credit$/, async (route) => {
    await route.fetch();
    await route.abort();
  });
  await page.route(/\/receivable$/, (route) => route.abort());
  await useCredit.first().click();
  await expect(page.getByRole("status").getByText("Could not save, try again")).toBeVisible();
  await pay(request, resellerId, 100, []);
  await page.unroute(/\/credit$/);
  await page.unroute(/\/receivable$/);
  await useCredit.first().click();
  await expect(page.getByRole("status").getByText("Credit used on order #1")).toBeVisible();
  await expect(owing.first()).toContainText("₱880.00 left of ₱1,200.00");
  await expect(balance).toContainText("₱100.00 credit");

  await useCredit.first().click();
  await expect(owing.first()).toContainText("₱780.00 left of ₱1,200.00");
  await expect(useCredit).toHaveCount(0);
  const keys = sent.map(({ body }) => (body as { idempotencyKey: string }).idempotencyKey);
  expect(sent.map(({ path }) => path)).toEqual(Array(3).fill(`/api/orders/${orders[0]}/credit`));
  expect(keys[1]).toBe(keys[0]);
  expect(keys[2]).not.toBe(keys[0]);
});

test("payments page: staff use credit too, and one that a colleague used first is told and read again", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await cancelledMoney(request);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const { refused } = watch(page);
  const { owing, useCredit } = await paymentsPage(page, request, resellerId);
  await expect(useCredit).toHaveCount(2);
  const colleague = { headers: OWNER, data: { idempotencyKey: randomUUID() } };
  expect((await request.post(`${API}/orders/${orders[1]}/credit`, colleague)).status()).toBe(201);
  await useCredit.first().click();
  await expect(page.getByRole("status").getByText("This reseller has no credit")).toBeVisible();
  await expect(owing).toHaveText([/#1.*₱1,200\.00 left/, /#2.*₱320\.00 left/]);
  await expect(useCredit).toHaveCount(0);

  await pay(request, resellerId, 50, []);
  await page.reload();
  await useCredit.first().click();
  await expect(owing.first()).toContainText("₱1,150.00 left of ₱1,200.00");
  expect(refused).toEqual([]);
});

// C-W3
test("payments page: Use credit takes no second press until the figures of after the first are there", async ({ browser, baseURL, request }) => {
  const { resellerId } = await cancelledMoney(request);
  const page = await signedIn(browser, baseURL!);
  const { owing, useCredit } = await paymentsPage(page, request, resellerId);
  await expect(useCredit).toHaveCount(2);
  const answer = await holdAnswer(page, "GET", /\/receivable$/, { times: 1 });
  await useCredit.first().click();
  await expect(page.getByRole("status").getByText("Credit used on order #1")).toBeVisible();
  await expect(owing.first()).toContainText("₱1,200.00 left of ₱1,200.00");
  await expect(useCredit.first()).toBeDisabled();
  await letIn(page, /\/receivable$/, answer);
  await expect(owing.first()).toContainText("₱880.00 left of ₱1,200.00");
  await expect(useCredit).toHaveCount(0);
});

// C-W2, T23
test("payments page: credit that staff used reads as theirs to the owner, there and on the order, not as of who recorded the payment", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await cancelledMoney(request);
  const as = async (role: string) => expect((await request.post(`${API}/__role`, { data: { role } })).status()).toBe(204);
  await as("staff");
  const page = await signedIn(browser, baseURL!);
  const { rows, useCredit } = await paymentsPage(page, request, resellerId);
  await useCredit.first().click();
  await expect(useCredit).toHaveCount(0);

  await as("owner");
  const onOrder = page.getByRole("region", { name: "Payments" }).getByRole("listitem");
  for (const [address, payment] of [[`/resellers/${resellerId}/payments`, rows], [`/orders/${orders[0]}`, onOrder]] as const) {
    await page.goto(address);
    await expect(payment).toHaveCount(1);
    await expect(payment).toContainText(/₱320\.00 for order #1, credit used \w+, \d+ \w+ \d{4}, \d\d:\d\d by Ramon Cruz \(staff\)/);
    await expect(payment).toContainText(/Recorded .* by E2E \(owner\)/);
  }
});

test("payments page: against an API of before the use of credit, the button says to reload", async ({ browser, baseURL, request }) => {
  const { resellerId } = await cancelledMoney(request);
  const page = await signedIn(browser, baseURL!);
  const { useCredit } = await paymentsPage(page, request, resellerId);
  await expect(useCredit).toHaveCount(2);
  await page.route(/\/credit$/, (route) => route.fulfill({ status: 404, contentType: "application/problem+json", body: JSON.stringify({ status: 404, detail: "Not found" }) }));
  await useCredit.first().click();
  await expect(page.getByRole("status").getByText("Payments are not available yet, or this record no longer exists. Reload and try again.")).toBeVisible();
  await expect(useCredit).toHaveCount(2);
});

test("payments page: staff record a payment and are not offered to void one", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await owingReseller(request);
  await pay(request, resellerId, 100, [[orders[0], 100]]);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const { refused } = watch(page);
  const { rows, record, form } = await paymentsPage(page, request, resellerId);
  await expect(rows).toHaveCount(1);
  await expect(page.getByRole("button", { name: "Void" })).toHaveCount(0);
  await record.click();
  await form.getByLabel("Amount").fill("50");
  await form.getByLabel("Paid by").selectOption("Cash");
  await save(form);
  await expect(rows).toHaveCount(2);
  await expect(rows.first()).toContainText("₱50.00 for order #1");
  expect(refused).toEqual([]);
});

test("payments page: 50 at a time, the newest first, and an order with more than it lists says where they are", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await owingReseller(request);
  for (let i = 1; i <= 51; i++) await pay(request, resellerId, i, [[orders[0], i > 48 ? 1 : i / 4]]);
  const page = await signedIn(browser, baseURL!);
  const { rows } = await paymentsPage(page, request, resellerId);
  await expect(rows).toHaveCount(50);
  await expect(rows.first()).toContainText("₱51.00");
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(rows).toHaveCount(51);
  await expect(rows.last()).toContainText("₱1.00");

  await page.goto(`/orders/${orders[0]}`);
  const onOrder = page.getByRole("region", { name: "Payments" });
  await expect(onOrder.getByRole("listitem")).toHaveCount(50);
  await expect(onOrder).toContainText("Older payments are on the payments page of Aling Rosa.");
  await onOrder.getByRole("link", { name: "the payments page of Aling Rosa" }).click();
  await expect(page).toHaveURL(new RegExp(`/resellers/${resellerId}/payments$`));
});

test("payments page: an API of before payments, a reseller who is not there and a failed load each say so, and offer nothing", async ({ browser, baseURL, request }) => {
  const { resellerId } = await owingReseller(request);
  const page = await signedIn(browser, baseURL!);
  const { record, rows } = await paymentsPage(page, request, 999999);
  const notThere = page.getByText("Payments are not available yet, or this record no longer exists. Reload and try again.");
  await expect(notThere).toBeVisible();
  await expect(record).toHaveCount(0);

  await page.route(/\/receivable$/, (route) => route.abort());
  await page.goto(`/resellers/${resellerId}/payments`);
  await expect(page.getByRole("main").getByText("Could not load payments, try again")).toBeVisible();
  await expect(record).toHaveCount(0);
  await page.unroute(/\/receivable$/);
  await page.getByRole("button", { name: "Try again" }).click();
  await expect(record).toBeVisible();

  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  await page.reload();
  await expect(notThere).toBeVisible();
  await expect(record).toHaveCount(0);
  await expect(rows).toHaveCount(0);
});

for (const [what, wide] of [["ordinary words", false], ["a name, a reference, a note and a reason without a space", true]] as const) {
  test(`phone: the payments page, its dialogs and an order's payments fit 390 px with ${what}`, async ({ browser, baseURL, request }) => {
    const name = wide ? unbroken("W", 80) : "Aling Rosa";
    const [link] = await freshBusiness(request, { products: [["Tocino", "kg", 99_999_999.99]], resellers: [[name, "0917 123 4567"]] });
    await pinDay(request, SATURDAY_13_JUNE_2099);
    const orderId = await placeOrder(request, link, [["Tocino", 100]]);
    await confirmOrder(request, orderId);
    await deliverOrder(request, orderId);
    const resellerId = await resellerIdOf(request, name);
    const typed = (letter: string, length: number) => (wide ? unbroken(letter, length) : "Seen by Nena");
    for (const [amount, part] of [[8_999_999_999.99, 8_999_999_999], [1, 1]]) {
      await pay(request, resellerId, amount, [[orderId, part]], { reference: typed("M", 60), note: typed("W", 200) });
    }
    const page = await signedIn(browser, baseURL!, PHONE);
    const { balance, rows, record, form, useCredit } = await paymentsPage(page, request, resellerId);
    await expect(rows).toHaveCount(2);
    await expectInView(balance, "the balance");
    await expect(useCredit).toHaveCount(1);
    await expectInView(useCredit, "Use credit");
    await expectFits(page, "the payments page");
    await useCredit.click();
    await expect(rows.nth(1)).toContainText("₱0.99 for order #1, credit used");
    await expectFits(page, "the payments page with credit used");
    await record.click();
    await form.getByLabel("Amount").fill("9999999999.99");
    await expectDialogFits(page, form, "Record payment");
    await form.getByRole("button", { name: "Cancel" }).click();
    await rows.first().getByRole("button", { name: "Void" }).click();
    const dialog = page.getByRole("dialog", { name: "Void the payment of ₱1.00?" });
    await dialog.getByLabel("Reason").fill(typed("W", 200));
    await expectDialogFits(page, dialog, "Void the payment");
    await save(dialog, "Void payment");
    await expect(rows.first().locator("del")).toBeVisible();
    await expectInView(rows.nth(1).getByRole("button", { name: "Void" }), "Void");
    await expectFits(page, "the payments page with a voided one");
    await shot(page, `payments-phone-page-${wide}`);
    await page.goto(`/orders/${orderId}`);
    await expect(page.getByRole("region", { name: "Payments" }).getByRole("listitem")).toHaveCount(2);
    await expectFits(page, "an order with its payments");
    await shot(page, `payments-phone-of-order-${wide}`);
  });
}

test("resellers: the list says how each one stands and leads to the payments, and a block keeps both what is owed and the last order", async ({ browser, baseURL, request }) => {
  const seed: Seed = { ...CALENDAR_SEED, resellers: [["Aling Rosa", "0917 123 4567"], ["Ka Bert", "0918 123 4567"], ["Mang Tonyo", "0919 123 4567"]] };
  const [link] = await freshBusiness(request, seed);
  await pinDay(request, SATURDAY_13_JUNE_2099);
  const orderId = await placeOrder(request, link, TEN_PACKS);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  const resellerId = await resellerIdOf(request, "Aling Rosa");
  await pay(request, resellerId, 200, [[orderId, 200]]);
  await pay(request, await resellerIdOf(request, "Ka Bert"), 75.5, []);
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  await page.goto("/resellers");
  const row = (name: string) => page.getByRole("table").getByRole("row", { name });
  await expect(row("Aling Rosa").getByText("Owes ₱1,000.00", { exact: true })).toBeVisible();
  await expect(row("Ka Bert").getByText("In credit ₱75.50", { exact: true })).toBeVisible();
  await expect(row("Mang Tonyo").getByText("Settled", { exact: true })).toBeVisible();
  await shot(page, "payments-resellers");

  const lastOrder = (await row("Aling Rosa").getByRole("cell").nth(5).innerText()).trim();
  expect(lastOrder).not.toBe("No orders yet");
  await row("Aling Rosa").getByRole("button", { name: "Block" }).click();
  await page.getByRole("dialog", { name: "Block Aling Rosa?" }).getByRole("button", { name: "Block" }).click();
  await expect(row("Aling Rosa").getByText("Blocked")).toBeVisible();
  await expect(row("Aling Rosa").getByText("Owes ₱1,000.00", { exact: true })).toBeVisible();
  await expect(row("Aling Rosa").getByRole("cell").nth(5)).toHaveText(lastOrder);

  // Who is blocked can still pay.
  await row("Aling Rosa").getByRole("link", { name: "Payments" }).click();
  await expect(page).toHaveURL(new RegExp(`/resellers/${resellerId}/payments$`));
  await expect(page.getByRole("heading", { name: "Payments of Aling Rosa", level: 1 })).toBeVisible();
});

test("resellers: staff see how each one stands and the way to the payments, and an API of before them shows neither", async ({ browser, baseURL, request }) => {
  await owingReseller(request);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  const row = page.getByRole("table").getByRole("row", { name: "Aling Rosa" });
  await expect(row.getByText("Owes ₱1,840.00", { exact: true })).toBeVisible();
  await expect(row.getByRole("link", { name: "Payments" })).toBeVisible();

  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  await page.reload();
  await expect(row).toBeVisible();
  await expect(row.getByText(/Owes|Settled|In credit/)).toHaveCount(0);
  await expect(row.getByRole("link", { name: "Payments" })).toHaveCount(0);
});

test("phone: Resellers fits 390 px with the largest balance and the link to the payments", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, { products: [["Tocino", "kg", 99_999_999.99]], resellers: [["Aling Rosa", "0917 123 4567"]] });
  await pinDay(request, SATURDAY_13_JUNE_2099);
  const orderId = await placeOrder(request, link, [["Tocino", 100]]);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/resellers");
  const card = page.getByRole("listitem").filter({ hasText: "Aling Rosa" });
  await expect(card.getByText("Owes ₱9,999,999,999.00")).toBeVisible();
  await expectInView(card.getByRole("link", { name: "Payments" }), "Payments");
  await expectFits(page, "Resellers with a balance");
  await shot(page, "payments-phone-resellers");
});

/** A statement on screen, for June 2099 unless a period is given. */
async function statementOf(page: Page, resellerId: number, from = "2099-06-01", to = "2099-06-30") {
  await page.goto(`/resellers/${resellerId}/statement`);
  await typePeriod(page, from, to);
  await page.getByRole("button", { name: "Show", exact: true }).click();
  const main = page.getByRole("main");
  await expect(main.getByText(formatPeriod(from))).toBeVisible();
  return {
    main,
    orders: main.getByRole("table", { name: "Delivered orders" }).locator("tbody tr"),
    payments: main.getByRole("table", { name: "Payments in this period" }).locator("tbody tr"),
    fact: (term: string) => main.locator("dl > div").filter({ has: page.locator("dt", { hasText: new RegExp(`^${term}$`) }) }).getByRole("definition"),
  };
}
/** How the statement says when its period starts: "Mon, 1 Jun 2099 to". */
const formatPeriod = (from: string) => `${new Date(`${from}T00:00:00Z`).toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short", year: "numeric", timeZone: "UTC" })} to`;

test("statement: what is paid and left of each order, the payments of the period without a voided one, and how the reseller stands now, also on paper", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await owingReseller(request);
  await pay(request, resellerId, 1500, [[orders[0], 1200], [orders[1], 100]], { method: "gcash", reference: "GC-77" });
  await pay(request, resellerId, 40, [[orders[1], 40]], { paidOn: "2099-05-31" });
  const mistake = await pay(request, resellerId, 500, [[orders[1], 500]]);
  expect((await request.post(`${API}/payments/${mistake}/void`, { headers: OWNER, data: { reason: "Typed twice" } })).status()).toBe(200);
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  const { main, orders: rows, payments, fact } = await statementOf(page, resellerId);
  for (const media of ["screen", "print"] as const) {
    await page.emulateMedia({ media });
    await expect(rows).toHaveCount(2);
    await expect(rows.nth(0).getByRole("cell")).toHaveText(["Sun, 14 Jun 2099", "#1", "₱1,200.00", "₱1,200.00", "₱0.00"]);
    await expect(rows.nth(1).getByRole("cell")).toHaveText(["Sun, 14 Jun 2099", "#2", "₱640.00", "₱140.00", "₱500.00"]);
    await expect(payments).toHaveCount(1);
    await expect(payments.first().getByRole("cell")).toHaveText(["Sat, 13 Jun 2099", "GCash", "GC-77", "₱1,500.00"]);
    await expect(fact("Delivered")).toHaveText("₱1,840.00");
    await expect(fact("Paid")).toHaveText("₱1,340.00");
    await expect(fact("Unpaid")).toHaveText("₱500.00");
    await expect(fact("Owed now, for all deliveries")).toHaveText("₱500.00");
    await expect(fact("Credit now")).toHaveText("₱200.00");
    await expect(main.getByText("Typed twice")).toHaveCount(0);
    await expect(main.getByText(NOT_FOR_INPUT_TAX)).toBeVisible();
    await shot(page, `payments-statement-${media}`);
  }
  await page.emulateMedia({ media: "screen" });

  // A period with no delivery can have a payment.
  const may = await statementOf(page, resellerId, "2099-05-01", "2099-05-31");
  await expect(may.main.getByText("No delivered orders in this period.")).toBeVisible();
  await expect(may.payments.first().getByRole("cell")).toHaveText(["Sun, 31 May 2099", "Cash", "", "₱40.00"]);
});

// B-E3: what a person typed is text wherever it is shown, on screen and on paper.
test("payments: markup and a formula in a reference, a note and a reason show as the characters typed on all three pages", async ({ browser, baseURL, request }) => {
  const { resellerId, orders } = await owingReseller(request);
  const [markup, formula] = ["<b>x</b>", "=1+1"];
  for (const [reference, note] of [[markup, formula], [formula, markup]]) {
    await pay(request, resellerId, 10, [[orders[0], 10]], { reference, note });
    const id = await pay(request, resellerId, 5, [[orders[0], 5]]);
    expect((await request.post(`${API}/payments/${id}/void`, { headers: OWNER, data: { reason: note } })).status()).toBe(200);
  }
  const page = await signedIn(browser, baseURL!);
  await pinDay(request, SATURDAY_13_JUNE_2099, page);
  const main = page.getByRole("main");
  const errors = failures(page);
  const typedAsText = async () => {
    await expect(main.locator("b")).toHaveCount(0);
    expect(errors).toEqual([]);
  };
  for (const path of [`/resellers/${resellerId}/payments`, `/orders/${orders[0]}`]) {
    await page.goto(path);
    const rows = main.getByRole("list", { name: "Payments" }).getByRole("listitem");
    await expect(rows).toHaveCount(4);
    for (const media of ["screen", "print"] as const) {
      await page.emulateMedia({ media });
      for (const typed of [markup, formula]) {
        await expect(rows.getByText(`Reference: ${typed}`, { exact: true })).toBeVisible();
        await expect(rows.getByText(`Note: ${typed}`, { exact: true })).toBeVisible();
        await expect(rows.filter({ hasText: /Voided .*: / }).filter({ hasText: typed })).toHaveCount(1);
      }
      await typedAsText();
    }
    await page.emulateMedia({ media: "screen" });
  }
  const { payments } = await statementOf(page, resellerId);
  for (const media of ["screen", "print"] as const) {
    await page.emulateMedia({ media });
    for (const typed of [markup, formula]) await expect(payments.getByRole("cell", { name: typed, exact: true })).toBeVisible();
    await typedAsText();
  }
});

test("phone: Statement fits 390 px with the largest amounts and a reference without a space", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, { products: [["Tocino", "kg", 99_999_999.99]], resellers: [["Aling Rosa", "0917 123 4567"]] });
  await pinDay(request, SATURDAY_13_JUNE_2099);
  const orderId = await placeOrder(request, link, [["Tocino", 100]]);
  await confirmOrder(request, orderId);
  await deliverOrder(request, orderId);
  const resellerId = await resellerIdOf(request, "Aling Rosa");
  await pay(request, resellerId, 9_999_999_999, [[orderId, 8_999_999_999]], { method: "bank_transfer", reference: unbroken("W", 60) });
  const page = await signedIn(browser, baseURL!, PHONE);
  const { payments, fact } = await statementOf(page, resellerId);
  await expect(payments).toHaveCount(1);
  await expectInView(fact("Owed now, for all deliveries"), "Owed now");
  await expectFits(page, "Statement with a payment");
  await shot(page, "payments-phone-statement");
});

// Online payments (plan PI17, C-E1): the business's own PayMongo account. The fake API takes a key for its form, and
// no key stands here: each is put together from its parts.
const KEY = ["sk", "test", "ofTheEndToEndTests"].join("_");
const LIVE_KEY = ["sk", "live", "ofTheEndToEndTests"].join("_");
const PUBLIC_KEY = ["pk", "test", "ofTheEndToEndTests"].join("_");

/** What PayMongo or the stored key is to the fake API from now on. */
async function online(request: APIRequestContext, data: { down?: boolean; unreadable?: boolean; silent?: boolean; channel?: string; minute?: boolean }) {
  expect((await request.post(`${API}/__online`, { data })).status()).toBe(204);
}
async function connectAccount(request: APIRequestContext, secretKey = KEY) {
  expect((await request.put(`${API}/settings/online-payments`, { headers: OWNER, data: { secretKey } })).status()).toBe(200);
}

/** The section of Settings. */
async function onlineSection(page: Page) {
  await page.goto("/settings");
  const section = page.getByRole("region", { name: "Online payments" });
  const disconnect = section.getByRole("button", { name: "Disconnect" });
  return { section, key: section.getByLabel("PayMongo secret key"), connect: section.getByRole("button", { name: "Connect", exact: true }), replace: section.getByRole("button", { name: "Replace key" }), disconnect };
}

test("online payments: the owner connects with a test key, which is not shown again, and reads what it can do and how to mend it", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  const { section, key, connect, replace, disconnect } = await onlineSection(page);
  await expect(section).toContainText("No PayMongo account is connected, so resellers cannot pay online.");
  await expect(section).toContainText("can act on the whole of it");
  await expect(section).toContainText("A PayMongo account of the type Individual has test keys only. Real payments need a registered business.");
  await expect(section).not.toContainText("switch the webhook on again");
  await expect(disconnect).toHaveCount(0);
  await expect(key).toHaveAttribute("type", "password");
  await expect(key).toHaveAttribute("autocomplete", "new-password");
  await shot(page, "online-payments-none");

  // By its form, the public key is refused before it is sent.
  const sent: string[] = [];
  page.on("request", (r) => r.method() === "PUT" && sent.push(new URL(r.url()).pathname));
  await key.fill(PUBLIC_KEY);
  await connect.click();
  await expect(section.getByText("This is the public key. Enter the secret key, which starts with sk_")).toBeVisible();
  await expect(key).toHaveAttribute("aria-invalid", "true");
  await expect(key).toHaveAccessibleDescription(/This is the public key/);
  expect(sent).toEqual([]);

  // A server that PayMongo does not answer keeps what there was.
  await online(request, { down: true });
  await key.fill(KEY);
  await connect.click();
  await expect(section.getByRole("alert")).toHaveText("PayMongo could not confirm this key. Nothing was changed. Try again.");
  await expect(key).toHaveAttribute("aria-invalid", "false");
  await expect(key).toHaveValue(KEY);

  await online(request, { down: false });
  await connect.click();
  await expect(section).toContainText(/Connected in test mode since \w{3}, \d+ \w+ \d{4}/);
  await expect(key).toHaveValue("");
  await expect(section.getByRole("alert")).toHaveCount(0);
  await expect(replace).toBeVisible();
  await expect(connect).toHaveCount(0);
  await expect(section).toContainText("no money moves and nothing is recorded");
  await expect(section).toContainText("switch the webhook on again in PayMongo, then press “Check now” on the order");
  await expect(section).toContainText("can be deleted there");
  await expect(section).toContainText("After a change to another PayMongo account, an order whose online payment was already started is paid another way.");
  await shot(page, "online-payments-connected");

  // The key is nowhere in the page, nor is it once the page is loaded again.
  expect(await page.content()).not.toContain(KEY);
  await page.reload();
  await expect(section).toContainText("Connected in test mode");
  await expect(key).toHaveValue("");
  expect(errors).toEqual([]);
});

test("online payments: the owner replaces the key, and disconnects behind a dialog; the audit log says both", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  await connectAccount(request);
  const page = await signedIn(browser, baseURL!);
  const { section, key, connect, replace, disconnect } = await onlineSection(page);
  await key.fill(LIVE_KEY);
  await replace.click();
  await expect(section).toContainText("Connected in live mode");
  await expect(key).toHaveValue("");

  await disconnect.click();
  const dialog = page.getByRole("dialog", { name: "Disconnect online payments?" });
  await expect(dialog).toContainText("Resellers can no longer start to pay an order online.");
  await shot(page, "online-payments-disconnect");
  await dialog.getByRole("button", { name: "Cancel" }).click();
  await expect(section).toContainText("Connected in live mode");
  await disconnect.click();
  await dialog.getByRole("button", { name: "Disconnect" }).click();
  await expect(dialog).toHaveCount(0);
  await expect(section).toContainText("No PayMongo account is connected");
  await expect(connect).toBeVisible();
  await expect(disconnect).toHaveCount(0);

  await page.goto("/audit-log");
  await expect(page.getByText("Disconnected online payments")).toBeVisible();
  await expect(page.getByText("Online payments: live mode → none")).toBeVisible();
  await expect(page.getByText("Online payments: test mode → live mode")).toBeVisible();
});

test("online payments: a stored key that can no longer be read says to connect again, and can be ended too", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  await connectAccount(request);
  await online(request, { unreadable: true });
  const page = await signedIn(browser, baseURL!);
  const { section, key, connect, disconnect } = await onlineSection(page);
  await expect(section).toContainText("The stored key can no longer be read");
  await expect(disconnect).toBeVisible();
  await key.fill(KEY);
  await connect.click();
  await expect(section).toContainText("Connected in test mode");
});

test("online payments: a key that was typed is gone when the page is left", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  const page = await signedIn(browser, baseURL!);
  const { key } = await onlineSection(page);
  await key.fill(KEY);
  await page.getByRole("link", { name: "Products", exact: true }).click();
  await expect(page).toHaveURL(/\/products$/);
  await page.goBack();
  await expect(page).toHaveURL(/\/settings$/);
  await expect(key).toBeVisible();
  await expect(key).toHaveValue("");
});

test("online payments: what was said of a refused key is gone with it when the page is left", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  const page = await signedIn(browser, baseURL!);
  const { section, key, connect } = await onlineSection(page);
  await key.fill(PUBLIC_KEY);
  await connect.click();
  await expect(section).toContainText("This is the public key");
  await toProducts(page);
  await page.goBack();
  await expect(page).toHaveURL(/\/settings$/);
  await expect(key).toBeVisible();
  await expect(key).toHaveValue("");
  await expect(section).not.toContainText("This is the public key");
});

test("online payments: staff see nothing of the account and ask for nothing, and an API of before it says to reload", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  const page = await signedIn(browser, baseURL!);
  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  expect((await request.get(`${API}/settings/online-payments`, { headers: OWNER })).status()).toBe(403);
  const { asked } = watch(page);
  const { section, key } = await onlineSection(page);
  await expect(page.getByText("Only the owner can open this page")).toBeVisible();
  await expect(section).toHaveCount(0);
  expect(asked).toEqual([]);

  expect((await request.post(`${API}/__role`, { data: { role: "owner" } })).status()).toBe(204);
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  await page.goto("/settings");
  await expect(section).toContainText("Online payments are not available yet. Reload and try again.");
  await expect(key).toHaveCount(0);
});

test("phone: online payments on Settings and the dialog to end them fit 390 px", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  const page = await signedIn(browser, baseURL!, PHONE);
  const { section, key, connect, replace, disconnect } = await onlineSection(page);
  await key.fill(PUBLIC_KEY);
  await connect.click();
  await expect(section.getByText("This is the public key.")).toBeVisible();
  await expectInView(key, "the key");
  await expectInView(connect, "Connect");
  await expectFits(page, "Settings with no account");
  await key.fill(KEY);
  await connect.click();
  await expect(section).toContainText("Connected in test mode");
  await expectInView(replace, "Replace key");
  await expectInView(disconnect, "Disconnect");
  await expectFits(page, "Settings with an account");
  await shot(page, "online-payments-phone");
  await disconnect.click();
  await expectDialogFits(page, page.getByRole("dialog", { name: "Disconnect online payments?" }), "Disconnect online payments");
});

// Paying an order online (plan PI17, C-E2), from the reseller's link and on a page of the fake API that stands for
// PayMongo's. The order is the ₱1,200.00 one of confirmedOrder.

/** The order's page as its reseller opens it, on a phone with JavaScript off. */
async function resellerPage(browser: Browser): Promise<Page> {
  return (await browser.newContext({ javaScriptEnabled: false, viewport: { width: PHONE, height: 844 } })).newPage();
}
const payButton = (page: Page) => page.getByRole("button", { name: /^Pay ₱/ });

/** What the reseller does from the order's page to the page they come back to. */
async function payOnline(page: Page) {
  await payButton(page).click();
  await expect(page.getByRole("heading", { name: "A page for PayMongo's" })).toBeVisible();
  await expect(page.getByText("₱1200.00")).toBeVisible();
  await page.getByRole("button", { name: "Pay with QR Ph" }).click();
  await expect(page).toHaveURL(/\/order\/payment-return$/);
  await expect(page.getByRole("heading", { name: "To see your order, open the link your supplier sent you." })).toBeVisible();
}
/** What an opened order says of an online payment. */
const onlineOf = (page: Page) => page.getByRole("region", { name: "Online payment", exact: true });

test("online payments: with JavaScript off a reseller pays an order, and reads Paid when the link is opened again; its owner sees how it was paid", async ({ browser, baseURL, request }) => {
  const { link, orderId } = await confirmedOrder(request);
  const reseller = await resellerPage(browser);
  await reseller.goto(`${link}/orders/${orderId}`);
  await expect(reseller.getByRole("heading", { name: /#1/ })).toBeVisible();
  await expect(payButton(reseller)).toHaveCount(0);

  await connectAccount(request, LIVE_KEY);
  await reseller.reload();
  await expect(payButton(reseller)).toHaveText("Pay ₱1,200.00 online");
  await expect(reseller.getByText("You pay by QR Ph, from GCash, Maya or your bank's app.")).toBeVisible();
  await expectInView(payButton(reseller), "Pay");
  await expectFits(reseller, "the order with its button to pay");
  await shot(reseller, "online-payments-reseller");
  await payOnline(reseller);
  await expectFits(reseller, "the page a payer comes back to");
  await shot(reseller, "online-payments-return");
  await reseller.goto(`${link}/orders/${orderId}`);
  await expect(reseller.getByText("Paid", { exact: true })).toBeVisible();
  await expect(payButton(reseller)).toHaveCount(0);
  await shot(reseller, "online-payments-reseller-paid");

  const page = await signedIn(browser, baseURL!);
  await page.goto(`/orders/${orderId}`);
  await expect(page.getByText("Paid", { exact: true }).first()).toBeVisible();
  const payment = page.getByRole("region", { name: "Payments" }).getByRole("listitem");
  await expect(payment).toHaveCount(1);
  await expect(payment).toContainText("₱1,200.00 · Paid online (QR Ph)");
  await expect(payment).not.toContainText(" by ");
  await expect(onlineOf(page)).toHaveCount(0);

  // To void it takes nothing back at PayMongo, and the dialog says so.
  await page.goto(`/resellers/${await resellerIdOf(request, "Aling Rosa")}/payments`);
  await page.getByRole("button", { name: "Void" }).click();
  const dialog = page.getByRole("dialog", { name: "Void the payment of ₱1,200.00?" });
  await expect(dialog).toContainText("This does not refund the money at PayMongo.");
  await shot(page, "online-payments-void");
});

test("online payments: of a payment a person recorded, the void dialog says nothing of PayMongo", async ({ browser, baseURL, request }) => {
  const { orderId } = await confirmedOrder(request);
  const resellerId = await resellerIdOf(request, "Aling Rosa");
  await pay(request, resellerId, 1200, [[orderId, 1200]]);
  const page = await signedIn(browser, baseURL!);
  const { rows } = await paymentsPage(page, request, resellerId);
  await rows.getByRole("button", { name: "Void" }).click();
  const dialog = page.getByRole("dialog", { name: "Void the payment of ₱1,200.00?" });
  await expect(dialog).toContainText("This cannot be undone.");
  await expect(dialog).not.toContainText("PayMongo");
});

test("online payments: while PayMongo is down the order page says so, and ordering works", async ({ browser, request }) => {
  const { link, orderId } = await confirmedOrder(request);
  await connectAccount(request, LIVE_KEY);
  await online(request, { down: true });
  const reseller = await resellerPage(browser);
  await reseller.goto(`${link}/orders/${orderId}`);
  await payButton(reseller).click();
  await expect(reseller.getByText("Online payment is not available right now")).toBeVisible();
  await expect(reseller.getByRole("heading", { name: /#1/ })).toBeVisible();
  await shot(reseller, "online-payments-down");

  await reseller.goto(link);
  await reseller.getByLabel("Quantity of Longganisa Hamonado").fill("3");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: /#2/ })).toBeVisible();
});

test("online payments: markup in how it was paid is shown as text", async ({ browser, baseURL, request }) => {
  const { link, orderId } = await confirmedOrder(request);
  await connectAccount(request, LIVE_KEY);
  await online(request, { channel: "<b>x</b>" });
  const reseller = await resellerPage(browser);
  await reseller.goto(`${link}/orders/${orderId}`);
  await payOnline(reseller);
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/orders/${orderId}`);
  const payment = page.getByRole("region", { name: "Payments" }).getByRole("listitem");
  await expect(payment).toContainText("Paid online (<b>x</b>)");
  await expect(payment.locator("b")).toHaveCount(0);
});

test("online payments: with a test key the button says so, nothing is recorded, and the owner's order says what came", async ({ browser, baseURL, request }) => {
  const { link, orderId } = await confirmedOrder(request);
  await connectAccount(request);
  const reseller = await resellerPage(browser);
  await reseller.goto(`${link}/orders/${orderId}`);
  await expect(payButton(reseller)).toHaveText("Pay ₱1,200.00 online (test mode: no money moves)");
  await payOnline(reseller);
  await reseller.goto(`${link}/orders/${orderId}`);
  await expect(payButton(reseller)).toBeVisible();
  await expect(reseller.getByText("Paid", { exact: true })).toHaveCount(0);
  expect(await paymentsOf(request)).toEqual([]);

  const page = await signedIn(browser, baseURL!);
  await page.goto(`/orders/${orderId}`);
  await expect(onlineOf(page)).toContainText(/Test payment of ₱1,200\.00 came, started .+\. No money moved and nothing was recorded\./);
  await expect(onlineOf(page).getByRole("button")).toHaveCount(0);
});

test("online payments: a payment that no event told of is awaited on both pages, until staff press Check now", async ({ browser, baseURL, request }) => {
  const { link, orderId } = await confirmedOrder(request);
  await connectAccount(request, LIVE_KEY);
  await online(request, { silent: true });
  const reseller = await resellerPage(browser);
  await reseller.goto(`${link}/orders/${orderId}`);
  await payButton(reseller).click();
  await expect(reseller.getByRole("heading", { name: "A page for PayMongo's" })).toBeVisible();

  expect((await request.post(`${API}/__role`, { data: { role: "staff" } })).status()).toBe(204);
  const page = await signedIn(browser, baseURL!, PHONE);
  const errors = failures(page);
  await page.goto(`/orders/${orderId}`);
  const awaited = onlineOf(page);
  const check = awaited.getByRole("button", { name: "Check now" });
  const said = awaited.getByRole("status");
  await expect(awaited).toContainText(/Online payment of ₱1,200\.00 started .+, not confirmed/);
  await check.click();
  await expect(said).toHaveText("PayMongo was asked less than a minute ago. Try again shortly.");
  await expectInView(check, "Check now");
  await expectFits(page, "an order whose online payment is awaited");
  await shot(page, "online-payments-awaited");

  await online(request, { minute: true });
  await check.click();
  await expect(said).toHaveText("PayMongo was asked just now: not paid yet");
  await online(request, { minute: true, down: true });
  await check.click();
  await expect(said).toHaveText("PayMongo did not answer. Try again.");

  await online(request, { down: false });
  await reseller.getByRole("button", { name: "Pay with QR Ph" }).click();
  await reseller.goto(`${link}/orders/${orderId}`);
  await expect(reseller.getByText("If you have paid, it shows here within a few minutes.")).toBeVisible();
  await expect(reseller.getByText("Paid", { exact: true })).toHaveCount(0);

  await online(request, { minute: true });
  await check.click();
  await expect(said).toHaveText("No online payment is awaited any more");
  await expect(check).toHaveCount(0);
  await expect(page.getByRole("region", { name: "Payments" }).getByRole("listitem")).toContainText("Paid online (QR Ph)");
  await expectFits(page, "an order that was paid online");
  expect(errors).toEqual([]);

  await reseller.reload();
  await expect(reseller.getByText("Paid", { exact: true })).toBeVisible();
});

/** An order whose payment was started, opened by its owner, who can have PayMongo asked for it; and its payer's page. */
async function askedFor(browser: Browser, baseURL: string, request: APIRequestContext) {
  const { link, orderId } = await confirmedOrder(request);
  await connectAccount(request, LIVE_KEY);
  const payer = await resellerPage(browser);
  await payer.goto(`${link}/orders/${orderId}`);
  await payButton(payer).click();
  await expect(payer.getByRole("heading", { name: "A page for PayMongo's" })).toBeVisible();
  await online(request, { minute: true });
  const page = await signedIn(browser, baseURL);
  await page.goto(`/orders/${orderId}`);
  return { payer, page, orderId, check: onlineOf(page).getByRole("button", { name: "Check now" }) };
}
async function toProducts(page: Page) {
  await page.getByRole("link", { name: "Products", exact: true }).click();
  await expect(page).toHaveURL(/\/products$/);
}

test("online payments: what was said of a check is gone when the order is left, and it is paid by the time it is come back to", async ({ browser, baseURL, request }) => {
  const { payer, page, check } = await askedFor(browser, baseURL!, request);
  await check.click();
  await expect(onlineOf(page).getByRole("status")).toHaveText("PayMongo was asked just now: not paid yet");
  await toProducts(page);
  await payer.getByRole("button", { name: "Pay with QR Ph" }).click();
  await expect(payer.getByText("To see your order, open the link your supplier sent you.")).toBeVisible();
  await page.goBack();
  await expect(page.getByRole("region", { name: "Payments" }).getByRole("listitem")).toContainText("Paid online (QR Ph)");
  await expect(onlineOf(page)).toHaveCount(0);
});

test("online payments: what was said of a check is gone once the same open page shows the order delivered, and paid meanwhile", async ({ browser, baseURL, request }) => {
  const { payer, page, check } = await askedFor(browser, baseURL!, request);
  await check.click();
  await expect(onlineOf(page).getByRole("status")).toHaveText("PayMongo was asked just now: not paid yet");
  await payer.getByRole("button", { name: "Pay with QR Ph" }).click();
  await expect(payer.getByText("To see your order, open the link your supplier sent you.")).toBeVisible();
  await page.getByRole("button", { name: "Deliver", exact: true }).click();
  await deliverDialog(page, 1).getByRole("button", { name: "Deliver", exact: true }).click();
  await expect(page.getByRole("region", { name: "Payments" }).getByRole("listitem")).toContainText("Paid online (QR Ph)");
  await expect(onlineOf(page)).toHaveCount(0);
});

test("online payments: what a check is answered after its order was left is not said when it is come back to", async ({ browser, baseURL, request }) => {
  const { page, orderId, check } = await askedFor(browser, baseURL!, request);
  const asked = /\/online-payment\/check$/;
  const release = await holdAnswer(page, "POST", asked);
  await check.click();
  await toProducts(page);
  await letIn(page, asked, release);
  await page.goBack();
  await expect(page).toHaveURL(new RegExp(`/orders/${orderId}$`));
  await expect(check).toBeEnabled();
  await expect(onlineOf(page).getByRole("status")).toHaveText("");
});

test("online payments: a reseller who opens the order again has it asked for, and reads Paid at once", async ({ browser, request }) => {
  const { link, orderId } = await confirmedOrder(request);
  await connectAccount(request, LIVE_KEY);
  await online(request, { silent: true });
  const reseller = await resellerPage(browser);
  await reseller.goto(`${link}/orders/${orderId}`);
  await payOnline(reseller);
  await online(request, { minute: true });
  await reseller.goto(`${link}/orders/${orderId}`);
  await expect(reseller.getByText("Paid", { exact: true })).toBeVisible();
  await expect(reseller.getByText("If you have paid")).toHaveCount(0);
});

// The anti-slop audit applied to the screens (plan anti-slop-ui). These tests read what the browser computed, its
// styles and its boxes, and never the text of a stylesheet.

/** An owner of a business with an order to confirm, so that Orders in the bar has its count. */
async function barWithCount(browser: Browser, baseURL: string, width: number, path: string) {
  const page = await signedIn(browser, baseURL, width);
  await page.goto(path);
  const nav = page.getByRole("navigation", { name: "Dashboard" });
  await expect(nav.getByRole("link", { name: "Orders, 1 to confirm" })).toBeAttached();
  await expect(nav.getByRole("link")).toHaveCount(12);
  return { page, nav };
}

const boxOf = async (what: Locator) => (await what.boundingBox())!;

test("navigation: Sign out is beside the business name and the links are under it, the day's work first and the rest apart and smaller", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  for (const width of [900, 1100, 1280]) {
    const { page, nav } = await barWithCount(browser, baseURL!, width, "/orders");
    const signOut = await boxOf(page.getByRole("button", { name: "Sign out" }));
    const name = await boxOf(page.getByRole("banner").getByText("Nena's Longganisa"));
    const middle = name.y + name.height / 2;
    expect(middle, `the name is above Sign out at ${width} px`).toBeGreaterThan(signOut.y);
    expect(middle, `the name is under Sign out at ${width} px`).toBeLessThan(signOut.y + signOut.height);
    const links = await Promise.all((await nav.getByRole("link").all()).map(boxOf));
    for (const link of links) expect(link.y, `a link is beside Sign out at ${width} px`).toBeGreaterThanOrEqual(signOut.y + signOut.height);

    const sizeOf = (label: string) => nav.getByRole("link", { name: label, exact: true }).evaluate((el) => parseFloat(getComputedStyle(el).fontSize));
    expect(await sizeOf("Settings"), `Settings at ${width} px`).toBeLessThan(await sizeOf("Stock"));
    if (width === 1280) {
      expect(new Set(links.map(({ y }) => y)).size, "rows of links at 1280 px").toBe(1);
      const gap = (i: number) => links[i].x - (links[i - 1].x + links[i - 1].width);
      expect(gap(8), "the room between Stock and Settings").toBeGreaterThan(gap(7) + 8);
    }
    await page.context().close();
  }
});

test("phone: the link of the page that is open is in view in the navigation", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  for (const [path, label] of [["/reports", "Reports"], ["/settings", "Settings"]]) {
    const { page, nav } = await barWithCount(browser, baseURL!, PHONE, path);
    const current = nav.getByRole("link", { name: label, exact: true });
    await expect(current).toHaveAttribute("aria-current", "page");
    await expectInView(current, `the link to ${label}`);
    await expectFits(page, label);
    await page.context().close();
  }
});

/** What is drawn round a control, or its own ground when it has no line, against the first ground behind it. */
async function edgeContrast(control: Locator): Promise<number> {
  const { edge, behind } = await control.evaluate((el) => {
    const drawn = getComputedStyle(el);
    const lined = drawn.borderTopStyle !== "none" && parseFloat(drawn.borderTopWidth) > 0;
    let under = el.parentElement!;
    while (getComputedStyle(under).backgroundColor === "rgba(0, 0, 0, 0)") under = under.parentElement!;
    return { edge: lined ? drawn.borderTopColor : drawn.backgroundColor, behind: getComputedStyle(under).backgroundColor };
  });
  return contrast(edge, behind);
}

/** Fails with every control whose edge is under 3:1. */
async function expectEdges(controls: Record<string, Locator>) {
  const weak: string[] = [];
  for (const [what, control] of Object.entries(controls)) {
    await expect(control, what).toBeVisible();
    const ratio = await edgeContrast(control);
    if (ratio < 3) weak.push(`${what}: ${ratio.toFixed(2)}`);
  }
  expect.soft(weak, "controls with an edge under 3:1").toEqual([]);
}

test("the edges of the dashboard's controls are 3:1 or more against what is behind them", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  await expectEdges({
    "the search box": page.getByLabel("Search orders"),
    "a chip that is not pressed": page.getByRole("button", { name: /^Placed/ }),
    "an arrow of the date": page.getByRole("button", { name: "Next delivery day" }),
    "the date": page.getByLabel("Choose a delivery date"),
    "a secondary button": page.getByRole("button", { name: "Confirm", exact: true }).filter({ visible: true }),
  });
  await page.goto("/quotes/new");
  await expectEdges({
    "a select": page.getByLabel("Reseller", { exact: true }),
    "a quantity": page.getByLabel("Quantity of Tocino"),
    "a note": page.getByLabel("Note for the reseller (optional)"),
  });
  await page.goto("/settings");
  await expectEdges({
    "a text input": page.getByLabel("Business name"),
    "a day": page.getByRole("group", { name: "Delivery days" }).locator("label").first(),
  });
  await page.goto("/products");
  await page.getByRole("switch").filter({ visible: true }).first().click();
  await expectEdges({ "a switch that is off": page.getByRole("switch", { checked: false }).filter({ visible: true }) });
  await page.getByRole("button", { name: "₱120.00" }).click();
  await expectEdges({ "a price in its row": page.getByRole("row").getByRole("textbox") });
  await page.keyboard.press("Escape");
  await page.getByRole("button", { name: "Add product" }).click();
  await expectEdges({ "the box of a price": page.getByRole("dialog", { name: "Add product" }).getByLabel("Price").locator("..") });
});

test("the edges of the reseller's controls are 3:1 or more against what is behind them", async ({ page, request }) => {
  const { link } = await ordinaryPhoneBusiness(request);
  await page.goto(link);
  await expectEdges({
    "a quantity": page.getByLabel("Quantity of Tocino"),
    "the note": page.getByLabel("Note for your supplier (optional)"),
  });
});

/** Fails with every control that looks the same under the pointer, or held down, as at rest. */
async function expectAnswersPointer(page: Page, controls: Record<string, Locator>) {
  const look = (control: Locator) =>
    control.evaluate((el) => {
      const { color, backgroundColor, borderTopColor, borderBottomColor, textDecorationLine, textDecorationColor, textDecorationThickness } = getComputedStyle(el);
      return [color, backgroundColor, borderTopColor, borderBottomColor, textDecorationLine, textDecorationColor, textDecorationThickness].join(" ");
    });
  const same: string[] = [];
  for (const [what, control] of Object.entries(controls)) {
    await page.mouse.move(0, 0);
    await expect(control, what).toBeVisible();
    const rest = await look(control);
    await control.hover();
    if ((await look(control)) === rest) same.push(`${what}, hovered`);
    await page.mouse.down();
    if ((await look(control)) === rest) same.push(`${what}, held down`);
    await page.mouse.move(0, 0);
    await page.mouse.up();
  }
  expect(same, "controls that do not answer the pointer").toEqual([]);
}

test("the dashboard's controls look different under the pointer and held down", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/orders");
  const inRow = (name: string) => page.getByRole("button", { name, exact: true }).filter({ visible: true });
  await expectAnswersPointer(page, {
    "a secondary button": inRow("Confirm"),
    "a danger button": inRow("Cancel"),
    "a text button": page.getByRole("button", { name: "Sign out" }),
    "a chip": page.getByRole("button", { name: /^Placed/ }),
    "an arrow of the date": page.getByRole("button", { name: "Next delivery day" }),
    "a link of the navigation": page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Products" }),
  });
});

test("a day and a price to edit look different under the pointer and held down", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/settings");
  const day = page.getByRole("group", { name: "Delivery days" }).locator("label").first();
  await expectAnswersPointer(page, { "a day": day });
  await day.hover();
  const ground = () => day.evaluate((el) => getComputedStyle(el).backgroundColor);
  const hovered = await ground();
  await page.mouse.down();
  expect(await ground(), "a day's ground while it is held down").not.toBe(hovered);
  await page.mouse.up();
  await page.goto("/products");
  await expectAnswersPointer(page, { "a price": page.getByRole("button", { name: "₱120.00" }) });
});

test("a control that is disabled is barred, and does not answer the pointer", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const disabled = async (control: Locator) => {
    await expect(control).toBeEnabled();
    await control.evaluate((el) => ((el as HTMLInputElement | HTMLButtonElement).disabled = true));
    return control;
  };
  const styleOf = (control: Locator) =>
    control.evaluate((el) => {
      const { cursor, backgroundColor, borderTopColor, textDecorationColor } = getComputedStyle(el);
      return { cursor, look: [backgroundColor, borderTopColor, textDecorationColor].join(" ") };
    });
  const wrong: string[] = [];
  const expectBarred = async (what: string, control: Locator) => {
    await page.mouse.move(0, 0);
    const rest = await styleOf(control);
    if (rest.cursor !== "not-allowed") wrong.push(`${what}: ${rest.cursor}`);
    await control.hover({ force: true });
    if ((await styleOf(control)).look !== rest.look) wrong.push(`${what}: answers the pointer`);
  };
  await page.goto("/import");
  await expectBarred("a file input", await disabled(page.getByRole("region", { name: "Import products" }).getByLabel("Choose a CSV file")));
  await page.goto("/products");
  const active = await disabled(page.getByRole("switch").filter({ visible: true }).first());
  await expectBarred("a switch", active);
  await expectBarred("its label", active.locator(".."));
  await expectBarred("a secondary button", await disabled(page.getByRole("button", { name: "Search", exact: true })));
  await expectBarred("a main button", await disabled(page.getByRole("button", { name: "Add product" })));
  await expectBarred("a text button", await disabled(page.getByRole("button", { name: "Sign out" })));
  expect(wrong).toEqual([]);
});

test("the reseller's Cancel looks different under the pointer and held down", async ({ page, request }) => {
  const { link } = await ordinaryPhoneBusiness(request);
  await page.goto(link);
  await expectAnswersPointer(page, { Cancel: page.getByRole("button", { name: "Cancel" }) });
});

test("a main button that is a link can be read under the pointer", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/quotes");
  const add = page.getByRole("link", { name: "New quote" }).first();
  await add.hover();
  const { color, ground } = await add.evaluate((el) => ({ color: getComputedStyle(el).color, ground: getComputedStyle(el).backgroundColor }));
  expect(contrast(color, ground), `${color} on ${ground}`).toBeGreaterThanOrEqual(4.5);
});

test("the pointer says what can be pressed or chosen, and what cannot", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const cursorOf = (control: Locator) => control.evaluate((el) => getComputedStyle(el).cursor);
  const cursors: Record<string, string> = {};
  await page.goto("/import");
  const products = page.getByRole("region", { name: "Import products" });
  await expect(products.getByLabel("Choose a CSV file")).toBeEnabled();
  cursors["a file to choose"] = await cursorOf(products.getByLabel("Choose a CSV file"));
  cursors["a button"] = await cursorOf(products.getByRole("button", { name: "Download a template" }));
  cursors["a disabled button"] = await cursorOf(products.getByRole("button", { name: "Import", exact: true }));
  await page.goto("/quotes/new");
  cursors["a select"] = await cursorOf(page.getByLabel("Reseller", { exact: true }));
  await page.goto("/settings");
  const monday = page.getByRole("group", { name: "Delivery days" }).getByLabel("Mon");
  cursors["a checkbox"] = await cursorOf(monday);
  cursors["its label"] = await cursorOf(monday.locator(".."));
  expect(cursors).toEqual({
    "a file to choose": "pointer",
    "a button": "pointer",
    "a disabled button": "not-allowed",
    "a select": "pointer",
    "a checkbox": "pointer",
    "its label": "pointer",
  });
});

test("a dashboard page's title names its screen, and nothing of the business or of the address", async ({ browser, baseURL, request }) => {
  const { orderId } = await ordinaryPhoneBusiness(request);
  const settings = { name: "Nena's <b>House</b>", cutoff: "16:00", deliveryDays: [1, 2, 3, 4, 5, 6, 7] };
  expect((await request.put(`${API}/settings`, { headers: OWNER, data: settings })).status()).toBe(200);
  const page = await signedIn(browser, baseURL!);
  await page.clock.install();
  await page.goto("/price-tiers");
  await expect(page).toHaveTitle("Price tiers, county");
  await page.goto("/import");
  await expect(page).toHaveTitle("Import, county");

  const nav = page.getByRole("navigation", { name: "Dashboard" });
  await expect(nav.getByRole("link")).toHaveCount(12);
  for (const label of ["Orders", "Notifications", "Quotes", "Delivery reports", "Production run", "Resellers", "Products", "Stock", "Settings", "Staff", "Audit log", "Reports"]) {
    await nav.getByRole("link", { name: new RegExp(`^${label}`) }).click();
    await expect(page.getByRole("heading", { name: label, level: 1 })).toBeVisible();
    await expect(page).toHaveTitle(`${label}, county`);
  }

  await page.goto(`/orders/${orderId}`);
  await expect(page).toHaveTitle("Orders, county");
  await page.reload();
  await expect(page.getByRole("heading", { name: "Order #1" })).toBeVisible();
  await expect(page).toHaveTitle("Orders, county");

  expect((await request.post(`${API}/__role`, { data: { role: "none" } })).status()).toBe(204);
  await page.clock.runFor(31_000);
  await expect(page).toHaveURL(/\/setup$/);
  await expect(page).toHaveTitle("county");
});

test("the first load says Loading to a screen reader, and to nobody once the page shows", async ({ browser, baseURL, request }) => {
  await freshBusiness(request);
  const page = await signedIn(browser, baseURL!);
  const answer = await holdAnswer(page, "GET", /\/api\/me$/);
  await page.goto("/orders");
  const loading = page.getByRole("main").getByText("Loading", { exact: true });
  await expect(loading).toBeAttached();
  expect(await loading.evaluate((el) => el.closest("[aria-hidden]"))).toBeNull();
  const { width, height } = await boxOf(loading);
  expect(Math.max(width, height), "the size of the text in px").toBeLessThanOrEqual(1);

  answer();
  await expect(page.getByRole("heading", { name: "Orders", level: 1 })).toBeVisible();
  await expect(page.getByRole("heading", { name: "No orders yet" })).toBeVisible();
  await expect(loading).toHaveCount(0);
});

// Next streams a page with an id in its address into a hidden element, and takes what is in it from there. Read under
// the shell, the address left the shell of the server there beside the one that is drawn, with its links and its main.
test("a page with an id in its address is in the document once", async ({ browser, baseURL, request }) => {
  const { orderId } = await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/orders/${orderId}`);
  await expect(page.getByRole("heading", { name: "Order #1" })).toBeVisible();
  await expect(page.locator("main")).toHaveCount(1);
  await expect(page.locator("nav")).toHaveCount(1);
});

test("a keyboard user skips the links: the first Tab shows the way to the content, and Enter takes it", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const { page, nav } = await barWithCount(browser, baseURL!, 1280, "/orders");
  await expect(page.getByLabel("Search orders")).toBeVisible();
  const skip = page.getByRole("link", { name: "Skip to content" });
  const bottom = async () => {
    const box = await boxOf(skip);
    return box.y + box.height;
  };
  if (await skip.count()) expect(await bottom(), "the link before it is focused").toBeLessThanOrEqual(0);
  await page.keyboard.press("Tab");
  expect(await page.evaluate(() => document.activeElement?.textContent), "the first Tab").toBe("Skip to content");
  expect((await boxOf(skip)).y, "the top of the link").toBeGreaterThanOrEqual(0);
  await expectInView(skip, "the link");

  await page.keyboard.press("Enter");
  await page.keyboard.press("Tab");
  await expect(page.getByRole("main").locator(":focus")).toHaveCount(1);
  await expect(nav.locator(":focus")).toHaveCount(0);
});

test("Tab goes through the bar as it is read: Sign out, at the end of the first row, before the links", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const { page, nav } = await barWithCount(browser, baseURL!, 1280, "/orders");
  await page.keyboard.press("Tab");
  await page.keyboard.press("Tab");
  await expect(page.getByRole("button", { name: "Sign out" })).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(nav.getByRole("link").first()).toBeFocused();
});

/** Fails with every text drawn in capitals or tracked, and with every one of `sized` that is not 14 px. */
async function expectSentenceCase(sized: Record<string, Locator>, others: Record<string, Locator>) {
  const wrong: string[] = [];
  for (const [what, text] of Object.entries({ ...sized, ...others })) {
    await expect(text, what).toBeVisible();
    const drawn = await text.evaluate((el) => {
      const { textTransform, letterSpacing, fontSize } = getComputedStyle(el);
      return { textTransform, letterSpacing, fontSize };
    });
    if (drawn.textTransform !== "none" || drawn.letterSpacing !== "normal") wrong.push(`${what}: ${drawn.textTransform}, ${drawn.letterSpacing}`);
    if (what in sized && drawn.fontSize !== "14px") wrong.push(`${what}: ${drawn.fontSize}`);
  }
  expect.soft(wrong, "texts in capitals, tracked or not 14 px").toEqual([]);
}

test("labels, column headers, terms and badges are in sentence case, on the dashboard and on the reseller's pages", async ({ browser, baseURL, request }) => {
  const { link, orderId } = await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto(`/orders/${orderId}`);
  await expectSentenceCase(
    { "a column header": page.getByRole("columnheader", { name: "Product" }), "a fact's term": page.getByRole("term").filter({ hasText: "Delivery date" }) },
    { "a badge": page.getByText("Placed", { exact: true }) },
  );
  await page.goto("/settings");
  await expectSentenceCase({ "a form label": page.getByText("Business name", { exact: true }) }, {});

  await page.goto(link);
  await expectSentenceCase({ "the reseller's form label": page.getByText("Note for your supplier (optional)") }, { "the reseller's badge": page.getByText("Placed", { exact: true }) });
  await page.goto(`${link}/orders/${orderId}`);
  await expectSentenceCase({ "the reseller's column header": page.getByRole("columnheader", { name: "Product" }) }, {});
});

test("green is the main action, the current page and a checked box; what else can be done is ink, underlined", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const { page, nav } = await barWithCount(browser, baseURL!, 1280, "/orders");
  const drawn = (of: Locator, style: string) => of.evaluate((el, name) => getComputedStyle(el).getPropertyValue(name), style);
  const INK = "rgb(28, 25, 23)";
  const GREEN = "rgb(23, 107, 58)";
  const signOut = page.getByRole("button", { name: "Sign out" });
  const current = nav.getByRole("link", { name: "Orders, 1 to confirm" });
  const pressed = page.getByRole("button", { name: /^All/ });
  await expect(pressed).toHaveAttribute("aria-pressed", "true");
  const found: Record<string, string> = {
    "Sign out": await drawn(signOut, "color"),
    "its line": await drawn(signOut, "text-decoration-line"),
    "the current link": await drawn(current, "color"),
    "the line under it": await drawn(current, "border-bottom-color"),
    "a pressed chip": await drawn(pressed, "background-color"),
  };
  await page.goto("/resellers");
  const inRow = page.getByRole("row").getByRole("button", { name: "Link", exact: true });
  found["an action in a row"] = await drawn(inRow, "color");
  found["the line of an action in a row"] = await drawn(inRow, "text-decoration-line");
  found["the main button"] = await drawn(page.getByRole("button", { name: "Add reseller" }), "background-color");
  await page.goto("/settings");
  found["a checkbox"] = await drawn(page.getByRole("group", { name: "Delivery days" }).getByLabel("Mon"), "accent-color");
  expect(found).toEqual({
    "Sign out": INK,
    "its line": "underline",
    "the current link": INK,
    "the line under it": GREEN,
    "a pressed chip": INK,
    "an action in a row": INK,
    "the line of an action in a row": "underline",
    "the main button": GREEN,
    "a checkbox": GREEN,
  });
});

test("the hint under Pay is clear of the button", async ({ browser, request }) => {
  const { link, orderId } = await confirmedOrder(request);
  await connectAccount(request, LIVE_KEY);
  const page = await resellerPage(browser);
  await page.goto(`${link}/orders/${orderId}`);
  const button = await boxOf(payButton(page));
  const hint = await boxOf(page.getByText("You pay by QR Ph, from GCash, Maya or your bank's app."));
  expect(hint.y - (button.y + button.height), "the room between the button and the hint in px").toBeGreaterThanOrEqual(8);
});

const TAPE = { content: '""', width: "32px", height: "8px", colour: "rgb(217, 142, 4)" };

/** The strip over the top edge of a card, or null when it has none. */
function tapeOf(card: Locator): Promise<typeof TAPE | null> {
  return card.evaluate((el) => {
    const { content, width, height, backgroundColor } = getComputedStyle(el, "::before");
    return content === "none" ? null : { content, width, height, colour: backgroundColor };
  });
}

test("the parcel's tape is on an order and on its delivery, with JavaScript off for the reseller, and on nothing else", async ({ browser, baseURL, request }) => {
  const { link, orderId } = await ordinaryPhoneBusiness(request);
  const quoteId = await draftQuote(request);
  expect((await request.post(`${API}/quotes/${quoteId}/send`, { headers: OWNER })).status()).toBe(200);
  const taped: Record<string, typeof TAPE | null> = {};

  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  taped["the delivery"] = await tapeOf(reseller.locator("div", { has: reseller.getByText(/^Delivery on /) }).last());
  taped["a recent order"] = await tapeOf(reseller.getByRole("listitem").filter({ hasText: "#1" }).first());
  await reseller.goto(`${link}/orders/${orderId}`);
  taped["the reseller's order"] = await tapeOf(reseller.locator("div", { has: reseller.getByRole("heading", { name: "Order #1 placed" }) }));
  await reseller.goto(`${link}/quotes/${quoteId}`);
  taped["the reseller's quote"] = await tapeOf(reseller.locator("div", { has: reseller.getByRole("heading", { name: "Quote #Q1" }) }));

  const page = await signedIn(browser, baseURL!);
  await page.goto(`/orders/${orderId}`);
  await expect(page.getByRole("heading", { name: "Order #1" })).toBeVisible();
  taped["an order"] = await tapeOf(page.getByRole("complementary"));
  await page.goto(`/quotes/${quoteId}`);
  await expect(page.getByRole("heading", { name: "Quote #Q1" })).toBeVisible();
  taped["a quote"] = await tapeOf(page.getByRole("complementary"));
  await page.goto("/settings");
  await expect(page.getByLabel("Business name")).toBeVisible();
  taped["a card of Settings"] = await tapeOf(page.getByRole("region", { name: "Online payments" }));
  await page.setViewportSize({ width: PHONE, height: 900 });
  for (const [path, heading] of [["/orders", "Orders"], ["/products", "Products"]]) {
    await page.goto(path);
    await expect(page.getByRole("main").getByRole("listitem").first()).toBeVisible();
    taped[`a card of ${heading}`] = await tapeOf(page.getByRole("main").getByRole("listitem").first());
  }
  expect(taped).toEqual({
    "the delivery": TAPE,
    "a recent order": null,
    "the reseller's order": TAPE,
    "the reseller's quote": null,
    "an order": TAPE,
    "a quote": null,
    "a card of Settings": null,
    "a card of Orders": null,
    "a card of Products": null,
  });
});

// Notifications (plan PI19, D). The fake API writes one for each thing a reseller or a payer does, as the API does.

const navigation = (page: Page) => page.getByRole("navigation", { name: "Dashboard" });
const notificationsLink = (page: Page, name = "Notifications") => navigation(page).getByRole("link", { name, exact: true });

/** Everything the page says to a screen reader by itself from now on: what changes in a live region. */
async function announced(page: Page): Promise<() => Promise<string[]>> {
  await page.evaluate(() => {
    const said: string[] = [];
    (window as unknown as { said: string[] }).said = said;
    for (const region of document.querySelectorAll('[role="status"], [role="alert"], [aria-live]')) {
      new MutationObserver(() => said.push(region.textContent ?? "")).observe(region, { childList: true, subtree: true, characterData: true });
    }
  });
  return () => page.evaluate(() => (window as unknown as { said: string[] }).said);
}

const asMember = async (request: APIRequestContext, role: "owner" | "staff" | "none") => expect((await request.post(`${API}/__role`, { data: { role } })).status()).toBe(204);

// D-E1: one look at the bar is how a member learns of it. It is not read aloud every 30 seconds.
for (const role of ["owner", "staff"] as const) {
  for (const width of [1280, PHONE]) {
    test(`notifications: the link is second for ${role} at ${width} px, and counts an order within a poll without a word`, async ({ browser, baseURL, request }) => {
      const [link] = await freshBusiness(request, STAFF_SEED);
      await asMember(request, role);
      const page = await signedIn(browser, baseURL!, width);
      await page.clock.install();
      await page.goto("/orders");
      await expect(page.getByRole("heading", { name: /^No orders for / })).toBeVisible();
      await expect(navigation(page).getByRole("link").nth(1)).toHaveText("Notifications");
      await expect(notificationsLink(page)).toBeVisible();
      const said = await announced(page);

      await placeOrder(request, link, ORDINARY_LINES);
      await page.clock.runFor(31_000);
      const counted = notificationsLink(page, "Notifications, 1 unread");
      await expect(counted).toBeVisible();
      await expect(counted.locator("span")).toHaveText("1");
      await expect(navigation(page).getByRole("link", { name: "Orders, 1 to confirm" })).toBeVisible();
      if (width === PHONE) await expectInView(counted, "the link with its count");
      await expectFits(page, "Orders with a notification");
      await shot(page, `notifications-link-${role}-${width}`);

      // A read that fails leaves the number there.
      await page.route(/\/api\/notifications\/count$/, (route) => route.abort());
      await page.clock.runFor(31_000);
      await expect(counted).toBeVisible();
      expect(await said(), "what was announced").toEqual([]);
      await expect(page).toHaveTitle("Orders, county");
    });
  }
}

/** What the API holds, the newest first. */
const notificationsOf = async (request: APIRequestContext) => (await (await request.get(`${API}/notifications?limit=200`, { headers: OWNER })).json()).items as { id: number; kind: string; unread: boolean }[];

/** The member has read everything up to now. */
async function readAll(request: APIRequestContext) {
  const [newest] = await notificationsOf(request);
  expect((await request.post(`${API}/notifications/read`, { headers: OWNER, data: { upTo: newest.id } })).status()).toBe(204);
}

/** Each notification that is on the screen: a row of the table, or a card. */
const notices = (page: Page) => page.getByRole("main").locator("tbody tr, ul > li").filter({ visible: true });
/** Its text with what only a screen reader gets, on one line. */
const oneLine = async (what: Locator) => (await what.innerText()).replace(/\s+/g, " ").replace(" ,", ",").trim();

/** A quote that was sent to the first reseller. */
async function sentQuote(request: APIRequestContext): Promise<number> {
  const id = await draftQuote(request);
  expect((await request.post(`${API}/quotes/${id}/send`, { headers: OWNER })).status()).toBe(200);
  return id;
}

/** One of each of the six, on Saturday 13 June 2099 at 10:00, by what a reseller and a payer do. The first three are read. */
async function oneOfEach(browser: Browser, request: APIRequestContext, name: string): Promise<{ orderId: number; quoteId: number }> {
  const [link] = await freshBusiness(request, { ...CALENDAR_SEED, resellers: [[name, "0917 123 4567"]] });
  await connectAccount(request, LIVE_KEY);
  await pinDay(request, SATURDAY_13_JUNE_2099);
  const orderId = await placeOrder(request, link, TEN_PACKS);
  expect((await request.post(`${resellerApi(link)}/orders/${orderId}/cancel`)).status()).toBe(200);
  const accepted = await sentQuote(request);
  const ordered = await request.post(`${resellerApi(link)}/quotes/${accepted}/accept`, { data: { idempotencyKey: randomUUID() } });
  expect(ordered.status()).toBe(201);
  await readAll(request);
  const quoteId = await sentQuote(request);
  expect((await request.post(`${resellerApi(link)}/quotes/${quoteId}/decline`)).status()).toBe(200);
  const delivered = (await ordered.json()).id;
  await confirmOrder(request, delivered);
  await deliverOrder(request, delivered);
  await fileReport(request, delivered, [["Longganisa Hamonado", 8]], "Two short", link);
  const paid = await placeOrder(request, link, TEN_PACKS);
  await confirmOrder(request, paid);
  const payer = await resellerPage(browser);
  await payer.goto(`${link}/orders/${paid}`);
  await payOnline(payer);
  await payer.context().close();
  return { orderId, quoteId };
}

// D-E2: what each says, and where its link leads. A name that is markup is text (T27).
for (const width of [1280, PHONE]) {
  test(`notifications: one of each kind is said in a sentence that leads to the order or the quote, at ${width} px`, async ({ browser, baseURL, request }) => {
    const { orderId, quoteId } = await oneOfEach(browser, request, MARKUP);
    const page = await signedIn(browser, baseURL!, width);
    await pinDay(request, SATURDAY_13_JUNE_2099, page);
    const expectText = markupCheck(page);
    const errors = failures(page);
    await page.goto("/notifications");
    await expect(notices(page)).toHaveCount(7);
    const said = await Promise.all((await notices(page).all()).map(oneLine));
    const at = "Sat, 13 Jun 10:00";
    expect(said).toEqual([
      `New, An online payment came in for order #3 of ${MARKUP} ${at}`,
      `New, ${MARKUP} placed order #3 ${at}`,
      `New, ${MARKUP} reported a problem with the delivery of order #2 ${at}`,
      `New, ${MARKUP} declined quote #Q2 ${at}`,
      `${MARKUP} accepted quote #Q1, now order #2 ${at}`,
      `${MARKUP} cancelled order #1 ${at}`,
      `${MARKUP} placed order #1 ${at}`,
    ]);
    await expectText();
    await expect(page.getByText("Notifications stay here for 30 days.")).toBeVisible();
    await expect(page.getByText(/^Updated \d+ seconds? ago$/)).toBeVisible();
    await expectFits(page, "Notifications");
    await expect(page.getByRole("table")).toHaveCount(width === PHONE ? 0 : 1);
    if (width === 1280) {
      await expect(page.getByRole("columnheader")).toHaveText(["What happened", "When"]);
    } else {
      for (const link of await notices(page).getByRole("link").all()) expect((await boxOf(link)).height, "a link").toBeGreaterThanOrEqual(44);
    }
    await shot(page, `notifications-${width}`);

    await notices(page).filter({ hasText: "declined" }).getByRole("link", { name: "quote #Q2", exact: true }).click();
    await expect(page).toHaveURL(new RegExp(`/quotes/${quoteId}$`));
    await expect(page.getByRole("heading", { name: "Quote #Q2", level: 1 })).toBeVisible();
    await page.goBack();
    await notices(page).filter({ hasText: "cancelled" }).getByRole("link", { name: "order #1", exact: true }).click();
    await expect(page).toHaveURL(new RegExp(`/orders/${orderId}$`));
    await expect(page.getByRole("heading", { name: "Order #1", level: 1 })).toBeVisible();
    expect(errors).toEqual([]);
  });

  test(`notifications: with two branches each says at which, at ${width} px`, async ({ browser, baseURL, request }) => {
    const { link, cebu } = await twoBranches(request);
    await placeOrder(request, link, [["Longganisa Hamonado", 10]]);
    const reseller = await resellerIdOf(request, "Aling Rosa");
    expect((await request.put(`${API}/resellers/${reseller}/branch`, { headers: OWNER, data: { branchId: cebu } })).status()).toBe(200);
    await placeOrder(request, link, [["Longganisa Hamonado", 10]]);
    const page = await signedIn(browser, baseURL!, width);
    await page.goto("/notifications");
    await expect(notices(page)).toHaveCount(2);
    await expect(notices(page).nth(0)).toContainText("Cebu");
    await expect(notices(page).nth(1)).toContainText("Main");
    if (width === 1280) await expect(page.getByRole("columnheader")).toHaveText(["What happened", "When", "Branch"]);
    await expectFits(page, "Notifications of two branches");
    await shot(page, `notifications-branches-${width}`);
  });
}

test("notifications: fifty are shown, and Load more brings the one that is left", async ({ browser, baseURL, request }) => {
  await fiftyOneOrders(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/notifications");
  await expect(notices(page)).toHaveCount(50);
  await expect(notices(page).first()).toContainText("placed order #51");
  await expect(notificationsLink(page, "Notifications, 51 unread")).toBeVisible();
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(notices(page)).toHaveCount(51);
  await expect(notices(page).last()).toContainText("placed order #1");
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);
});

test("notifications: nothing yet says what will show here, and one that comes shows within a poll", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, STAFF_SEED);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.clock.install();
  await page.goto("/notifications");
  await expect(page.getByRole("heading", { name: "No notifications yet", level: 2 })).toBeVisible();
  await expect(page.getByText("When a reseller places or cancels an order, answers a quote or reports a delivery, or a payment comes in online, it shows here.")).toBeVisible();
  await expect(page.getByText("Notifications stay here for 30 days.")).toHaveCount(0);
  await expectFits(page, "Notifications with none");
  await shot(page, "notifications-none-390");
  await placeOrder(request, link, ORDINARY_LINES);
  await page.clock.runFor(31_000);
  await expect(notices(page)).toHaveCount(1);
  await expect(page.getByRole("heading", { name: "No notifications yet" })).toHaveCount(0);
});

test("notifications: a first read that fails says so in the list's place, never in a toast, and a later one leaves the rows", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.clock.install();
  const list = /\/api\/notifications\?/;
  await page.route(list, (route) => route.abort());
  await page.goto("/notifications");
  const failure = page.getByRole("main").getByText("Could not load notifications, try again", { exact: true });
  await expect(failure).toBeVisible();
  // Until the card of the email has its answer it says "Loading…", in a status of its own.
  await expect(emailSwitch(page)).toBeVisible();
  await expect(page.getByRole("main").getByRole("status")).toHaveText("Could not load notifications, try again");
  const said = await announced(page);
  await page.clock.runFor(61_000);
  await expect(failure).toBeVisible();
  await expect(page.getByText("Could not load notifications, try again")).toHaveCount(1);
  expect(await said(), "what was announced").toEqual([]);

  await page.unroute(list);
  await page.clock.runFor(31_000);
  await expect(notices(page)).toHaveCount(1);
  await expect(failure).toHaveCount(0);
  await page.route(list, (route) => route.abort());
  await page.clock.runFor(61_000);
  await expect(page.getByText("Could not refresh, retrying")).toBeVisible();
  await expect(notices(page)).toHaveCount(1);
});

test("notifications: a name as wide as a name can be breaks in its place, at 1280 and at 390 px", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, { ...CALENDAR_SEED, resellers: [[WIDE_NAME, "0917 123 4567"]] });
  await placeOrder(request, link, TEN_PACKS);
  for (const width of [1280, PHONE]) {
    const page = await signedIn(browser, baseURL!, width);
    await page.goto("/notifications");
    await expect(notices(page).getByRole("link", { name: "order #1" })).toBeVisible();
    await expectFits(page, `Notifications with a wide name at ${width} px`);
    await page.context().close();
  }
});

const markButton = (page: Page) => page.getByRole("button", { name: "Mark all as read", exact: true });
const isNew = (page: Page) => notices(page).filter({ hasText: "New" });
const READ = /\/api\/notifications\/read$/;
/** What the page sends when it marks. */
function marks(page: Page) {
  const sent: unknown[] = [];
  page.on("request", (r) => {
    if (READ.test(r.url())) sent.push(r.postDataJSON());
  });
  return sent;
}
/** What the notifications are to the fake API from now on. */
async function notified(request: APIRequestContext, data: { emailAvailable?: boolean; failSettings?: boolean; failRead?: boolean }) {
  expect((await request.post(`${API}/__notifications`, { data })).status()).toBe(204);
}

// D-E3: once, up to the newest on the screen (T31, T32).
for (const width of [1280, PHONE]) {
  test(`notifications: Mark all as read takes every New and the number away, once for two presses, at ${width} px`, async ({ browser, baseURL, request }) => {
    const { link } = await ordinaryPhoneBusiness(request);
    await placeOrder(request, link, ORDINARY_LINES);
    const [newest] = await notificationsOf(request);
    const page = await signedIn(browser, baseURL!, width);
    const sent = marks(page);
    await page.goto("/notifications");
    await expect(isNew(page)).toHaveCount(2);
    await expect(notificationsLink(page, "Notifications, 2 unread")).toBeVisible();
    await expectFits(page, "Notifications with the button");
    const [button, title] = [await boxOf(markButton(page)), await boxOf(page.getByRole("heading", { name: "Notifications", level: 1 }))];
    if (width === PHONE) {
      expect(button.y, "the button is under the title").toBeGreaterThanOrEqual(title.y + title.height);
      expect(button.width, "the button's width").toBe(PHONE - 32);
    } else {
      expect(button.x + button.width, "the button ends where the page does").toBe((await boxOf(page.getByRole("table"))).x + (await boxOf(page.getByRole("table"))).width);
    }
    await shot(page, `notifications-mark-${width}`);

    const release = await holdAnswer(page, "POST", READ);
    await markButton(page).press("Enter");
    await expect(markButton(page)).toBeDisabled();
    await markButton(page).click({ force: true });
    await expect(isNew(page)).toHaveCount(2);
    release();
    await expect(page.getByText("All marked as read", { exact: true })).toBeVisible();
    await expect(isNew(page)).toHaveCount(0);
    await expect(notices(page)).toHaveCount(2);
    await expect(notificationsLink(page)).toBeVisible();
    await expect(markButton(page)).toHaveCount(0);
    await expect(page.getByRole("heading", { name: "Notifications", level: 1 })).toBeFocused();
    expect(sent).toEqual([{ upTo: newest.id }]);
    await shot(page, `notifications-marked-${width}`);
  });
}

test("notifications: one that came after the list was read stays New and counted when the rest is marked", async ({ browser, baseURL, request }) => {
  const { link } = await ordinaryPhoneBusiness(request);
  const [seen] = await notificationsOf(request);
  const page = await signedIn(browser, baseURL!);
  await page.clock.install();
  const sent = marks(page);
  await page.goto("/notifications");
  await expect(isNew(page)).toHaveCount(1);
  await placeOrder(request, link, ORDINARY_LINES);
  await markButton(page).click();
  await expect(notices(page)).toHaveCount(2);
  await expect(isNew(page)).toHaveCount(1);
  await expect(isNew(page)).toContainText("order #2");
  await expect(notificationsLink(page, "Notifications, 1 unread")).toBeVisible();
  await expect(markButton(page)).toBeEnabled();
  expect(sent).toEqual([{ upTo: seen.id }]);
});

test("notifications: a poll that was under way when everything was marked brings no New back", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.clock.install();
  await page.goto("/notifications");
  await expect(isNew(page)).toHaveCount(1);
  const release = await holdAnswer(page, "GET", /\/api\/notifications(\/count$|\?)/, { times: 2 });
  const asked = Promise.all([page.waitForRequest(/\/api\/notifications\?/), page.waitForRequest(/\/api\/notifications\/count$/)]);
  await page.clock.runFor(31_000);
  await asked;
  await markButton(page).click();
  await expect(isNew(page)).toHaveCount(0);
  await expect(notificationsLink(page)).toBeVisible();
  const late = Promise.all([page.waitForResponse(/\/api\/notifications\?/), page.waitForResponse(/\/api\/notifications\/count$/)]);
  release();
  for (const answer of await late) await onScreen(page, Promise.resolve(answer));
  await expect(isNew(page)).toHaveCount(0);
  await expect(notificationsLink(page)).toBeVisible();
});

test("notifications: a refusal to mark changes nothing and says to try again", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/notifications");
  await expect(isNew(page)).toHaveCount(1);
  await notified(request, { failRead: true });
  await markButton(page).click();
  await expect(page.getByText("Could not save, try again", { exact: true })).toBeVisible();
  await expect(isNew(page)).toHaveCount(1);
  await expect(notificationsLink(page, "Notifications, 1 unread")).toBeVisible();
  await expect(markButton(page)).toBeEnabled();
  await notified(request, { failRead: false });
  await markButton(page).click();
  await expect(isNew(page)).toHaveCount(0);
});

const emailCard = (page: Page) => page.getByRole("region", { name: "Email", exact: true });
const emailSwitch = (page: Page) => emailCard(page).getByRole("switch", { name: "Email me about new notifications", exact: true });
const SETTING = /\/api\/notifications\/settings$/;
const DAILY = "At most 100 emails a day go out for the whole business. Everything always shows in this list.";
/** The signed-in person's address, as Google gave it. */
const signedInAs = async (request: APIRequestContext, email: string | null) => expect((await request.post(`${API}/__invitations`, { data: { email } })).status()).toBe(204);

/** Everything the page asked for, said in the console or showed in a toast. */
function told(page: Page) {
  const all: string[] = [];
  page.on("request", (r) => all.push(r.url()));
  page.on("console", (message) => all.push(message.text()));
  return async () => [...all, page.url(), await page.title(), ...(await page.locator("body > div[role=status], [role=status][aria-live]").allInnerTexts())];
}

// D-E4: the member's own, off until they turn it on. On this page their address is in the card only, and in no web address, title, toast or log (T29).
for (const width of [1280, PHONE]) {
  test(`notifications: a member turns their own email on and off, and reads to whom it goes and the limit, at ${width} px`, async ({ browser, baseURL, request }) => {
    await ordinaryPhoneBusiness(request);
    const address = `${unbroken("m", 48)}@example.com`;
    expect(address).toHaveLength(60);
    await signedInAs(request, address);
    const page = await signedIn(browser, baseURL!, width);
    const all = told(page);
    const sent: unknown[] = [];
    page.on("request", (r) => {
      if (SETTING.test(r.url()) && r.method() === "PUT") sent.push(r.postDataJSON());
    });
    await page.goto("/notifications");
    await expect(emailSwitch(page)).not.toBeChecked();
    await expect(emailSwitch(page)).toHaveAccessibleDescription(`Emails go to ${address}, the Google account you sign in with. ${DAILY}`);
    expect((await boxOf(emailCard(page).getByText("Off", { exact: true }))).height, "the word is on one line").toBeLessThanOrEqual(24);
    await expectFits(page, "Notifications with a long address");
    expect((await boxOf(emailCard(page).locator("label"))).height, "the switch's row").toBeGreaterThanOrEqual(44);
    const first = await boxOf(notices(page).first());
    expect(first.y + first.height, "where the first notification ends").toBeLessThanOrEqual(page.viewportSize()!.height);
    await shot(page, `notifications-email-${width}`);

    // The button, the switch, the links of the rows.
    await markButton(page).focus();
    await page.keyboard.press("Tab");
    await expect(emailSwitch(page)).toBeFocused();
    await page.keyboard.press("Tab");
    await expect(notices(page).getByRole("link").first()).toBeFocused();

    const release = await holdAnswer(page, "PUT", SETTING);
    await emailSwitch(page).press("Space");
    await expect(emailSwitch(page)).toBeDisabled();
    await expect(emailSwitch(page)).not.toBeChecked();
    await emailSwitch(page).click({ force: true });
    release();
    await expect(emailSwitch(page)).toBeChecked();
    await expect(emailSwitch(page)).toBeEnabled();
    await expect(emailSwitch(page), "after Space and the answer").toBeFocused();
    await expect(emailCard(page).getByText("On", { exact: true })).toBeVisible();
    expect(sent).toEqual([{ email: true }]);
    await shot(page, `notifications-email-on-${width}`);
    await page.reload();
    await expect(emailSwitch(page)).toBeChecked();
    const answer = await holdAnswer(page, "PUT", SETTING);
    await emailCard(page).getByText("Email me about new notifications").click();
    await expect(emailSwitch(page)).toBeDisabled();
    await notices(page).getByRole("link").first().focus();
    answer();
    await expect(emailSwitch(page)).not.toBeChecked();
    await expect(notices(page).getByRole("link").first(), "where the member went meanwhile").toBeFocused();
    expect(sent).toEqual([{ email: true }, { email: false }]);
    await expect(emailCard(page).getByRole("alert")).toHaveCount(0);
    expect((await all()).filter((each) => decodeURIComponent(each).includes(address)), "where the address is").toEqual([]);
  });
}

test("notifications: while the server sends no email it cannot be turned on, and who has it on can turn it off", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  await signedInAs(request, "luz@example.com");
  await notified(request, { emailAvailable: false });
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/notifications");
  const cannot = "Email is not set up on this server, so it cannot be turned on.";
  await expect(emailSwitch(page)).toBeDisabled();
  await expect(emailSwitch(page)).toHaveAccessibleDescription(cannot);
  await expect(emailCard(page).getByText(/luz@|At most/)).toHaveCount(0);
  await shot(page, "notifications-email-none-390");

  await notified(request, { emailAvailable: true });
  await page.reload();
  await emailSwitch(page).click();
  await expect(emailSwitch(page)).toBeChecked();
  await notified(request, { emailAvailable: false });
  await page.reload();
  await expect(emailSwitch(page)).toBeChecked();
  await expect(emailSwitch(page)).toHaveAccessibleDescription("Email is not set up on this server, so nothing is sent.");
  await emailSwitch(page).click();
  await expect(emailSwitch(page)).not.toBeChecked();
  await expect(emailSwitch(page)).toBeDisabled();
  await expect(emailSwitch(page)).toHaveAccessibleDescription(cannot);
});

test("notifications: a refusal of the switch leaves it as it was and says why under it, never in a toast", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  await signedInAs(request, "luz@example.com");
  const page = await signedIn(browser, baseURL!);
  await page.goto("/notifications");
  await expect(emailSwitch(page)).toBeEnabled();
  const toasts = page.locator("[role=status][aria-live]");
  await page.route(SETTING, (route) => (route.request().method() === "PUT" ? route.abort() : route.fallback()));
  await emailSwitch(page).click();
  await expect(emailCard(page).getByRole("alert")).toHaveText("Could not save, try again");
  await expect(emailSwitch(page)).not.toBeChecked();
  await expect(emailSwitch(page)).toBeEnabled();
  await page.unroute(SETTING);

  // The server was set up when the page was read, and is not any more.
  await notified(request, { emailAvailable: false });
  await emailSwitch(page).click();
  await expect(emailCard(page).getByRole("alert")).toHaveText("Email is not set up on this server");
  await expect(emailSwitch(page)).toBeDisabled();
  await expect(emailSwitch(page)).toHaveAccessibleDescription("Email is not set up on this server, so it cannot be turned on.");
  await expect(toasts).toHaveText("");

  // Once it is, the same press goes through and the refusal is gone.
  await notified(request, { emailAvailable: true });
  await page.reload();
  await emailSwitch(page).click();
  await expect(emailSwitch(page)).toBeChecked();
  await expect(emailCard(page).getByRole("alert")).toHaveCount(0);
});

test("notifications: an answer read before the switch was pressed does not turn it back", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/notifications");
  await expect(emailSwitch(page)).toBeEnabled();
  // A gateway's 503 has the setting read again, and that answer is slow.
  let down = true;
  await page.route(SETTING, (route) => (down && route.request().method() === "PUT" ? route.fulfill({ status: 503, body: "" }) : route.fallback()));
  const release = await holdAnswer(page, "GET", SETTING, { times: 1 });
  const asked = page.waitForRequest((r) => SETTING.test(r.url()) && r.method() === "GET");
  await emailSwitch(page).click();
  await expect(emailCard(page).getByRole("alert")).toHaveText("Could not save, try again");
  const early = await asked;
  down = false;
  await emailSwitch(page).click();
  await expect(emailSwitch(page)).toBeChecked();

  const late = page.waitForResponse((r) => r.request() === early);
  release();
  await onScreen(page, late);
  await expect(emailSwitch(page)).toBeChecked();
  expect(await (await request.get(`${API}/notifications/settings`, { headers: OWNER })).json()).toEqual({ email: true, emailAvailable: true });
});

test("notifications: a setting that cannot be read says so in the card, and the list shows all the same; with no address it says so", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  await notified(request, { failSettings: true });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/notifications");
  await expect(emailCard(page).getByRole("status")).toHaveText("Could not load your email setting, try again");
  await expect(emailCard(page).getByRole("switch")).toHaveCount(0);
  await expect(notices(page)).toHaveCount(1);

  await notified(request, { failSettings: false });
  await signedInAs(request, null);
  await page.reload();
  await expect(emailSwitch(page)).toHaveAccessibleDescription(
    `county has no email address for you, so no email can reach you. It takes the address from Google when you sign in. ${DAILY}`,
  );
  await expect(emailSwitch(page)).toBeEnabled();
});

// D-E6: guards, which passed when they were written. What of a member is their own, who is no member, and an older API.
test("notifications: staff have the link, the list, the button and a switch of their own", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  expect((await request.put(`${API}/notifications/settings`, { headers: OWNER, data: { email: true } })).status()).toBe(200);
  await asMember(request, "staff");
  const page = await signedIn(browser, baseURL!);
  const { refused } = watch(page);
  await page.goto("/orders");
  await notificationsLink(page, "Notifications, 1 unread").click();
  await expect(isNew(page)).toHaveCount(1);
  await expect(emailSwitch(page)).not.toBeChecked();
  await emailSwitch(page).click();
  await expect(emailSwitch(page)).toBeChecked();
  await markButton(page).click();
  await expect(isNew(page)).toHaveCount(0);
  await expect(notificationsLink(page)).toBeVisible();
  await emailSwitch(page).click();
  await expect(emailSwitch(page)).not.toBeChecked();
  expect(refused).toEqual([]);

  await asMember(request, "owner");
  await page.reload();
  await expect(isNew(page)).toHaveCount(1);
  await expect(notificationsLink(page, "Notifications, 1 unread")).toBeVisible();
  await expect(emailSwitch(page)).toBeChecked();
});

test("notifications: a member removed meanwhile is at set-up within a poll, and the list is gone", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  await asMember(request, "staff");
  const page = await signedIn(browser, baseURL!);
  await page.clock.install();
  await page.goto("/notifications");
  await expect(notices(page)).toHaveCount(1);
  await asMember(request, "none");
  await page.clock.runFor(31_000);
  await expect(page).toHaveURL(/\/setup$/);
  // Next keeps the page that was left in the document, hidden.
  await expect(page.getByText("Aling Rosa").filter({ visible: true })).toHaveCount(0);
});

test("notifications: signed out, /notifications sends you to sign in", async ({ page }) => {
  await page.goto("/notifications");
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole("button", { name: "Continue with Google" })).toBeVisible();
});

test("notifications: in front of an API of before them the link has no number, and the page and the card say so without a toast", async ({ browser, baseURL, request }) => {
  await ordinaryPhoneBusiness(request);
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  await page.clock.install();
  const errors = failures(page);
  await page.goto("/orders");
  await expect(orderRow(page, 1)).toBeVisible();
  const said = await announced(page);
  await notificationsLink(page).click();
  await expect(emailCard(page).getByRole("status")).toHaveText("Email is not available yet. Reload and try again.");
  const list = page.getByText("Notifications are not available yet. Reload and try again.", { exact: true });
  await expect(list).toBeVisible();
  await page.clock.runFor(61_000);
  await expect(list).toHaveCount(1);
  await expect(page.getByText("Could not")).toHaveCount(0);
  await expect(notificationsLink(page)).toBeVisible();
  await expect(markButton(page)).toHaveCount(0);
  expect(await said(), "what was announced").toEqual([]);
  expect(errors).toEqual([]);
});

// Texts to resellers (plan PI19, E). The fake API takes a Semaphore key for its form, and no key stands here: it is made for the run.
const SMS_KEY = randomUUID().replaceAll("-", "");
const SMS_SETTINGS = /\/api\/settings\/sms$/;
const NO_ACCOUNT = "No Semaphore account is connected, so no texts go out. If you connected one before, connect it again.";

/** What the server and Semaphore are to the fake API from now on. */
async function sms(request: APIRequestContext, data: { available?: boolean; down?: boolean; refuse?: boolean }) {
  expect((await request.post(`${API}/__sms`, { data })).status()).toBe(204);
}
async function connectTexts(request: APIRequestContext, senderName?: string) {
  expect((await request.put(`${API}/settings/sms`, { headers: OWNER, data: { apiKey: SMS_KEY, senderName } })).status()).toBe(200);
}

/** "Text messages" on Settings. */
function textsSection(page: Page) {
  const section = page.getByRole("region", { name: "Text messages", exact: true });
  const button = (name: string) => section.getByRole("button", { name, exact: true });
  return {
    section,
    status: section.getByRole("status"),
    key: section.getByLabel("Semaphore API key", { exact: true }),
    sender: section.getByLabel("Sender name (optional)", { exact: true }),
    connect: button("Connect"),
    replace: button("Replace key"),
    disconnect: button("Disconnect"),
  };
}

/** Where a typed key goes from now on, and a check that it is nowhere but in the body of these requests (T34). */
function keyKept(page: Page) {
  const sent: string[] = [];
  const said: string[] = [];
  page.on("request", (r) => {
    said.push(r.url());
    if (r.postData()?.includes(SMS_KEY)) sent.push(`${r.method()} ${new URL(r.url()).pathname}`);
  });
  page.on("console", (message) => said.push(message.text()));
  return async (requests: string[]) => {
    const held = await page.evaluate(() => [
      document.documentElement.outerHTML,
      JSON.stringify({ ...localStorage, ...sessionStorage, ...history.state }),
      ...[...document.querySelectorAll("input, textarea")].map((each) => (each as HTMLInputElement).value),
    ]);
    expect([...held, ...said, page.url(), await page.title()].filter((each) => each.includes(SMS_KEY)), "where the key is").toEqual([]);
    expect(sent, "what sent the key").toEqual(requests);
  };
}

// E-E1: what it does and who pays is read before the key is typed, and the key is gone with the answer, whatever it is.
for (const width of [1280, PHONE]) {
  test(`texts: the owner reads who pays, is refused two keys, and connects an account, at ${width} px`, async ({ browser, baseURL, request }) => {
    await freshBusiness(request, CALENDAR_SEED);
    const page = await signedIn(browser, baseURL!, width);
    const errors = failures(page);
    const expectKept = keyKept(page);
    await page.goto("/settings");
    const { section, status, key, sender, connect, replace, disconnect } = textsSection(page);
    await expect(status).toHaveText(NO_ACCOUNT);
    for (const note of [
      "A reseller with texts on gets a text when you confirm or cancel their order. Nothing else is texted, and a text never has a link.",
      "Texts go from your business's own Semaphore account, and Semaphore charges that account for each one.",
      "Texts go out between 7:00 AM and 9:00 PM. One made later waits until morning. A reseller gets at most 6 a day.",
      "The API key can spend your Semaphore credits. county keeps it sealed and never shows it again.",
      "county cannot check your credits or your sender name. If either is wrong, texts show as failed or not known.",
      "Turn texts on for each reseller on the Resellers page.",
    ]) {
      await expect(section.getByText(note, { exact: true })).toBeVisible();
    }
    await expect(section.getByRole("link", { name: "Resellers", exact: true })).toHaveAttribute("href", "/resellers");
    await expect(key).toHaveAttribute("type", "password");
    await expect(key).toHaveAttribute("autocomplete", "new-password");
    await expect(key).toHaveAttribute("spellcheck", "false");
    await expect(sender).toHaveAttribute("autocomplete", "off");
    await expect(sender).toHaveAttribute("maxlength", "11");
    await expect(sender).toHaveAccessibleDescription("Up to 11 letters and digits. Leave it empty to use the account's own.");
    await expect(disconnect).toHaveCount(0);
    await expectFits(page, "Settings with no account for texts");
    await shot(page, `texts-none-${width}`);

    // By its form, before anything is sent.
    await key.fill("not a key");
    await sender.fill("rosas.ph");
    await connect.click();
    await expect(key).toHaveAccessibleDescription("Enter the API key as Semaphore shows it: letters and digits");
    await expect(key).toHaveAttribute("aria-invalid", "true");
    await expect(key, "the first field that is wrong").toBeFocused();
    await expect(sender).toHaveAccessibleDescription(/Enter a sender name registered with Semaphore: up to 11 letters and digits$/);
    await expectFits(page, "Settings with two fields that are wrong");
    await expectKept([]);

    const PUT = "PUT /api/settings/sms";
    await sms(request, { refuse: true });
    await key.fill(SMS_KEY);
    await sender.fill(" ROSAS ");
    await connect.click();
    await expect(key).toHaveAccessibleDescription("Semaphore did not accept this key");
    await expect(key).toHaveValue("");
    await expect(key).toBeFocused();
    await expect(sender).toHaveAttribute("aria-invalid", "false");
    await expect(sender).toHaveValue(" ROSAS ");
    await expectKept([PUT]);

    await sms(request, { refuse: false, down: true });
    await key.fill(SMS_KEY);
    await connect.click();
    await expect(section.getByRole("alert")).toHaveText("Semaphore could not confirm this key. Nothing was changed. Try again.");
    await expect(key).toHaveValue("");
    await expect(key).toHaveAttribute("aria-invalid", "false");
    await expect(status).toHaveText(NO_ACCOUNT);
    await expectKept([PUT, PUT]);

    // Held, it is one request for two presses, and the key is not taken a second time.
    await sms(request, { down: false });
    const release = await holdAnswer(page, "PUT", SMS_SETTINGS);
    await key.fill(SMS_KEY);
    await connect.press("Enter");
    await expect(connect).toBeDisabled();
    await connect.click({ force: true });
    await key.press("Enter");
    release();
    await expect(status).toHaveText(/^Connected since \w{3}, \d+ \w+ \d{4}\. Texts show as from ROSAS\.$/);
    await expect(replace).toBeEnabled();
    await expect(connect).toHaveCount(0);
    await expect(key).toHaveValue("");
    await expect(sender).toHaveValue("ROSAS");
    await expect(sender).toHaveAccessibleDescription("Up to 11 letters and digits. Leave it empty to use the account's own. To change the sender name, enter the API key again.");
    await expect(section.getByRole("alert")).toHaveCount(0);
    await expectKept([PUT, PUT, PUT]);
    await expectFits(page, "Settings with an account for texts");
    if (width === PHONE) {
      const whole = PHONE - 32;
      for (const [what, control] of Object.entries({ "the key": key, "the sender name": sender, "Replace key": replace })) expect((await boxOf(control)).width, what).toBe(whole);
    }
    await shot(page, `texts-connected-${width}`);
    expect(errors).toEqual([]);
  });
}

test("texts: the owner replaces the key and goes back to the account's own name, and disconnects behind a dialog", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  await connectTexts(request, "ROSAS");
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.goto("/settings");
  const { section, status, key, sender, connect, replace, disconnect } = textsSection(page);
  await expect(sender).toHaveValue("ROSAS");
  await sender.fill("");
  await replace.click();
  await expect(key, "a name alone is not enough").toHaveAccessibleDescription("Enter the API key as Semaphore shows it: letters and digits");
  await key.fill(SMS_KEY);
  await key.press("Enter");
  await expect(status).toHaveText(/Texts show as from the account's own sender name\.$/);
  await expect(sender).toHaveValue("");

  await disconnect.click();
  const dialog = page.getByRole("dialog", { name: "Disconnect text messages?", exact: true });
  await expect(dialog).toContainText("No more texts go out, and the ones waiting are dropped. county erases the key. Each reseller keeps their setting, so texts start again when you connect an account.");
  await expectDialogFits(page, dialog, "Disconnect text messages");
  await shot(page, "texts-disconnect-390");
  await dialog.getByRole("button", { name: "Cancel", exact: true }).click();
  await expect(dialog).toHaveCount(0);
  await expect(disconnect).toBeFocused();
  await expect(status).toHaveText(/^Connected since/);

  const gone = (route: { abort: () => Promise<void> }) => route.abort();
  await page.route(SMS_SETTINGS, gone);
  await disconnect.click();
  await dialog.getByRole("button", { name: "Disconnect", exact: true }).click();
  await expect(dialog.getByRole("alert")).toHaveText("Could not save, try again");
  await page.unroute(SMS_SETTINGS, gone);

  const release = await holdAnswer(page, "DELETE", SMS_SETTINGS);
  await dialog.getByRole("button", { name: "Disconnect", exact: true }).click();
  await expect(dialog.getByRole("button", { name: "Disconnect", exact: true })).toBeDisabled();
  release();
  await expect(dialog).toHaveCount(0);
  await expect(status).toHaveText(NO_ACCOUNT);
  await expect(disconnect).toHaveCount(0);
  await expect(connect).toBeEnabled();
  await expect(section.getByRole("heading", { name: "Text messages" }), "the button that asked is gone").toBeFocused();
});

test("texts: who leaves the question while Disconnect is saved has the keyboard at the heading, or where they went", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/settings");
  const { section, status, sender, disconnect } = textsSection(page);
  const dialog = page.getByRole("dialog", { name: "Disconnect text messages?", exact: true });
  /** Disconnects, and leaves the question with Escape before the answer. */
  async function leave() {
    await connectTexts(request);
    await page.reload();
    const release = await holdAnswer(page, "DELETE", SMS_SETTINGS);
    await disconnect.click();
    await dialog.getByRole("button", { name: "Disconnect", exact: true }).click();
    await page.keyboard.press("Escape");
    await expect(dialog).toHaveCount(0);
    return release;
  }

  const first = await leave();
  await expect(disconnect).toBeFocused();
  first();
  await expect(status).toHaveText(NO_ACCOUNT);
  await expect(section.getByRole("heading", { name: "Text messages" }), "the button that asked is gone").toBeFocused();

  const second = await leave();
  await sender.focus();
  second();
  await expect(status).toHaveText(NO_ACCOUNT);
  await expect(sender, "where the owner went meanwhile").toBeFocused();
});

test("texts: who leaves the form while Connect is saved stays where they went, refused or saved", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/settings");
  const { section, status, key, connect } = textsSection(page);
  const elsewhere = section.getByRole("link", { name: "See the list of texts", exact: true });
  /** Presses Connect, and goes to the link under the form before the answer. */
  async function leave() {
    const release = await holdAnswer(page, "PUT", SMS_SETTINGS, { times: 1 });
    await key.fill(SMS_KEY);
    await connect.press("Enter");
    await expect(connect).toBeDisabled();
    await elsewhere.focus();
    release();
  }

  await sms(request, { refuse: true });
  await leave();
  await expect(key).toHaveAccessibleDescription("Semaphore did not accept this key");
  await expect(elsewhere, "after a refusal").toBeFocused();

  await sms(request, { refuse: false });
  await leave();
  await expect(status).toHaveText(/^Connected since/);
  await expect(elsewhere, "after it was saved").toBeFocused();
});

test("texts: a key that was typed, and what was said of one, are gone when the page is left", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/settings");
  const { section, key, connect } = textsSection(page);
  await expect(key).toBeVisible();
  await sms(request, { refuse: true });
  await key.fill(SMS_KEY);
  await connect.click();
  await expect(section).toContainText("Semaphore did not accept this key");
  await key.fill(SMS_KEY);
  await toProducts(page);
  await page.goBack();
  await expect(page).toHaveURL(/\/settings$/);
  await expect(key).toBeVisible();
  await expect(key).toHaveValue("");
  await expect(section).not.toContainText("Semaphore did not accept this key");
});

// T32: the page that was left and is opened again can be used while the account is read anew, and that answer may be late.
for (const { press, before, after } of [
  { press: "Connect", before: null, after: /Texts show as from ROSAS\.$/ },
  { press: "Replace key", before: "LUMA", after: /Texts show as from ROSAS\.$/ },
  { press: "Disconnect", before: "LUMA", after: NO_ACCOUNT },
]) {
  test(`texts: an answer read before "${press}" was pressed does not undo it`, async ({ browser, baseURL, request }) => {
    await freshBusiness(request, CALENDAR_SEED);
    if (before) await connectTexts(request, before);
    const page = await signedIn(browser, baseURL!);
    await page.goto("/settings");
    const { section, status, key, sender } = textsSection(page);
    await expect(key).toBeVisible();
    await toProducts(page);
    const release = await holdAnswer(page, "GET", SMS_SETTINGS, { times: 1 });
    const asked = page.waitForRequest((r) => SMS_SETTINGS.test(r.url()) && r.method() === "GET");
    await page.goBack();
    const early = await asked;

    await expect(key).toBeVisible();
    if (press !== "Disconnect") {
      await key.fill(SMS_KEY);
      await sender.fill("ROSAS");
    }
    await section.getByRole("button", { name: press, exact: true }).click();
    if (press === "Disconnect") await page.getByRole("dialog").getByRole("button", { name: press, exact: true }).click();
    await expect(status).toHaveText(after);

    const late = page.waitForResponse((r) => r.request() === early);
    release();
    await onScreen(page, late);
    await expect(status, "after the late answer").toHaveText(after);
  });
}

test("texts: where the server keeps no key, or the account cannot be read, the section says so and has no form", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  await sms(request, { available: false });
  const page = await signedIn(browser, baseURL!);
  await page.goto("/settings");
  const { section, status, key } = textsSection(page);
  await expect(status).toHaveText("Text messages are not set up on this server, so no account can be connected.");
  await expect(key).toHaveCount(0);
  await expect(section.getByRole("button")).toHaveCount(0);
  await expect(section).not.toContainText("Semaphore charges");
  await shot(page, "texts-unavailable");

  await page.route(SMS_SETTINGS, (route) => route.abort());
  await page.reload();
  await expect(status).toHaveText("Could not load text messages, try again");
  await expect(key).toHaveCount(0);
});

// E-E2: a reseller's texts are on their row, where whoever they ask looks.
const START_TEXTS = /\/api\/resellers\/\d+\/sms\/start$/;
const STOP_TEXTS = /\/api\/resellers\/\d+\/sms\/stop$/;

/** The row or the card of a reseller, whichever this width shows, and what it has of texts. */
function textsOf(page: Page, name: string) {
  const row = page.locator("tbody tr, main li").filter({ hasText: name, visible: true });
  const button = (label: string) => row.getByRole("button", { name: label, exact: true });
  return { row, line: row.getByText("Texts on", { exact: true }), turnOn: button("Turn on texts"), stop: button("Stop texts") };
}
const turnOnDialog = (page: Page, name: string) => page.getByRole("dialog", { name: `Turn on texts for ${name}?`, exact: true });

/** Each press that reached the API, as `start` or `stop`. */
function textPresses(page: Page): string[] {
  const presses: string[] = [];
  page.on("request", (r) => {
    const press = /\/resellers\/\d+\/sms\/(start|stop)$/.exec(new URL(r.url()).pathname);
    if (press) presses.push(press[1]);
  });
  return presses;
}

for (const width of [1280, PHONE]) {
  test(`texts: the owner turns a reseller's texts on behind a dialog that says who pays, and stops them with one press, at ${width} px`, async ({ browser, baseURL, request }) => {
    const [link] = await freshBusiness(request, CALENDAR_SEED);
    await placeOrder(request, link, ORDINARY_LINES);
    const page = await signedIn(browser, baseURL!, width);
    const errors = failures(page);
    const presses = textPresses(page);
    await page.goto("/resellers");
    const { row, line, turnOn, stop } = textsOf(page, "Aling Rosa");
    const first = row.getByRole("button", { name: "Link", exact: true });
    await expect(turnOn).toBeVisible();
    await expect(line).toHaveCount(0);
    await expect(stop).toHaveCount(0);
    await expectFits(page, "Resellers with texts off");

    await turnOn.click();
    const dialog = turnOnDialog(page, "Aling Rosa");
    await expect(dialog).toContainText("They get a text at 0917 123 4567 when you confirm or cancel their order.");
    await expect(dialog).toContainText("Semaphore charges your account for each text. Nothing goes out until a Semaphore account is connected in Settings.");
    await expect(dialog).toContainText("If they ask you to stop, press “Stop texts” on their row.");
    if (width === PHONE) await expectDialogFits(page, dialog, "Turn on texts");
    await shot(page, `texts-turn-on-${width}`);
    await dialog.getByRole("button", { name: "Keep off", exact: true }).click();
    await expect(dialog).toHaveCount(0);
    await expect(turnOn).toBeFocused();
    await expect(line).toHaveCount(0);
    expect(presses, "Keep off").toEqual([]);

    const started = await holdAnswer(page, "POST", START_TEXTS);
    await turnOn.click();
    const yes = dialog.getByRole("button", { name: "Turn on", exact: true });
    await yes.click();
    await expect(yes).toBeDisabled();
    await yes.click({ force: true });
    started();
    await expect(line).toBeVisible();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByText("Texts turned on for Aling Rosa", { exact: true })).toBeVisible();
    await expect(turnOn).toHaveCount(0);
    await expect(first, "the button that asked is gone").toBeFocused();
    await expect(row, "what only the list knows").not.toContainText("No orders yet");
    if (width === PHONE) for (const [what, part] of Object.entries({ "the line": line, "Stop texts": stop })) await expectInView(part, what);
    await expectFits(page, "Resellers with texts on");
    await shot(page, `texts-on-${width}`);

    const stopped = await holdAnswer(page, "POST", STOP_TEXTS);
    await stop.press("Enter");
    await expect(stop).toBeDisabled();
    await stop.click({ force: true });
    stopped();
    await expect(line).toHaveCount(0);
    await expect(page.getByText("Texts stopped for Aling Rosa", { exact: true })).toBeVisible();
    await expect(turnOn).toBeVisible();
    await expect(first).toBeFocused();
    expect(presses, "one request for each press").toEqual(["start", "stop"]);
    expect(errors).toEqual([]);
  });
}

test("texts: a refusal changes nothing on the row, says so, and leaves the keyboard at the button", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  const { line, turnOn, stop } = textsOf(page, "Aling Rosa");
  const again = page.getByText("Could not save, try again", { exact: true });
  const gone = (route: { abort: () => Promise<void> }) => route.abort();
  await expect(turnOn).toBeVisible();
  await turnOn.click();
  const dialog = turnOnDialog(page, "Aling Rosa");
  const yes = dialog.getByRole("button", { name: "Turn on", exact: true });
  await page.route(START_TEXTS, gone);
  await yes.click();
  await expect(again).toHaveCount(1);
  await expect(yes).toBeFocused();
  await page.unroute(START_TEXTS, gone);
  // The role changed meanwhile: the API decides.
  await asMember(request, "staff");
  await yes.click();
  await expect(page.getByText("Only the owner can do this", { exact: true })).toBeVisible();
  await expect(line).toHaveCount(0);
  await asMember(request, "owner");
  await yes.click();
  await expect(line).toBeVisible();

  await expect(again, "the first one has gone").toHaveCount(0);
  await page.route(STOP_TEXTS, gone);
  await stop.click();
  await expect(stop).toBeEnabled();
  await expect(stop).toBeFocused();
  await expect(again).toHaveCount(1);
  await expect(line).toBeVisible();
});

test("texts: who goes to another control while Stop is saved stays there", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  await textsOn(request, "Aling Rosa");
  const page = await signedIn(browser, baseURL!);
  await page.goto("/resellers");
  const { line, stop } = textsOf(page, "Aling Rosa");
  const elsewhere = notificationsLink(page);
  const release = await holdAnswer(page, "POST", STOP_TEXTS);
  await stop.press("Enter");
  await expect(stop).toBeDisabled();
  await elsewhere.focus();
  release();
  await expect(page.getByText("Texts stopped for Aling Rosa", { exact: true })).toBeVisible();
  await expect(line).toHaveCount(0);
  await expect(elsewhere).toBeFocused();
});

// Safari has checkVisibility only since 17.4, and the browsers Next.js builds for start at Safari 16.4.
test("texts: in a browser without checkVisibility the keyboard stays with the reseller after Turn on and Stop", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  const page = await signedIn(browser, baseURL!);
  await page.addInitScript(() => Reflect.deleteProperty(Element.prototype, "checkVisibility"));
  const errors = failures(page);
  await page.goto("/resellers");
  const { row, line, turnOn, stop } = textsOf(page, "Aling Rosa");
  const first = row.getByRole("button", { name: "Link", exact: true });
  await turnOn.click();
  await turnOnDialog(page, "Aling Rosa").getByRole("button", { name: "Turn on", exact: true }).click();
  await expect(line).toBeVisible();
  await expect(first, "after Turn on").toBeFocused();

  await stop.press("Enter");
  await expect(line).toHaveCount(0);
  await expect(first, "after Stop").toBeFocused();
  expect(errors).toEqual([]);
});

test("texts: a reseller's name like markup is text on the row, in the question and in what is said after", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, { resellers: [[MARKUP, "0917 123 4567"]] });
  const page = await signedIn(browser, baseURL!);
  const expectText = markupCheck(page);
  await page.goto("/resellers");
  const { row, line, turnOn, stop } = textsOf(page, MARKUP);
  await expect(row.getByText(MARKUP, { exact: true })).toBeVisible();
  await expect(turnOn).toBeVisible();
  await turnOn.click();
  await expectText();
  await turnOnDialog(page, MARKUP).getByRole("button", { name: "Turn on", exact: true }).click();
  await expect(page.getByText(`Texts turned on for ${MARKUP}`, { exact: true })).toBeVisible();
  await expect(line).toBeVisible();
  await expectText();
  await stop.click();
  await expect(page.getByText(`Texts stopped for ${MARKUP}`, { exact: true })).toBeVisible();
  await expectText();
});

// E-E3: the list of texts. The fake keeps a text waiting until a test says what became of it.
type TextMade = { orderId: number; kind: "confirmed" | "cancelled"; state?: string; reason?: string };
const textsMade = async (request: APIRequestContext, messages: TextMade[]) => expect((await request.post(`${API}/__sms`, { data: { messages } })).status()).toBe(204);
/** An account is connected and the first reseller has texts on. */
async function textsOn(request: APIRequestContext, name: string) {
  await connectTexts(request);
  expect((await request.post(`${API}/resellers/${await resellerIdOf(request, name)}/sms/start`, { headers: OWNER })).status()).toBe(200);
}
/** Each text on the list: the rows of the table, or the cards. */
const textRows = (page: Page) => page.getByRole("main").locator("tbody tr, ul > li").filter({ visible: true });
const TEXTS_LIST = /\/api\/sms-messages\?/;

const WAITS = ["Waiting", "It goes out within a few minutes, or at 7:00 AM if it is night."];
const OUTCOMES: [state: string, reason: string | undefined, word: string, sentence?: string][] = [
  ["sent", undefined, "Sent"],
  ["failed", undefined, "Failed", "Semaphore did not send it. county does not try again."],
  ["unknown", undefined, "Not known", "Semaphore gave no clear answer. The reseller may or may not have this text. county does not send it again."],
  ["not_sent", "switched_off", "Not sent", "Texts were turned off for this reseller before it went out."],
  ["not_sent", "blocked", "Not sent", "The reseller was blocked before it went out."],
  ["not_sent", "not_connected", "Not sent", "No Semaphore account was connected when it was due."],
  ["not_sent", "overtaken", "Not sent", "The order changed again before it went out."],
  ["not_sent", "expired", "Not sent", "It waited more than 18 hours, which is too late to be of use."],
  ["not_sent", "limit", "Not sent", "The reseller already had 6 texts that day."],
  ["not_sent", "no_number", "Not sent", "The reseller's mobile number is not one a text can go to."],
  ["not_sent", "refused_text", "Not sent", "county held it back. The text was too long or could be taken for a link, which can come from the business name."],
  ["not_sent", "a_newer_reason", "Not sent"],
  ["a_newer_state", undefined, "Not shown here", "Reload to see what became of it."],
];

for (const width of [1280, PHONE]) {
  test(`texts: the list says what became of each, and has no number and no words of a text, at ${width} px`, async ({ browser, baseURL, request }) => {
    const [link] = await freshBusiness(request, { ...CALENDAR_SEED, resellers: [[MARKUP, "0917 123 4567"]] });
    await textsOn(request, MARKUP);
    const orderId = await placeOrder(request, link, ORDINARY_LINES);
    const page = await signedIn(browser, baseURL!, width);
    await pinDay(request, SATURDAY_13_JUNE_2099, page);
    await confirmOrder(request, orderId);
    await textsMade(request, OUTCOMES.map(([state, reason]) => ({ orderId, kind: "cancelled", state, reason })));
    const expectText = markupCheck(page);
    const errors = failures(page);
    await page.goto("/settings");
    const toList = textsSection(page).section.getByRole("link", { name: "See the list of texts", exact: true });
    await expect(toList).toBeVisible();
    const answered = page.waitForResponse(TEXTS_LIST);
    await toList.click();
    await expect(page).toHaveURL(/\/settings\/texts$/);
    await expect(page).toHaveTitle("Text messages, county");
    await expect(page.getByRole("heading", { name: "Text messages", level: 1 })).toBeVisible();
    await expect(page.getByText("Each row is one text to a reseller. “Sent” means that Semaphore took it. county cannot see whether it arrived, and never shows the number or the words.", { exact: true })).toBeVisible();
    await expect(page.getByRole("navigation").getByRole("link", { name: "Settings", exact: true })).toHaveAttribute("aria-current", "page");

    await expect(textRows(page)).toHaveCount(OUTCOMES.length + 1);
    const at = "Sat, 13 Jun 10:00";
    const row = (kind: string, [word, sentence = ""]: string[]) =>
      (width === PHONE ? `#1 · ${MARKUP} ${word} ${kind} · ${at} ${sentence}` : `#1 ${MARKUP} ${kind} ${at} ${word} ${sentence}`).trim();
    const shown = await Promise.all((await textRows(page).all()).map(oneLine));
    expect(shown).toEqual([...OUTCOMES.toReversed().map(([, , ...became]) => row("Order cancelled", became as string[])), row("Order confirmed", WAITS)]);
    await expectText();
    await expect(page.getByText(/^Updated \d+ seconds? ago$/)).toBeVisible();
    await expect(page.getByRole("table")).toHaveCount(width === PHONE ? 0 : 1);
    if (width === 1280) await expect(page.getByRole("columnheader")).toHaveText(["Order", "Reseller", "Text", "When", "What became of it"]);
    await expectFits(page, "the list of texts");
    await shot(page, `texts-list-${width}`);

    // T38: what the page was given is no more than what it shows.
    const given = await answered;
    const fields = ["at", "id", "kind", "orderId", "orderNumber", "reason", "resellerId", "resellerName", "state"];
    for (const item of (await given.json()).items) expect(Object.keys(item).sort()).toEqual(fields);
    expect(await given.text()).not.toMatch(/917 ?123/);
    await expect(page.locator("body")).not.toContainText(/917 ?123/);

    await textRows(page).last().getByRole("link", { name: "#1", exact: true }).click();
    await expect(page).toHaveURL(new RegExp(`/orders/${orderId}$`));
    await page.goBack();
    await page.getByRole("link", { name: "← Settings", exact: true }).click();
    await expect(page).toHaveURL(/\/settings$/);
    expect(errors).toEqual([]);
  });
}

test("texts: with none yet the list says when one is made and leads to Resellers, and one that is made shows within a poll", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, CALENDAR_SEED);
  const orderId = await placeOrder(request, link, ORDINARY_LINES);
  const page = await signedIn(browser, baseURL!, PHONE);
  await page.clock.install();
  await page.goto("/settings/texts");
  await expect(page.getByRole("heading", { name: "No texts yet", level: 2 })).toBeVisible();
  await expect(page.getByText("A reseller with texts on gets one when you confirm or cancel their order.", { exact: true })).toBeVisible();
  await expect(page.getByRole("link", { name: "Go to resellers", exact: true })).toHaveAttribute("href", "/resellers");
  await expectFits(page, "the list of texts with none");
  await shot(page, "texts-list-none-390");
  await textsOn(request, "Aling Rosa");
  await confirmOrder(request, orderId);
  await page.clock.runFor(31_000);
  await expect(textRows(page)).toHaveCount(1);
  await expect(textRows(page)).toContainText("Waiting");
  await expect(page.getByRole("heading", { name: "No texts yet" })).toHaveCount(0);
});

test("texts: fifty are shown, and Load more brings the one that is left", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, CALENDAR_SEED);
  const orderId = await placeOrder(request, link, ORDINARY_LINES);
  await textsMade(request, [{ orderId, kind: "confirmed", state: "sent" }, ...Array.from({ length: 50 }, () => ({ orderId, kind: "cancelled" as const }))]);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/settings/texts");
  await expect(textRows(page)).toHaveCount(50);
  await expect(textRows(page).filter({ hasText: "Order confirmed" })).toHaveCount(0);
  await page.getByRole("button", { name: "Load more" }).click();
  await expect(textRows(page)).toHaveCount(51);
  await expect(textRows(page).last()).toContainText("Order confirmed");
  await expect(page.getByRole("button", { name: "Load more" })).toHaveCount(0);
});

test("texts: a first read of the list that fails says so in its place, never in a toast, and a later one leaves the rows", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, CALENDAR_SEED);
  await textsMade(request, [{ orderId: await placeOrder(request, link, ORDINARY_LINES), kind: "confirmed", state: "sent" }]);
  const page = await signedIn(browser, baseURL!);
  await page.clock.install();
  const broken = (route: { abort: () => Promise<void> }) => route.abort();
  await page.route(TEXTS_LIST, broken);
  await page.goto("/settings/texts");
  await expect(page.getByRole("main").getByRole("status")).toHaveText("Could not load text messages, try again");
  const said = await announced(page);
  await page.clock.runFor(61_000);
  await expect(page.getByText("Could not load text messages, try again")).toHaveCount(1);
  expect(await said(), "what was announced").toEqual([]);

  await page.unroute(TEXTS_LIST, broken);
  await page.clock.runFor(31_000);
  await expect(textRows(page)).toHaveCount(1);
  await page.route(TEXTS_LIST, broken);
  await page.clock.runFor(61_000);
  await expect(page.getByText("Could not refresh, retrying")).toBeVisible();
  await expect(textRows(page)).toHaveCount(1);
});

test("texts: a name as wide as a name can be breaks in its place on the list, at 1280 and at 390 px", async ({ browser, baseURL, request }) => {
  const [link] = await freshBusiness(request, { ...CALENDAR_SEED, resellers: [[WIDE_NAME, "0917 123 4567"]] });
  await textsMade(request, [{ orderId: await placeOrder(request, link, ORDINARY_LINES), kind: "confirmed", state: "unknown" }]);
  for (const width of [1280, PHONE]) {
    const page = await signedIn(browser, baseURL!, width);
    await page.goto("/settings/texts");
    await expect(textRows(page).getByText("Not known", { exact: true })).toBeVisible();
    await expectFits(page, `the list of texts with a wide name at ${width} px`);
    await page.context().close();
  }
});

test("texts: the audit log says who connected and disconnected the account, and for whom texts were turned on and stopped", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  await connectTexts(request, "ROSAS");
  const reseller = await resellerIdOf(request, "Aling Rosa");
  for (const action of ["start", "stop"]) expect((await request.post(`${API}/resellers/${reseller}/sms/${action}`, { headers: OWNER })).status()).toBe(200);
  expect((await request.delete(`${API}/settings/sms`, { headers: OWNER })).status()).toBe(200);
  const page = await signedIn(browser, baseURL!);
  await page.goto("/audit-log");
  for (const said of ["Connected a Semaphore account for texts", "Turned on texts for reseller Aling Rosa", "Stopped texts for reseller Aling Rosa", "Disconnected the Semaphore account for texts", "Sender name: none → ROSAS"]) {
    await expect(page.getByText(said).filter({ visible: true }), said).toHaveCount(1);
  }
  await expect(page.getByText("Made a change")).toHaveCount(0);
});

// E-E4: guards, which passed when they were written. Who is not the owner, who is nobody, and an older API.
test("texts: staff see that texts are on and stop them, and have neither the account, nor the list, nor the button to turn them on", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  await textsOn(request, "Aling Rosa");
  await asMember(request, "staff");
  const page = await signedIn(browser, baseURL!);
  const { refused } = watch(page);
  const asked: string[] = [];
  page.on("request", (r) => {
    if (/\/api\/(sms-messages|settings\/sms)/.test(r.url())) asked.push(r.url());
  });
  for (const path of ["/orders", "/notifications", "/products", "/stock", "/production-run", "/resellers"]) {
    await page.goto(path);
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    await expect(page.getByText("Text messages")).toHaveCount(0);
  }
  const { line, turnOn, stop } = textsOf(page, "Aling Rosa");
  await expect(line).toBeVisible();
  await expect(turnOn).toHaveCount(0);
  await stop.click();
  await expect(page.getByText("Texts stopped for Aling Rosa", { exact: true })).toBeVisible();
  await expect(line).toHaveCount(0);
  await expect(stop).toHaveCount(0);
  await expect(turnOn, "only the owner turns them on again").toHaveCount(0);
  for (const path of ["/settings/texts", "/settings"]) {
    await page.goto(path);
    await expect(page.getByRole("heading", { name: "Only the owner can open this page" })).toBeVisible();
    await expect(page.getByText("Text messages")).toHaveCount(0);
  }
  expect(asked, "what was asked of the API").toEqual([]);
  expect(refused).toEqual([]);
});

test("texts: signed out, /settings/texts sends you to sign in", async ({ page }) => {
  await page.goto("/settings/texts");
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole("button", { name: "Continue with Google" })).toBeVisible();
});

test("texts: in front of an API of before them the section and the list say so, and no row has a line or a button", async ({ browser, baseURL, request }) => {
  await freshBusiness(request, CALENDAR_SEED);
  await textsOn(request, "Aling Rosa");
  expect((await request.post(`${API}/__legacy`)).status()).toBe(204);
  const page = await signedIn(browser, baseURL!);
  const errors = failures(page);
  await page.goto("/settings");
  const { section, status, key } = textsSection(page);
  const notYet = "Text messages are not available yet. Reload and try again.";
  await expect(status).toHaveText(notYet);
  await expect(key).toHaveCount(0);
  await expect(section.getByRole("button")).toHaveCount(0);
  await page.goto("/settings/texts");
  await expect(page.getByRole("main").getByRole("status")).toHaveText(notYet);
  await expect(page.getByRole("table")).toHaveCount(0);
  await page.goto("/resellers");
  const { row, line, turnOn, stop } = textsOf(page, "Aling Rosa");
  await expect(row).toBeVisible();
  for (const none of [line, turnOn, stop]) await expect(none).toHaveCount(0);
  await expect(page.getByText("Could not")).toHaveCount(0);
  expect(errors).toEqual([]);
});
