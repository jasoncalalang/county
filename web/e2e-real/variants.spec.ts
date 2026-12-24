// Variants through the real stack (plan PI10 B, E4): the owner labels what she sells and adds a
// second size, with a tier's price for it. A reseller on that tier orders both on a phone with
// JavaScript off, and the order, the production run, a delivery report and the audit log each name
// the size. A retired size leaves her page.
import { expect, test } from "@playwright/test";
import { addProductApi, addResellerApi, createBusinessApi, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "variants-owner";
const OTHER = "variants-other-owner";
const PRODUCT = "Longganisa Hamonado";
let productId = 0;
let link = "";
let order = { id: 0, deliveryDate: "" };

/** Calls the owner API for set-up, which has to work. */
async function set(path: string, method: string, body: unknown): Promise<{ id: number }> {
  const answer = await ownerApi(OWNER, path, { method, body });
  expect(answer.status, `${method} ${path}`).toBeLessThan(300);
  return answer.body;
}

test("the owner labels a product 250 g, adds 500 g at ₱210, and prices it at ₱190 for the tier Suki", async ({ browser }) => {
  await createBusinessApi(OWNER, "Variant Test Foods");
  productId = await addProductApi(OWNER, PRODUCT, "pack", 110);
  const suki = await set("/price-tiers", "POST", { name: "Suki" });
  const rosa = await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567");
  link = rosa.orderLink;
  await set(`/resellers/${rosa.id}/price-tier`, "PUT", { priceTierId: suki.id });

  const page = await signedIn(browser, OWNER);
  await page.goto("/products");
  const row = page.getByRole("table").getByRole("row", { name: new RegExp(PRODUCT) });
  await row.getByRole("button", { name: `Variants of ${PRODUCT}` }).click();
  const dialog = page.getByRole("dialog", { name: `Variants of ${PRODUCT}` });
  await dialog.getByLabel("Label of what you sell now").fill("250 g");
  await dialog.getByLabel("Label of the new variant").fill("250 G");
  await dialog.getByLabel("Price per pack").fill("210");
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  await expect(dialog.getByText("An active variant already has this label")).toBeVisible();
  await expect(dialog.getByRole("listitem")).toHaveCount(1);
  await dialog.getByLabel("Label of the new variant").fill("500 g");
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  await expect(dialog.getByRole("listitem").filter({ hasText: "250 g" })).toContainText("pack ₱110.00");
  await expect(dialog.getByRole("listitem").filter({ hasText: "500 g" })).toContainText("pack ₱210.00");
  await dialog.getByRole("button", { name: "Done" }).click();
  await expect(row.getByRole("button", { name: `2 variants of ${PRODUCT}` })).toBeVisible();

  await page.goto(`/price-tiers/${suki.id}`);
  const table = page.getByRole("table");
  await expect(table.getByRole("rowheader", { name: PRODUCT })).toHaveCount(1);
  await table.getByRole("row", { name: /^500 g pack/ }).getByRole("button", { name: "Base price" }).click();
  await table.getByLabel(`Tier price of ${PRODUCT} · 500 g, pack`).fill("190");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(table.getByRole("button", { name: "₱190.00" })).toBeVisible();
  await page.context().close();
});

test("the reseller sees one group and orders both sizes, and the confirmation names each", async ({ browser }) => {
  const page = await resellerPage(browser);
  await page.goto(link);
  await expect(page.getByRole("group", { name: PRODUCT })).toHaveCount(1);
  await page.getByLabel(`Quantity of ${PRODUCT} · 250 g, pack`).fill("2");
  await page.getByLabel(`Quantity of ${PRODUCT} · 500 g, pack`).fill("3");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await expect(page.getByRole("row", { name: `${PRODUCT} · 250 g 2 pack × ₱110.00 ₱220.00` })).toBeVisible();
  await expect(page.getByRole("row", { name: `${PRODUCT} · 500 g 3 pack × ₱190.00 ₱570.00` })).toBeVisible();
  await page.context().close();
});

test("the production run has a line for each size, and a report of both names each", async ({ browser }) => {
  [order] = (await ownerApi(OWNER, "/orders")).body.items;
  await set(`/orders/${order.id}/confirm`, "POST", undefined);
  const page = await signedIn(browser, OWNER);
  await page.goto(`/production-run?date=${order.deliveryDate}`);
  await expect(page.getByRole("row", { name: `${PRODUCT} · 250 g pack 2 1` })).toBeVisible();
  await expect(page.getByRole("row", { name: `${PRODUCT} · 500 g pack 3 1` })).toBeVisible();

  await set(`/orders/${order.id}/deliver`, "POST", { paid: false });
  await page.goto(`/orders/${order.id}`);
  await page.getByRole("button", { name: "Report a short delivery" }).click();
  const dialog = page.getByRole("dialog", { name: "Report a short delivery" });
  await dialog.getByLabel(`Received quantity of ${PRODUCT} · 250 g, pack`).fill("1");
  await dialog.getByLabel(`Received quantity of ${PRODUCT} · 500 g, pack`).fill("1");
  await dialog.getByRole("button", { name: "File report" }).click();
  const report = page.getByRole("region", { name: "Delivery report" });
  await expect(report.getByRole("row", { name: `${PRODUCT} · 250 g 1 of 2 pack ₱110.00 short` })).toBeVisible();
  await expect(report.getByRole("row", { name: `${PRODUCT} · 500 g 1 of 3 pack ₱380.00 short` })).toBeVisible();
  await page.context().close();
});

test("a retired size leaves the reseller's page, the order keeps it, and the audit log names both", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await page.goto("/audit-log");
  const table = page.getByRole("table");
  await expect(table.getByText(`Added variant 500 g of product ${PRODUCT}`)).toBeVisible();
  await expect(table.getByText("Label: none → 500 g")).toBeVisible();
  await expect(table.getByText(`Changed variant 250 g of product ${PRODUCT}`)).toBeVisible();
  await expect(table.getByText("Label: none → 250 g")).toBeVisible();
  await expect(table.getByText(`Set the pack price of product ${PRODUCT} · 500 g for price tier Suki`)).toBeVisible();

  await page.goto("/products");
  await page.getByRole("table").getByRole("button", { name: `2 variants of ${PRODUCT}` }).click();
  const dialog = page.getByRole("dialog", { name: `Variants of ${PRODUCT}` });
  await dialog.getByRole("switch", { name: `Sell ${PRODUCT} · 250 g` }).click();
  await expect(dialog.getByRole("listitem").filter({ hasText: "250 g" })).toContainText("Retired");
  await page.goto(`/orders/${order.id}`);
  await expect(page.getByRole("table").first().getByRole("row", { name: `${PRODUCT} · 250 g 2 pack ₱110.00 ₱220.00` })).toBeVisible();
  await page.context().close();

  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await expect(reseller.getByText(`${PRODUCT} · 500 g`, { exact: true })).toBeVisible();
  await expect(reseller.getByRole("spinbutton")).toHaveCount(1);
  await reseller.context().close();
});

test("another business cannot add to, label or retire this one's sizes", async () => {
  await createBusinessApi(OTHER, "Other Variant Foods");
  const own = await addProductApi(OTHER, "Tocino", "pack", 100);
  const before = (await ownerApi(OWNER, "/products")).body.items[0].variants;
  const change = { label: "Taken", active: false };
  expect((await ownerApi(OTHER, `/products/${productId}/variants`, { method: "POST", body: { label: "Taken", price: 1 } })).status).toBe(404);
  expect((await ownerApi(OTHER, `/products/${productId}/variants/${before[0].id}`, { method: "PUT", body: change })).status).toBe(404);
  expect((await ownerApi(OTHER, `/products/${own}/variants/${before[0].id}`, { method: "PUT", body: change })).status).toBe(404);
  expect((await ownerApi(OWNER, "/products")).body.items[0].variants).toEqual(before);
});
