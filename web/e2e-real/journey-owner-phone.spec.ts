// The owner at the market, on a phone: below 900 px the dashboard's tables become cards. She
// confirms an order, checks what to make, delivers it unpaid and records its payment from the card, then
// looks through the other screens and none of them scrolls sideways. The business, product,
// reseller and the order itself are set up without pictures; the pictures are in
// web/journey-screens/owner-phone/.
import { expect, test, type Page } from "@playwright/test";
import { createJourney } from "./journey";
import { addProductApi, addResellerApi, createBusinessApi, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "journey-phone-owner";
const WIDTH = 390;
const journey = createJourney("owner-phone");

let phone: Page;

const nav = (page: Page) => page.getByRole("navigation", { name: "Dashboard" });
const card = (page: Page) => page.getByRole("listitem").filter({ hasText: "#1 · Aling Rosa" });
const paymentForm = (page: Page) => page.getByRole("dialog", { name: "Record payment for order #1" });

/** True when the page does not scroll sideways. */
const fitsWidth = (page: Page) =>
  page.evaluate(() => document.documentElement.scrollWidth <= document.documentElement.clientWidth);

test("set-up: a business, a product, a reseller, a price tier and one order (no pictures)", async ({ browser }) => {
  await createBusinessApi(OWNER, "Nena's Longganisa");
  await addProductApi(OWNER, "Longganisa Hamonado", "pack", 120);
  const reseller = await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567");
  expect((await ownerApi(OWNER, "/price-tiers", { method: "POST", body: { name: "Suki" } })).status).toBe(201);

  const page = await resellerPage(browser);
  await page.goto(reseller.orderLink);
  await page.getByLabel("Quantity of Longganisa Hamonado").fill("10");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await page.context().close();
});

test("J3.1 sees the order as a card", async ({ browser }) => {
  phone = await signedIn(browser, OWNER, WIDTH);
  await journey.step("The order is a card, not a table row", phone, async () => {
    await phone.goto("/orders");
    await expect(card(phone)).toBeVisible();
    await expect(card(phone).getByText("₱1,200.00")).toBeVisible();
    await expect(card(phone).getByText("Placed")).toBeVisible();
    await expect(phone.getByRole("table")).toHaveCount(0);
    expect(await fitsWidth(phone)).toBe(true);
  });
});

test("J3.2 confirms, delivers and records the payment", async () => {
  await journey.step("Order 1 confirmed from its card", phone, async () => {
    await card(phone).getByRole("button", { name: "Confirm" }).click();
    await expect(card(phone).getByText("Confirmed")).toBeVisible();
    expect(await fitsWidth(phone)).toBe(true);
  });

  await journey.step("The production run lists what to make", phone, async () => {
    await nav(phone).getByRole("link", { name: "Production run" }).click();
    await expect(phone.getByRole("row", { name: /Longganisa Hamonado pack 10 1/ })).toBeVisible();
    expect(await fitsWidth(phone)).toBe(true);
  });

  await journey.step("Deliver order 1", phone, async () => {
    await nav(phone).getByRole("link", { name: "Orders" }).click();
    await card(phone).getByRole("button", { name: "Deliver" }).click();
    await expect(phone.getByRole("dialog", { name: "Deliver order #1?" })).toBeVisible();
    expect(await fitsWidth(phone)).toBe(true);
  });

  await journey.step("Order 1 delivered, unpaid", phone, async () => {
    await phone.getByRole("dialog", { name: "Deliver order #1?" }).getByRole("button", { name: "Deliver", exact: true }).click();
    await expect(card(phone).getByText("Unpaid")).toBeVisible();
    expect(await fitsWidth(phone)).toBe(true);
  });

  await journey.step("The payment of order 1", phone, async () => {
    await card(phone).getByRole("button", { name: "Record payment" }).click();
    await paymentForm(phone).getByLabel("Paid by").selectOption("Cash");
    expect(await fitsWidth(phone)).toBe(true);
  });

  await journey.step("Order 1 paid", phone, async () => {
    await paymentForm(phone).getByRole("button", { name: "Record payment" }).click();
    await expect(card(phone).getByText("Paid", { exact: true })).toBeVisible();
    expect(await fitsWidth(phone)).toBe(true);
  });
});

test("J3.3 looks through the rest", async () => {
  await journey.step("Resellers as cards", phone, async () => {
    await nav(phone).getByRole("link", { name: "Resellers" }).click();
    await expect(phone.getByRole("heading", { name: "Resellers", level: 1 })).toBeVisible();
    await expect(phone.getByRole("listitem").filter({ hasText: "Aling Rosa" })).toBeVisible();
    await expect(phone.getByRole("table")).toHaveCount(0);
    expect(await fitsWidth(phone)).toBe(true);
  });

  await journey.step("Products as cards", phone, async () => {
    await nav(phone).getByRole("link", { name: "Products" }).click();
    await expect(phone.getByRole("heading", { name: "Products", level: 1 })).toBeVisible();
    await expect(phone.getByRole("listitem").filter({ hasText: "Longganisa Hamonado" })).toBeVisible();
    await expect(phone.getByRole("table")).toHaveCount(0);
    expect(await fitsWidth(phone)).toBe(true);
  });

  await journey.step("Price tiers as cards", phone, async () => {
    await nav(phone).getByRole("link", { name: "Products", exact: true }).click();
    await phone.getByRole("link", { name: "Price tiers", exact: true }).click();
    await expect(phone.getByRole("heading", { name: "Price tiers", level: 1 })).toBeVisible();
    await expect(phone.getByRole("listitem").filter({ hasText: "Suki" })).toBeVisible();
    await expect(phone.getByRole("table")).toHaveCount(0);
    expect(await fitsWidth(phone)).toBe(true);
  });

  await journey.step("Settings as a form", phone, async () => {
    await nav(phone).getByRole("link", { name: "Settings" }).click();
    await expect(phone.getByRole("heading", { name: "Settings", level: 1 })).toBeVisible();
    await expect(phone.getByLabel("Business name")).toHaveValue("Nena's Longganisa");
    await expect(phone.getByRole("button", { name: "Save", exact: true })).toBeVisible();
    expect(await fitsWidth(phone)).toBe(true);
  });

  journey.expectScreens();
});
