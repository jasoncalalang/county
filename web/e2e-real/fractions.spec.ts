// Fractional quantities through the real stack: a kg product takes 1.5 and 0.333, a pack product
// takes whole numbers only, totals round half up, and the owner sees the same quantities.
import { expect, test, type Browser, type Page } from "@playwright/test";
import { addProduct, addReseller, createBusiness, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "fractions-owner";
let link = "";

/** A phone with JavaScript off: how the order page must work for any reseller. */
async function resellerPage(browser: Browser): Promise<Page> {
  const context = await browser.newContext({ javaScriptEnabled: false, viewport: { width: 390, height: 844 } });
  return context.newPage();
}

test("set up a business with a pack product, two kg products and a reseller", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await createBusiness(page, "Fractions Test Foods");
  await page.getByRole("link", { name: "Products" }).click();
  await addProduct(page, "Longganisa Hamonado", "pack", "120");
  await addProduct(page, "Tocino", "kg", "320");
  // 99.99 x 0.333 = 33.29667, which is 33.30 half up.
  await addProduct(page, "Ube Halaya", "kg", "99.99");
  await page.getByRole("link", { name: "Resellers" }).click();
  link = await addReseller(page, "Aling Rosa", "0917 123 4567");
});

test("with JavaScript on, the running total rounds half up", async ({ browser }) => {
  const context = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const page = await context.newPage();
  await page.goto(link);
  await page.getByLabel("Quantity of Ube Halaya").fill("0.333");
  await expect(page.getByText("Total ₱33.30")).toBeVisible();
  await page.getByLabel("Quantity of Tocino").fill("1.5");
  await expect(page.getByText("Total ₱513.30")).toBeVisible();
  await context.close();
});

test("a half pack is refused with 422 when posted straight to the order page", async ({ browser }) => {
  const page = await resellerPage(browser);
  await page.goto(link);
  // The browser stops a half pack before it is sent, so the server's answer is read by posting
  // the rendered form directly, as a client that skips the browser's check would.
  const pack = (await page.getByLabel("Quantity of Longganisa Hamonado").getAttribute("name"))!;
  const key = await page.locator('input[name="idempotencyKey"]').inputValue();
  const refused = await page.request.post(link, { form: { idempotencyKey: key, [pack]: "1.5" } });
  expect(refused.status()).toBe(422);
  expect(await refused.text()).toContain("Enter a whole number from 0 to 9999.");
  await page.context().close();
});

test("the reseller's order shows the fractions, and the owner sees the same quantities", async ({ browser }) => {
  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await reseller.getByLabel("Quantity of Tocino").fill("1.5");
  await reseller.getByLabel("Quantity of Ube Halaya").fill("0.333");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await expect(reseller.getByRole("cell", { name: "1.5 kg × ₱320.00" })).toBeVisible();
  await expect(reseller.getByRole("cell", { name: "₱480.00" })).toBeVisible();
  await expect(reseller.getByRole("cell", { name: "0.333 kg × ₱99.99" })).toBeVisible();
  await expect(reseller.getByRole("cell", { name: "₱33.30" })).toBeVisible();
  await expect(reseller.getByRole("cell", { name: "₱513.30" })).toBeVisible();
  await reseller.context().close();

  const page = await signedIn(browser, OWNER);
  await page.goto("/orders");
  const row = page.getByRole("row", { name: /#1/ });
  await row.getByRole("button", { name: "Confirm" }).click();
  await expect(row.getByText("Confirmed")).toBeVisible();

  await row.getByRole("link", { name: "#1" }).click();
  await expect(page.getByRole("heading", { name: "Order #1" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "1.5 kg" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "0.333 kg" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "₱513.30" })).toBeVisible();

  await page.getByRole("link", { name: "Production run" }).click();
  await expect(page.getByRole("row", { name: /Tocino kg 1\.5 1/ })).toBeVisible();
  await expect(page.getByRole("row", { name: /Ube Halaya kg 0\.333 1/ })).toBeVisible();
});
