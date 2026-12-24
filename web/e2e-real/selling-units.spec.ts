// Selling units through the real stack (plan PI9 B, E4): the owner sells one product by the pack and
// by the Case of 24, with a tier's price for the Case. A reseller on that tier orders by both, and
// the order, the production run, a delivery report and the orders file each name what was ordered.
import { readFile } from "node:fs/promises";
import { expect, test } from "@playwright/test";
import { addProductApi, addResellerApi, createBusinessApi, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "selling-units-owner";
const OTHER = "selling-units-other-owner";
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

test("the owner sells a product by a Case of 24 at ₱2,400, and at ₱2,200 to the tier Suki", async ({ browser }) => {
  await createBusinessApi(OWNER, "Case Test Foods");
  productId = await addProductApi(OWNER, PRODUCT, "pack", 110);
  await set("/units", "POST", { name: "Case", fractional: false });
  const suki = await set("/price-tiers", "POST", { name: "Suki" });
  const rosa = await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567");
  link = rosa.orderLink;
  await set(`/resellers/${rosa.id}/price-tier`, "PUT", { priceTierId: suki.id });

  const page = await signedIn(browser, OWNER);
  await page.goto("/products");
  const row = page.getByRole("table").getByRole("row", { name: new RegExp(PRODUCT) });
  await row.getByRole("button", { name: "None" }).click();
  await row.getByLabel(/^Minimum/).fill("20");
  await row.getByRole("button", { name: "Save" }).click();
  await expect(row.getByRole("button", { name: /20 pack/ })).toBeVisible();
  await row.getByRole("button", { name: `Selling units of ${PRODUCT}` }).click();
  const dialog = page.getByRole("dialog", { name: `Selling units of ${PRODUCT}` });
  await dialog.getByLabel("Unit", { exact: true }).selectOption("Case");
  await dialog.getByLabel("How many pack it contains").fill("24");
  await dialog.getByLabel("Price", { exact: true }).fill("2,400");
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  await expect(dialog.getByRole("listitem").filter({ hasText: "1 Case = 24 pack" })).toContainText("₱2,400.00");
  await dialog.getByRole("button", { name: "Done" }).click();

  await page.goto(`/price-tiers/${suki.id}`);
  const table = page.getByRole("table");
  await table.getByRole("row", { name: /Case of 24 pack/ }).getByRole("button", { name: "Base price" }).click();
  await table.getByLabel(`Tier price of ${PRODUCT}, Case`).fill("2200");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(table.getByRole("button", { name: "₱2,200.00" })).toBeVisible();
  await page.context().close();
});

test("2 pack are under the minimum of 20, and with 1 Case they are not", async ({ browser }) => {
  const page = await resellerPage(browser);
  await page.goto(link);
  await expect(page.getByText("Case of 24 pack · ₱2,200.00")).toBeVisible();
  await page.getByLabel(`Quantity of ${PRODUCT}, pack`).fill("2");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("alert")).toContainText("this order brings you to 2 pack");

  await page.getByLabel(`Quantity of ${PRODUCT}, Case`).fill("1");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "2 pack × ₱110.00" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "1 Case × ₱2,200.00" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "₱2,420.00" })).toBeVisible();
  await page.context().close();
});

test("the production run says 26 pack, and a report of both units shows both lines", async ({ browser }) => {
  [order] = (await ownerApi(OWNER, "/orders")).body.items;
  await set(`/orders/${order.id}/confirm`, "POST", undefined);
  const page = await signedIn(browser, OWNER);
  await page.goto(`/production-run?date=${order.deliveryDate}`);
  await expect(page.getByRole("row", { name: `${PRODUCT} pack 26 1` })).toBeVisible();

  await set(`/orders/${order.id}/deliver`, "POST", { paid: false });
  await page.goto(`/orders/${order.id}`);
  const table = page.getByRole("table").first();
  await expect(table.getByRole("row", { name: `${PRODUCT} 2 pack ₱110.00 ₱220.00` })).toBeVisible();
  await expect(table.getByRole("row", { name: `${PRODUCT} 1 Case ₱2,200.00 ₱2,200.00` })).toBeVisible();
  await page.getByRole("button", { name: "Report a short delivery" }).click();
  const dialog = page.getByRole("dialog", { name: "Report a short delivery" });
  await dialog.getByLabel(`Received quantity of ${PRODUCT}, Case`).fill("0");
  await dialog.getByLabel(`Received quantity of ${PRODUCT}, pack`).fill("1");
  await dialog.getByRole("button", { name: "File report" }).click();
  const report = page.getByRole("region", { name: "Delivery report" });
  await expect(report.getByRole("row", { name: `${PRODUCT} 0 of 1 Case ₱2,200.00 short` })).toBeVisible();
  await expect(report.getByRole("row", { name: `${PRODUCT} 1 of 2 pack ₱110.00 short` })).toBeVisible();
  await page.context().close();
});

test("the orders file ends each line with what the unit contains and the quantity in packs", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await page.goto("/reports");
  await page.getByLabel("From").fill(order.deliveryDate);
  await page.getByLabel("To", { exact: true }).fill(order.deliveryDate);
  const saved = page.waitForEvent("download");
  await page.getByRole("button", { name: "Orders", exact: true }).click();
  const [header, ...lines] = (await readFile((await (await saved).path())!, "utf8")).trimEnd().split("\r\n");
  expect(header).toMatch(/Contains"?,"?Base quantity"?,"?Base unit"?,"?Variant"?$/);
  expect(lines.map((line) => line.split(",").slice(-4).join(","))).toEqual(['1,2,"pack",""', '24,24,"pack",""']);
  await page.context().close();
});

test("another business cannot sell, price or order by this one's Case", async () => {
  await createBusinessApi(OTHER, "Other Case Foods");
  const own = await addProductApi(OTHER, "Tocino", "pack", 100);
  const [kase] = (await ownerApi(OWNER, "/units")).body.filter((unit: { name: string }) => unit.name === "Case");
  const [, sold] = (await ownerApi(OWNER, "/products")).body.items[0].sellingUnits;
  const added = { variantId: sold.variantId, unitId: kase.id, contains: 24, price: 1 };
  expect((await ownerApi(OTHER, `/products/${own}/selling-units`, { method: "POST", body: added })).status).toBe(404);
  expect((await ownerApi(OTHER, `/products/${productId}/selling-units`, { method: "POST", body: added })).status).toBe(404);
  expect((await ownerApi(OTHER, `/products/${productId}/selling-units/${sold.id}`, { method: "PUT", body: { price: 1 } })).status).toBe(404);
  expect((await ownerApi(OWNER, "/products")).body.items[0].sellingUnits[1]).toEqual(sold);
});
