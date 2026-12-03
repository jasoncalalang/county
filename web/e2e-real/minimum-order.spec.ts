// Minimum order per product (PD9) through the real stack: the owner sets minimums on the Products
// screen, the reseller's price list shows them, an order under one is refused by the API and makes
// no order, an order at it is placed, and a small top-up for the same delivery date is placed too.
// The reseller's browser runs no JavaScript.
import { expect, test } from "@playwright/test";
import { addProduct, addReseller, createBusiness, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "minimum-order-owner";
let link = "";

/**
 * The orders below are placed in real time and tallied by delivery date, which changes at the
 * cut-off. Setting the cut-off 12 hours from now in Manila keeps a run far from it, whatever the hour.
 */
async function cutoffTwelveHoursAway() {
  const manila = new Date(Date.now() + (8 + 12) * 3_600_000);
  const cutoff = `${String(manila.getUTCHours()).padStart(2, "0")}:${String(manila.getUTCMinutes()).padStart(2, "0")}`;
  const current = (await ownerApi(OWNER, "/settings")).body as { name: string; deliveryDays: number[] };
  const saved = await ownerApi(OWNER, "/settings", { method: "PUT", body: { name: current.name, cutoff, deliveryDays: current.deliveryDays } });
  expect(saved.status).toBe(200);
}

test("the owner sets a minimum when adding a product and from its row", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await createBusiness(page, "Minimum Test Foods");
  await cutoffTwelveHoursAway();
  await page.getByRole("link", { name: "Products" }).click();
  await addProduct(page, "Tocino", "kg", "320", "5");
  await addProduct(page, "Longganisa Hamonado", "pack", "120");
  const table = page.getByRole("table");
  await expect(table.getByRole("row", { name: /Tocino/ }).getByRole("button", { name: "5 kg" })).toBeVisible();

  const hamonado = table.getByRole("row", { name: /Longganisa Hamonado/ });
  await hamonado.getByRole("button", { name: "None" }).click();
  await table.getByLabel("Minimum of Longganisa Hamonado").fill("12");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(hamonado.getByRole("button", { name: "12 pack" })).toBeVisible();

  await page.reload();
  const saved = (await ownerApi(OWNER, "/products")).body.items as { name: string; minOrderQuantity: number }[];
  expect(saved.map((p) => [p.name, p.minOrderQuantity]).sort()).toEqual([
    ["Longganisa Hamonado", 12],
    ["Tocino", 5],
  ]);

  await page.getByRole("link", { name: "Resellers" }).click();
  link = await addReseller(page, "Aling Rosa", "0917 123 4567");
});

test("the price list shows the minimums, and an order under one is refused and makes no order", async ({ browser }) => {
  const page = await resellerPage(browser);
  await page.goto(link);
  await expect(page.getByText("kg · ₱320.00 · minimum 5 kg per delivery date")).toBeVisible();
  await expect(page.getByText("pack · ₱120.00 · minimum 12 pack per delivery date")).toBeVisible();

  // Both lines are short: the API names each, and the page links each to its row.
  await page.getByLabel("Quantity of Tocino").fill("3");
  await page.getByLabel("Quantity of Longganisa Hamonado").fill("2");
  await page.getByRole("button", { name: "Place order" }).click();
  const alert = page.getByRole("alert");
  await expect(alert).toContainText(/Tocino has a minimum of 5 kg per delivery date; this order brings you to 3 kg for \d{4}-\d{2}-\d{2}\./);
  await expect(alert).toContainText(/Longganisa Hamonado has a minimum of 12 pack per delivery date; this order brings you to 2 pack for \d{4}-\d{2}-\d{2}\./);
  await expect(page.getByLabel("Quantity of Tocino")).toHaveValue("3");
  await expect(page.getByLabel("Quantity of Longganisa Hamonado")).toHaveValue("2");
  expect((await ownerApi(OWNER, "/orders")).body.items).toEqual([]);
  await page.context().close();
});

test("an order at the minimum is placed, and a small top-up for the same date is placed too", async ({ browser }) => {
  const page = await resellerPage(browser);
  await page.goto(link);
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
  await page.context().close();

  const orders = (await ownerApi(OWNER, "/orders")).body.items as { number: number; items: { productName: string; quantity: number }[] }[];
  // Both are placed, and the API lists a status newest first.
  expect(orders.map((o) => [o.number, o.items.map((i) => i.quantity)])).toEqual([
    [2, [0.5]],
    [1, [5]],
  ]);
});
