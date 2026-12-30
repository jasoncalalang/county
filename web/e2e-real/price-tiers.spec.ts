// Price tiers through the real stack (PI1): the owner's screens, the reseller's price list and
// order, and the API's own refusals. Each test is a story on its own owner.
import { expect, test } from "@playwright/test";
import { API_URL } from "./env";
import {
  addProduct,
  addProductApi,
  addReseller,
  addResellerApi,
  baseSellingUnitApi,
  createBusiness,
  createBusinessApi,
  ownerApi,
  resellerPage,
  signedIn,
} from "./support";

async function addTierApi(sub: string, name: string): Promise<number> {
  const created = await ownerApi(sub, "/price-tiers", { method: "POST", body: { name } });
  expect(created.status).toBe(201);
  return created.body.id;
}

/** Where the tier price of a product by its base selling unit is set and cleared; the owner is `sub`. */
async function tierPricePathApi(sub: string, productId: number, tierId: number): Promise<string> {
  return `/products/${productId}/selling-units/${await baseSellingUnitApi(sub, productId)}/tier-prices/${tierId}`;
}

async function setTierPriceApi(sub: string, productId: number, tierId: number, price: number) {
  const set = await ownerApi(sub, await tierPricePathApi(sub, productId, tierId), { method: "PUT", body: { price } });
  expect(set.status).toBe(200);
}

async function assignTierApi(sub: string, resellerId: number, tierId: number) {
  const assigned = await ownerApi(sub, `/resellers/${resellerId}/price-tier`, { method: "PUT", body: { priceTierId: tierId } });
  expect(assigned.status).toBe(200);
}

test("R1: the owner gives a reseller her own prices, and a later change does not touch a placed order", async ({ browser }) => {
  const OWNER = "tiers-owner";
  const page = await signedIn(browser, OWNER);
  await createBusiness(page, "Tier Test Foods");
  await page.getByRole("link", { name: "Products" }).click();
  await addProduct(page, "Longganisa Hamonado", "pack", "120");
  await addProduct(page, "Tocino", "kg", "320");
  await page.getByRole("link", { name: "Resellers" }).click();
  const link = await addReseller(page, "Aling Rosa", "0917 123 4567");

  await page.getByRole("link", { name: "Products", exact: true }).click();
  await page.getByRole("link", { name: "Price tiers", exact: true }).click();
  await expect(page.getByRole("heading", { name: "No price tiers yet" })).toBeVisible();
  await page.getByRole("button", { name: "Add price tier" }).first().click();
  const add = page.getByRole("dialog", { name: "Add price tier" });
  await add.getByLabel("Name").fill("Suki");
  await add.getByRole("button", { name: "Add", exact: true }).click();
  const table = page.getByRole("table");
  await table.getByRole("row", { name: /Suki/ }).getByRole("link", { name: "Prices" }).click();
  const tocino = table.getByRole("row", { name: /Tocino/ });
  await tocino.getByRole("button", { name: "Base price" }).click();
  await table.getByLabel("Tier price of Tocino").fill("300");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(table.getByRole("button", { name: "₱300.00" })).toBeVisible();

  await page.getByRole("link", { name: "Resellers" }).click();
  const row = page.getByRole("row", { name: /Aling Rosa/ });
  await row.getByRole("button", { name: "Price tier", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Price tier for Aling Rosa" });
  await dialog.getByLabel("Price tier", { exact: true }).selectOption({ label: "Suki" });
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(row.getByRole("cell", { name: "Suki" })).toBeVisible();

  // The reseller, on a phone with JavaScript off: the tier price for Tocino, base for the rest.
  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await expect(reseller.locator("label", { hasText: "Tocino" })).toContainText("kg · ₱300.00");
  await expect(reseller.locator("label", { hasText: "Longganisa Hamonado" })).toContainText("pack · ₱120.00");
  await reseller.getByLabel("Quantity of Tocino").fill("2");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await expect(reseller.getByRole("cell", { name: "₱600.00" }).last()).toBeVisible();
  await reseller.context().close();

  // The owner changes the tier price; the placed order keeps what it was charged (ADR 0012).
  await page.getByRole("link", { name: "Products", exact: true }).click();
  await page.getByRole("link", { name: "Price tiers", exact: true }).click();
  await table.getByRole("row", { name: /Suki/ }).getByRole("link", { name: "Prices" }).click();
  await table.getByRole("row", { name: /Tocino/ }).getByRole("button", { name: "₱300.00" }).click();
  await table.getByLabel("Tier price of Tocino").fill("310");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(table.getByRole("button", { name: "₱310.00" })).toBeVisible();

  const orders = await ownerApi(OWNER, "/orders");
  expect(orders.body.items).toHaveLength(1);
  await page.goto(`/orders/${orders.body.items[0].id}`);
  await expect(page.getByText("₱600.00").first()).toBeVisible();
  await expect(page.getByText("₱300.00").first()).toBeVisible();
  await expect(page.getByText("₱310.00")).toHaveCount(0);
  await expect(page.getByText("₱620.00")).toHaveCount(0);

  // Clear sends the dashboard's DELETE; the real API answers 204 and the price goes back to base.
  await page.getByRole("link", { name: "Products", exact: true }).click();
  await page.getByRole("link", { name: "Price tiers", exact: true }).click();
  await table.getByRole("row", { name: /Suki/ }).getByRole("link", { name: "Prices" }).click();
  const cleared = page.waitForResponse((r) => r.request().method() === "DELETE" && /\/tier-prices\//.test(r.url()));
  await table.getByRole("row", { name: /Tocino/ }).getByRole("button", { name: "Clear" }).click();
  expect((await cleared).status()).toBe(204);
  await expect(table.getByRole("row", { name: /Tocino/ }).getByRole("button", { name: "Base price" })).toBeVisible();
  await expect(table.getByRole("button", { name: "Clear" })).toHaveCount(0);
  const [tier] = (await ownerApi(OWNER, "/price-tiers")).body;
  const after = (await ownerApi(OWNER, `/price-tiers/${tier.id}/prices`)).body;
  expect(after.products.find((p: { productName: string }) => p.productName === "Tocino").tierPrice).toBeNull();
});

test("R2: after Retire the reseller keeps the tier's prices, and nobody new can be given it", async ({ browser }) => {
  const OWNER = "tiers-retire-owner";
  await createBusinessApi(OWNER, "Retire Test Foods");
  await addProductApi(OWNER, "Longganisa Hamonado", "pack", 120);
  const tocino = await addProductApi(OWNER, "Tocino", "kg", 320);
  const rosa = await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567");
  const bert = await addResellerApi(OWNER, "Ka Bert", "0918 765 4321");
  const suki = await addTierApi(OWNER, "Suki");
  await addTierApi(OWNER, "Wholesale");
  await setTierPriceApi(OWNER, tocino, suki, 300);
  await assignTierApi(OWNER, rosa.id, suki);

  const page = await signedIn(browser, OWNER);
  await page.goto("/price-tiers");
  const row = page.getByRole("table").getByRole("row", { name: /Suki/ });
  await row.getByRole("button", { name: "Retire" }).click();
  const question = page.getByRole("dialog", { name: "Retire Suki?" });
  await expect(question.getByText("1 reseller keeps its prices until you move them.")).toBeVisible();
  await question.getByRole("button", { name: "Retire" }).click();
  await expect(row.getByText("Retired", { exact: true })).toBeVisible();
  await expect(row.getByRole("button")).toHaveCount(0);

  // She is still shown on it, and still charged its price.
  await page.goto("/resellers");
  await expect(page.getByRole("row", { name: /Aling Rosa/ }).getByRole("cell", { name: "Suki (retired)" })).toBeVisible();
  const reseller = await resellerPage(browser);
  await reseller.goto(rosa.orderLink);
  await expect(reseller.locator("label", { hasText: "Tocino" })).toContainText("kg · ₱300.00");
  await reseller.getByLabel("Quantity of Tocino").fill("2");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await expect(reseller.getByRole("cell", { name: "₱600.00" }).last()).toBeVisible();
  await reseller.context().close();

  // Another reseller is not offered it, and the API refuses it too.
  await page.getByRole("row", { name: /Ka Bert/ }).getByRole("button", { name: "Price tier", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Price tier for Ka Bert" });
  await expect(dialog.getByLabel("Price tier", { exact: true }).locator("option")).toHaveText(["Base prices", "Wholesale"]);
  const refused = await ownerApi(OWNER, `/resellers/${bert.id}/price-tier`, { method: "PUT", body: { priceTierId: suki } });
  expect(refused.status).toBe(422);
  expect(refused.body.errors.priceTierId).toBeTruthy();
  const after = (await ownerApi(OWNER, "/resellers")).body.items.find((r: { id: number }) => r.id === bert.id);
  expect(after.priceTierId).toBeNull();
});

test("R3: another owner cannot see or reach a tier, its prices, or an assignment", async ({ browser }) => {
  const A = "tiers-isolation-a";
  const B = "tiers-isolation-b";
  await createBusinessApi(A, "A Foods");
  const aProduct = await addProductApi(A, "A Tocino", "kg", 320);
  const aReseller = await addResellerApi(A, "A Reseller", "0917 000 1111");
  const aTier = await addTierApi(A, "A Suki");
  await setTierPriceApi(A, aProduct, aTier, 300);
  await assignTierApi(A, aReseller.id, aTier);

  await createBusinessApi(B, "B Foods");
  const bProduct = await addProductApi(B, "B Pancit", "pack", 50);
  const bReseller = await addResellerApi(B, "B Reseller", "0918 000 2222");

  const other = await signedIn(browser, B);
  await other.goto("/price-tiers");
  await expect(other.getByRole("heading", { name: "No price tiers yet" })).toBeVisible();
  await expect(other.getByText("A Suki")).toHaveCount(0);
  await other.goto(`/price-tiers/${aTier}`);
  await expect(other.getByRole("heading", { name: "Price tier not found" })).toBeVisible();
  await expect(other.getByText("A Suki")).toHaveCount(0);
  await expect(other.getByText("A Tocino")).toHaveCount(0);
  await expect(other.getByText("₱300.00")).toHaveCount(0);
  await expect(other.getByText("₱320.00")).toHaveCount(0);

  const bTier = await addTierApi(B, "B Tier");
  const attempts: [string, string, unknown?][] = [
    ["PUT", `/price-tiers/${aTier}`, { name: "Taken over" }],
    ["GET", `/price-tiers/${aTier}/prices`],
    ["PUT", await tierPricePathApi(B, bProduct, aTier), { price: 1 }],
    ["PUT", await tierPricePathApi(A, aProduct, bTier), { price: 1 }],
    ["DELETE", await tierPricePathApi(B, bProduct, aTier)],
    ["DELETE", await tierPricePathApi(A, aProduct, bTier)],
    ["PUT", `/resellers/${bReseller.id}/price-tier`, { priceTierId: aTier }],
    ["PUT", `/resellers/${aReseller.id}/price-tier`, { priceTierId: bTier }],
    ["PUT", `/resellers/${aReseller.id}/price-tier`, { priceTierId: null }],
  ];
  for (const [method, path, body] of attempts) {
    expect((await ownerApi(B, path, { method, body })).status, `${method} ${path}`).toBe(404);
  }

  // A's data is as it was.
  expect((await ownerApi(A, "/price-tiers")).body).toEqual([{ id: aTier, name: "A Suki", active: true }]);
  const prices = (await ownerApi(A, `/price-tiers/${aTier}/prices`)).body;
  expect(prices.products).toEqual([
    {
      productId: aProduct,
      productName: "A Tocino",
      variantId: expect.any(Number),
      variantLabel: "",
      unit: "kg",
      basePrice: 320,
      tierPrice: 300,
      sellingUnitId: expect.any(Number),
      sellingUnits: [],
    },
  ]);
  const resellers = (await ownerApi(A, "/resellers")).body.items;
  expect(resellers.find((r: { id: number }) => r.id === aReseller.id).priceTierId).toBe(aTier);
  // B's own data is untouched too.
  expect((await ownerApi(B, `/price-tiers/${bTier}/prices`)).body.products[0].tierPrice).toBeNull();
  expect((await ownerApi(B, "/resellers")).body.items[0].priceTierId).toBeNull();

  // No token, no answer.
  expect((await fetch(`${API_URL}/price-tiers`)).status).toBe(401);
});

test("R4: the API refuses the prices and names the screens refuse, and the tier is unchanged", async () => {
  const OWNER = "tiers-validation-owner";
  await createBusinessApi(OWNER, "Validation Foods");
  const tocino = await addProductApi(OWNER, "Tocino", "kg", 320);
  const suki = await addTierApi(OWNER, "Suki");
  await setTierPriceApi(OWNER, tocino, suki, 300);

  for (const price of [0, 0.001, 10000000000]) {
    const refused = await ownerApi(OWNER, await tierPricePathApi(OWNER, tocino, suki), { method: "PUT", body: { price } });
    expect(refused.status, `price ${price}`).toBe(422);
    expect(refused.body.errors.price, `price ${price}`).toBeTruthy();
  }
  const prices = (await ownerApi(OWNER, `/price-tiers/${suki}/prices`)).body;
  expect(prices.products[0].tierPrice).toBe(300);

  for (const name of ["", "   ", "x".repeat(81)]) {
    const created = await ownerApi(OWNER, "/price-tiers", { method: "POST", body: { name } });
    expect(created.status, `create "${name}"`).toBe(422);
    expect(created.body.errors.name, `create "${name}"`).toBeTruthy();
    const renamed = await ownerApi(OWNER, `/price-tiers/${suki}`, { method: "PUT", body: { name } });
    expect(renamed.status, `rename "${name}"`).toBe(422);
    expect(renamed.body.errors.name, `rename "${name}"`).toBeTruthy();
  }
  expect((await ownerApi(OWNER, "/price-tiers")).body).toEqual([{ id: suki, name: "Suki", active: true }]);
});
