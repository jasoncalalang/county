// Recipes through the real stack (plan PI13 A, A40): the owner adds what she makes Tocino of, which is
// not for sale, and writes the recipe; an order of 96 then says what the kitchen needs and what is short.
// The reseller's page never names an ingredient until one is put on sale, and another business reaches
// neither the recipe nor what is in it.
import { expect, test, type Page } from "@playwright/test";
import { addProductApi, addResellerApi, createBusinessApi, firstBranchApi, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "recipes-owner";
const OTHER = "recipes-other-owner";
let tocino = { id: 0, variantId: 0 };
let link = "";

const row = (page: Page, name: string) => page.getByRole("table").getByRole("row").filter({ hasText: name });

async function productNamed(name: string) {
  const products = (await ownerApi(OWNER, "/products")).body.items as { id: number; name: string; variants: { id: number }[] }[];
  const { id, variants } = products.find((product) => product.name === name)!;
  return { id, variantId: variants[0].id };
}

/** Adds a product that is not for sale from the Products page. */
async function addIngredient(page: Page, name: string, unit: string) {
  await page.getByRole("button", { name: "Add product" }).click();
  const add = page.getByRole("dialog", { name: "Add product" });
  await add.getByLabel("Name").fill(name);
  await add.getByLabel("Unit").selectOption({ label: unit });
  await add.getByRole("switch", { name: "Not for sale" }).check();
  await add.getByRole("button", { name: "Add", exact: true }).click();
  await expect(row(page, name).getByText("Not for sale")).toBeVisible();
  await expect(row(page, name).getByRole("button", { name: "No price" })).toBeVisible();
}

test("the owner adds ingredients that are not for sale and writes what 48 pack of Tocino take", async ({ browser }) => {
  await createBusinessApi(OWNER, "Kitchen Test Foods");
  await addProductApi(OWNER, "Tocino", "pack", 110);
  tocino = await productNamed("Tocino");
  link = (await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567")).orderLink;

  const page = await signedIn(browser, OWNER);
  await page.goto("/products");
  await addIngredient(page, "Pork", "kg");
  await addIngredient(page, "Casing", "pc");
  await addIngredient(page, "Flour", "kg");
  await row(page, "Tocino").getByRole("link", { name: "Recipe of Tocino" }).click();
  await expect(page.getByRole("heading", { name: "Recipe of Tocino" })).toBeVisible();
  await page.getByLabel("A batch makes").fill("48");
  const lines = page.getByRole("list", { name: "Ingredients" }).getByRole("listitem");
  for (const [i, [name, unit, quantity]] of [["Pork", "kg", "10"], ["Casing", "pc", "50"]].entries()) {
    if (i > 0) await page.getByRole("button", { name: "Add ingredient" }).click();
    await lines.nth(i).getByLabel("Ingredient").selectOption(name);
    await lines.nth(i).getByLabel(`Quantity in ${unit}`).fill(quantity);
  }
  await page.getByRole("button", { name: "Save recipe" }).click();
  await expect(page.getByRole("button", { name: "Remove recipe" })).toBeVisible();
  await page.reload();
  await expect(page.getByLabel("A batch makes")).toHaveValue("48");
  await expect(lines.nth(1).getByLabel("Quantity in pc")).toHaveValue("50");
  await page.context().close();
});

test("a reseller sees no ingredient, and her order of 96 says what the kitchen needs and what is short", async ({ browser }) => {
  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await expect(reseller.getByRole("spinbutton")).toHaveCount(1);
  await expect(reseller.locator("body")).not.toContainText(/Pork|Casing|Flour|recipe|ingredient/i);
  await reseller.getByLabel("Quantity of Tocino").fill("96");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await reseller.context().close();

  const pork = await productNamed("Pork");
  const counts = [{ variantId: pork.variantId, branchId: await firstBranchApi(OWNER), counted: 15, expectedCommitted: 0 }];
  expect((await ownerApi(OWNER, `/products/${pork.id}/stock-tracking/start`, { method: "POST", body: { counts } })).status).toBe(200);
  const [order] = (await ownerApi(OWNER, "/orders")).body.items;
  expect((await ownerApi(OWNER, `/orders/${order.id}/confirm`, { method: "POST" })).status).toBe(200);

  const page = await signedIn(browser, OWNER);
  await page.goto(`/production-run?date=${order.deliveryDate}`);
  const needed = page.getByRole("region", { name: "Ingredients for what is left to make" }).getByRole("listitem");
  await expect(needed).toHaveText(["Porkneeds 20 kg, 15 on hand, short by 5", "Casingneeds 100 pc, not tracked"]);
  await page.context().close();
});

test("flour gets its first price with a yes, and only then is it on the reseller's page", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await page.goto("/products");
  await row(page, "Flour").getByRole("button", { name: "No price" }).click();
  await row(page, "Flour").getByLabel("Price of Flour").fill("50");
  await row(page, "Flour").getByRole("button", { name: "Save" }).click();
  const ask = page.getByRole("dialog", { name: "Put Flour on sale?" });
  await expect(ask.getByText("Sell Flour at ₱50.00 per kg? It will be on every reseller's price list.")).toBeVisible();
  await ask.getByRole("button", { name: "Put on sale" }).click();
  await expect(row(page, "Flour").getByRole("button", { name: "₱50.00" })).toBeVisible();
  await expect(row(page, "Flour").getByText("Not for sale")).toHaveCount(0);

  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await expect(reseller.getByLabel("Quantity of Flour")).toBeVisible();
  await expect(reseller.locator("body")).not.toContainText(/Pork|Casing/);
  await reseller.context().close();

  await page.goto("/audit-log");
  await expect(page.getByText("Saved the recipe of product Tocino").first()).toBeVisible();
  await expect(page.getByText("A batch makes: none → 48").first()).toBeVisible();
  await page.context().close();
});

test("another business reaches neither the recipe nor what is in it", async () => {
  await createBusinessApi(OTHER, "Other Kitchen Foods");
  const own = await addProductApi(OTHER, "Tocino", "pack", 100);
  const [{ variants }] = (await ownerApi(OTHER, "/products")).body.items;
  const path = `/products/${tocino.id}/variants/${tocino.variantId}/recipe`;
  const before = (await ownerApi(OWNER, path)).body;
  const theirs = { yield: 1, lines: [{ ingredientVariantId: before.lines[0].ingredientVariantId, quantity: 1 }] };
  expect((await ownerApi(OTHER, path)).status).toBe(404);
  expect((await ownerApi(OTHER, path, { method: "PUT", body: theirs })).status).toBe(404);
  expect((await ownerApi(OTHER, path, { method: "DELETE" })).status).toBe(404);
  expect((await ownerApi(OTHER, `/products/${own}/variants/${variants[0].id}/recipe`, { method: "PUT", body: theirs })).status).toBe(404);
  expect((await ownerApi(OWNER, path)).body).toEqual(before);
});
