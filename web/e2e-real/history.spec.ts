// Order history through the real stack: who placed, confirmed, delivered, marked paid or
// cancelled an order, as the owner's order page shows it from the API's events.
import { expect, test, type Browser, type Page } from "@playwright/test";
import { addProduct, addReseller, createBusiness, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "history-owner";
const RESELLER = "Aling Rosa";
const OWNER_NAME = "E2E Owner";
let link = "";

/** A phone with JavaScript off: how the order page must work for any reseller. */
async function resellerPage(browser: Browser): Promise<Page> {
  const context = await browser.newContext({ javaScriptEnabled: false, viewport: { width: 390, height: 844 } });
  return context.newPage();
}

/** The history lines of the owner's order page, in the order shown. */
function historyLines(page: Page) {
  return page.getByRole("listitem").filter({ hasText: /^(Placed|Confirmed|Delivered|Marked paid|Cancelled) / });
}

test("set up a business with a product and a reseller", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await createBusiness(page, "History Test Foods");
  await page.getByRole("link", { name: "Products" }).click();
  await addProduct(page, "Longganisa Hamonado", "pack", "120");
  await page.getByRole("link", { name: "Resellers" }).click();
  link = await addReseller(page, RESELLER, "0917 123 4567");
});

test("placed by the reseller, then confirmed, delivered and marked paid by the owner", async ({ browser }) => {
  const reseller = await browser.newPage();
  await reseller.goto(link);
  await reseller.getByLabel("Quantity of Longganisa Hamonado").fill("10");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await reseller.context().close();

  const page = await signedIn(browser, OWNER);
  await page.goto("/orders");
  const row = page.getByRole("row", { name: /#1/ });
  await row.getByRole("button", { name: "Confirm" }).click();
  await expect(row.getByText("Confirmed")).toBeVisible();
  await row.getByRole("button", { name: "Deliver" }).click();
  await page.getByRole("dialog", { name: "Was order #1 paid?" }).getByRole("button", { name: "No" }).click();
  await expect(row.getByText("Unpaid")).toBeVisible();
  await row.getByRole("button", { name: "Mark paid" }).click();
  await expect(row.getByText("Paid", { exact: true })).toBeVisible();

  await row.getByRole("link", { name: "#1" }).click();
  await expect(page.getByRole("heading", { name: "Order #1" })).toBeVisible();
  await expect(historyLines(page)).toHaveText([
    new RegExp(`^Placed \\w{3} .+ by ${RESELLER}$`),
    new RegExp(`^Confirmed \\w{3} .+ by ${OWNER_NAME}$`),
    new RegExp(`^Delivered \\w{3} .+ by ${OWNER_NAME}$`),
    new RegExp(`^Marked paid \\w{3} .+ by ${OWNER_NAME}$`),
  ]);
});

test("a reseller who cancels from the link, with JavaScript off, appears as the one who cancelled", async ({ browser }) => {
  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await reseller.getByLabel("Quantity of Longganisa Hamonado").fill("3");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #2 placed" })).toBeVisible();
  await reseller.getByRole("button", { name: "Cancel order" }).click();
  await expect(reseller.getByRole("heading", { name: "Cancel order #2?" })).toBeVisible();
  await reseller.getByRole("button", { name: "Cancel order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #2 cancelled" })).toBeVisible();
  await reseller.context().close();

  const page = await signedIn(browser, OWNER);
  await page.goto("/orders");
  await page.getByRole("link", { name: "#2" }).click();
  await expect(page.getByRole("heading", { name: "Order #2" })).toBeVisible();
  await expect(historyLines(page)).toHaveText([
    new RegExp(`^Placed \\w{3} .+ by ${RESELLER}$`),
    new RegExp(`^Cancelled \\w{3} .+ by ${RESELLER}$`),
  ]);
});
