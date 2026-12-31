// What was made, through the real stack (plan PI13 B, B34): the owner records the day's Tocino, short of Pork,
// into a lot; the day, its ingredients and the stock follow; a tray made on no day then takes of that lot, and
// the lot's page leads to both runs. The expiry typed is the page's date plus days, since no clock is pinned
// here. The reseller's page says nothing of it, and another business reaches none of it.
import { expect, test, type Page } from "@playwright/test";
import { formatDate, manilaDate } from "../lib/format";
import { addProductApi, addResellerApi, createBusinessApi, firstBranchApi, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "production-owner";
const OTHER = "production-other-owner";
const EXPIRES = manilaDate(new Date(Date.now() + 30 * 86_400_000));
const LOT = `B7, expires ${formatDate(EXPIRES)}`;
type Goods = { id: number; variantId: number };
let tocino: Goods;
let pork: Goods;
let tray: Goods;
let link = "";

const line = (page: Page, region: string, name: string) => page.getByRole("region", { name: region }).getByRole("listitem").filter({ hasText: name });
const dayRow = (page: Page, name: string) => page.getByRole("table").first().getByRole("row").filter({ hasText: name });
const movement = (page: Page, what: RegExp) => page.getByRole("table", { name: "History" }).getByRole("row", { name: what });

async function goods(name: string): Promise<Goods> {
  const products = (await ownerApi(OWNER, "/products")).body.items as { id: number; name: string; variants: { id: number }[] }[];
  const { id, variants } = products.find((product) => product.name === name)!;
  return { id, variantId: variants[0].id };
}

/** Counts what there is of a product, which tracks its stock. */
async function track({ id, variantId }: Goods, counted: number) {
  const { variants } = (await ownerApi(OWNER, `/products/${id}/stock`)).body;
  const counts = [{ variantId, branchId: await firstBranchApi(OWNER), counted, expectedCommitted: variants[0].committed }];
  expect((await ownerApi(OWNER, `/products/${id}/stock-tracking/start`, { method: "POST", body: { counts } })).status).toBe(200);
}

async function writeRecipe(made: Goods, makes: number, lines: [Goods, number][]) {
  const body = { yield: makes, lines: lines.map(([{ variantId }, quantity]) => ({ ingredientVariantId: variantId, quantity })) };
  expect((await ownerApi(OWNER, `/products/${made.id}/variants/${made.variantId}/recipe`, { method: "PUT", body })).status).toBe(200);
}

test("the owner records what the day made, short of an ingredient, into a lot, and the day follows", async ({ browser }) => {
  await createBusinessApi(OWNER, "Smokehouse Test Foods");
  await addProductApi(OWNER, "Tocino", "pack", 110);
  await addProductApi(OWNER, "Party tray", "pc", 900);
  await addProductApi(OWNER, "Pork", "kg", 300);
  [tocino, pork, tray] = [await goods("Tocino"), await goods("Pork"), await goods("Party tray")];
  await writeRecipe(tocino, 48, [[pork, 10]]);
  await writeRecipe(tray, 1, [[tocino, 3]]);
  link = (await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567")).orderLink;
  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await reseller.getByLabel("Quantity of Tocino").fill("96");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await reseller.context().close();
  const [order] = (await ownerApi(OWNER, "/orders")).body.items;
  expect((await ownerApi(OWNER, `/orders/${order.id}/confirm`, { method: "POST" })).status).toBe(200);
  await track(pork, 15);
  await track(tocino, 0);
  expect((await ownerApi(OWNER, `/products/${tocino.id}/lot-tracking/start`, { method: "POST" })).status).toBe(200);

  const page = await signedIn(browser, OWNER);
  await page.goto(`/production-run?date=${order.deliveryDate}`);
  await expect(line(page, "Ingredients for what is left to make", "Pork")).toContainText("needs 20 kg, 15 on hand, short by 5");
  await dayRow(page, "Tocino").getByRole("button", { name: "Made, Tocino" }).click();
  const dialog = page.getByRole("dialog", { name: "Made: Tocino" });
  await expect(dialog.getByLabel("Made in pack")).toHaveValue("96");
  await expect(dialog.getByLabel("Pork used in kg")).toHaveValue("20");
  await expect(dialog.getByText("Pork: 15 on hand, this takes 20: 5 short")).toBeVisible();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByText("Give a lot code or an expiry date.")).toBeVisible();
  await dialog.getByLabel("Lot code").fill("B7");
  await dialog.getByLabel("Expiry date").fill(EXPIRES);
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();

  await expect(dayRow(page, "Tocino")).toContainText("made 96 of 96");
  await expect(dayRow(page, "Tocino")).toContainText("96 on hand");
  await expect(page.getByRole("region", { name: "Ingredients for what is left to make" })).toHaveCount(0);
  await expect(line(page, "What was made", "96 pack Tocino")).toBeVisible();
  await dayRow(page, "Tocino").getByRole("button", { name: "Made, Tocino" }).click();
  await expect(dialog.getByLabel("Made in pack")).toHaveValue("");
  await page.context().close();
});

test("a tray made on no day takes of the lot, and the lot's page leads to both runs", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await page.goto("/production-run?date=2099-01-05");
  await expect(page.getByRole("heading", { name: /^Nothing to make for/ })).toBeVisible();
  await page.getByRole("button", { name: "Make something else" }).click();
  const dialog = page.getByRole("dialog", { name: "Make something else" });
  await dialog.getByLabel("What was made").selectOption("Party tray");
  await dialog.getByLabel("Made in pc").fill("2");
  await expect(dialog.getByLabel("Tocino used in pack")).toHaveValue("6");
  await dialog.getByLabel("Tocino used in pack").fill("5");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(line(page, "What was made", "2 pc Party tray")).toBeVisible();

  await page.goto("/stock");
  await expect(page.getByRole("table").getByRole("row").filter({ hasText: "Pork" })).toContainText("-5 on hand");
  await page.goto(`/stock/${tocino.variantId}?product=${tocino.id}`);
  await page.getByRole("table", { name: "Lots" }).getByRole("link", { name: LOT }).click();
  await expect(page.getByRole("heading", { name: LOT, level: 1 })).toBeVisible();
  await expect(page.getByText("91 pack in this lot")).toBeVisible();
  await movement(page, /^Used to make · the run -5 /).getByRole("link", { name: "the run" }).click();
  await expect(page.getByRole("heading", { name: "2 pc Party tray", level: 1 })).toBeVisible();
  await expect(page.getByRole("list", { name: "What went in" }).getByRole("listitem")).toHaveText(["Tocinoplanned 6 pack, used 5 pack"]);
  await page.goBack();
  await movement(page, /^Made · the run \+96 /).getByRole("link", { name: "the run" }).click();
  await expect(page.getByRole("heading", { name: "96 pack Tocino", level: 1 })).toBeVisible();
  await expect(page.getByText(`Lot: ${LOT}`)).toBeVisible();
  await expect(page.getByRole("list", { name: "What went in" }).getByRole("listitem")).toHaveText(["Porkplanned 20 kg, used 20 kg"]);
  await page.context().close();
});

test("another business reaches no run and makes nothing of this one's, and the reseller reads nothing of it", async ({ browser }) => {
  await createBusinessApi(OTHER, "Other Smokehouse Foods");
  const before = (await ownerApi(OWNER, "/production-runs")).body;
  expect(before.items).toHaveLength(2);
  expect((await ownerApi(OTHER, "/production-runs")).body).toEqual({ items: [], nextCursor: null });
  expect((await ownerApi(OTHER, `/production-runs/${before.items[0].id}`)).status).toBe(404);
  const body = { variantId: tocino.variantId, produced: 1, lotCode: "C3", lines: [{ ingredientVariantId: pork.variantId, used: 1 }], idempotencyKey: crypto.randomUUID() };
  expect((await ownerApi(OTHER, "/production-runs", { method: "POST", body })).status).toBe(404);
  expect((await ownerApi(OWNER, "/production-runs")).body).toEqual(before);
  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await expect(reseller.locator("body")).toContainText("Tocino");
  await expect(reseller.locator("body")).not.toContainText(/\bmade\b|\bB7\b|recipe|ingredient/i);
  await reseller.context().close();
});
