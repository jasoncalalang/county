// Stock on hand through the real stack (plan PI11, E2 and E3): the owner tracks a product sold by the pack
// and by a Case of 24, and what she receives and counts, an order that is delivered and a colleague's
// change meanwhile all show in its figures and its history. A reseller, with no JavaScript, is refused
// an order and a quote for more than is available, and has both once it is received. Another business
// sees none of it.
import { expect, test, type Page } from "@playwright/test";
import { addProductApi, addResellerApi, baseSellingUnitApi, createBusinessApi, firstBranchApi, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "stock-owner";
const OTHER = "stock-other-owner";
const PRODUCT = "Longganisa Hamonado";
const MARKUP = "<img src=x onerror=alert(1)>";
let productId = 0;
let variantId = 0;
let resellerId = 0;
let link = "";

/** Calls the owner API for set-up, which has to work. */
async function set(path: string, method: string, body?: unknown) {
  const answer = await ownerApi(OWNER, path, { method, body });
  expect(answer.status, `${method} ${path}`).toBeLessThan(300);
  return answer.body;
}

const stockRow = (page: Page) => page.getByRole("table").getByRole("row").filter({ has: page.getByRole("link", { name: PRODUCT }) });
const movement = (page: Page, what: RegExp) => page.getByRole("table", { name: "History" }).getByRole("row", { name: what });

test("the owner tracks a product from a count that knows what an open order holds", async ({ browser }) => {
  await createBusinessApi(OWNER, "Stock Test Foods");
  productId = await addProductApi(OWNER, PRODUCT, "pack", 110);
  variantId = (await ownerApi(OWNER, "/products")).body.items[0].variants[0].id;
  const unitId = (await set("/units", "POST", { name: "Case", fractional: false })).id;
  await set(`/products/${productId}/selling-units`, "POST", { variantId, unitId, contains: 24, price: 2400 });
  ({ id: resellerId, orderLink: link } = await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567"));
  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await reseller.getByLabel(`Quantity of ${PRODUCT}, pack`).fill("6");
  await reseller.getByLabel(`Quantity of ${PRODUCT}, Case`).fill("1");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await reseller.context().close();

  const page = await signedIn(browser, OWNER);
  await page.goto("/products");
  await page.getByRole("table").getByRole("button", { name: `Track stock, ${PRODUCT}` }).click();
  const start = page.getByRole("dialog", { name: `Track the stock of ${PRODUCT}` });
  await start.getByLabel(PRODUCT).fill("40");
  await expect(start.getByText("30 promised, so 10 available")).toBeVisible();
  await start.getByRole("button", { name: "Start tracking" }).click();
  await expect(start).toBeHidden();
  await page.getByRole("link", { name: "Stock", exact: true }).click();
  await expect(stockRow(page)).toContainText("40 on hand, 30 promised, 10 available");
  await page.context().close();
});

test("the order is delivered, and on hand falls by its packs and its Case", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  const [order] = (await ownerApi(OWNER, "/orders")).body.items;
  await page.goto(`/orders/${order.id}`);
  await page.getByRole("button", { name: "Confirm" }).click();
  await page.getByRole("button", { name: "Deliver" }).click();
  await page.getByRole("dialog", { name: "Deliver order #1?" }).getByRole("button", { name: "Deliver", exact: true }).click();
  await expect(page.getByRole("button", { name: "Record payment" })).toBeVisible();

  await page.goto("/stock");
  await expect(stockRow(page)).toContainText("10 on hand, 0 promised, 10 available");
  await stockRow(page).getByRole("link", { name: PRODUCT }).click();
  await expect(movement(page, /^Delivered order #1 to Aling Rosa -30 10 .*E2E Owner \(owner\)/)).toBeVisible();
  await expect(movement(page, /^First count \+40 40 /)).toBeVisible();
  await expect(page.getByText("No open order holds it.")).toBeVisible();
  await page.context().close();
});

test("the owner receives with a note, sets a reorder point, and a count that was overtaken says what is on hand now", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await page.goto("/stock");
  const row = stockRow(page);
  await row.getByRole("button", { name: "Received or removed" }).click();
  const adjust = page.getByRole("dialog", { name: `Received or removed: ${PRODUCT}` });
  await adjust.getByLabel("Reason").selectOption("Lost");
  await adjust.getByLabel("Quantity in pack").fill("11");
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(adjust.getByText("Only 10 on hand: count the stock instead")).toBeVisible();
  await adjust.getByLabel("Reason").selectOption("Received");
  await adjust.getByLabel("Quantity in pack").fill("5");
  await adjust.getByLabel("Note (optional)").fill(MARKUP);
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(row).toContainText("15 on hand");

  await row.getByRole("button", { name: "Reorder point" }).click();
  const point = page.getByRole("dialog", { name: `Reorder point of ${PRODUCT}` });
  await point.getByLabel("Order again at, in pack").fill("20");
  await point.getByRole("button", { name: "Save" }).click();
  await expect(row).toContainText("Low: order again at 20");

  await row.getByRole("button", { name: "Count", exact: true }).click();
  const count = page.getByRole("dialog", { name: `Count ${PRODUCT}` });
  await expect(count.getByText("15 on hand, 0 promised, 15 available")).toBeVisible();
  await count.getByLabel("Counted in pack").fill("12");
  await set(`/stock/${variantId}/adjustments`, "POST", { branchId: await firstBranchApi(OWNER), reason: "damaged", quantity: 2, idempotencyKey: crypto.randomUUID() });
  await count.getByRole("button", { name: "Save" }).click();
  await expect(count.getByRole("alert")).toContainText("On hand is now 13.");
  await count.getByRole("button", { name: "Save" }).click();
  await expect(count).toBeHidden();
  await expect(row).toContainText("12 on hand");

  await row.getByRole("link", { name: PRODUCT }).click();
  await expect(movement(page, /^Received .*\+5 15 /)).toContainText(MARKUP);
  await expect(movement(page, /^Counted -1 12 /)).toBeVisible();
  await expect(page.locator("img[src=x]")).toHaveCount(0);

  await page.goto("/audit-log");
  const table = page.getByRole("table");
  await expect(table.getByText(`Started tracking the stock of product ${PRODUCT}`)).toBeVisible();
  await expect(table.getByText("Reorder point: none → 20")).toBeVisible();
  await page.context().close();
});

/** Receives some of the product on the Stock screen. */
async function receive(page: Page, quantity: string, figures: string) {
  await page.goto("/stock");
  await stockRow(page).getByRole("button", { name: "Received or removed" }).click();
  const adjust = page.getByRole("dialog", { name: `Received or removed: ${PRODUCT}` });
  await adjust.getByLabel("Reason").selectOption("Received");
  await adjust.getByLabel("Quantity in pack").fill(quantity);
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(stockRow(page)).toContainText(figures);
}

/** Nothing on the reseller's page is wider than the phone it is on. */
const fits = async (page: Page) => expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);

test("a reseller is refused more than is left, and has the same order once it is received", async ({ browser }) => {
  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await expect(reseller.locator("body")).not.toContainText(/available|on hand|left/);
  await reseller.getByLabel(`Quantity of ${PRODUCT}, Case`).fill("1");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("alert")).toHaveText(`Only 12 pack of ${PRODUCT} left: not enough for one Case.`);
  await reseller.getByLabel(`Quantity of ${PRODUCT}, Case`).fill("");
  await reseller.getByLabel(`Quantity of ${PRODUCT}, pack`).fill("13");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("alert").getByRole("link", { name: `Only 12 pack of ${PRODUCT} left.` })).toBeVisible();
  await expect(reseller.getByLabel(`Quantity of ${PRODUCT}, pack`)).toHaveValue("13");
  await fits(reseller);
  expect((await ownerApi(OWNER, "/orders")).body.items).toHaveLength(1);

  const page = await signedIn(browser, OWNER);
  await receive(page, "3", "15 on hand, 0 promised, 15 available");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #2 placed" })).toBeVisible();
  await page.reload();
  await expect(stockRow(page)).toContainText("15 on hand, 13 promised, 2 available");
  await page.context().close();
  await reseller.context().close();
});

test("a quote for more than is left stays open, and is accepted once it is received", async ({ browser }) => {
  const lines = [{ sellingUnitId: await baseSellingUnitApi(OWNER, productId), quantity: 5 }];
  const { id } = await set("/quotes", "POST", { resellerId, lines, note: "", expiresOn: "2099-01-01" });
  await set(`/quotes/${id}/send`, "POST");
  const reseller = await resellerPage(browser);
  await reseller.goto(`${link}/quotes/${id}`);
  await reseller.getByRole("button", { name: "Accept and place order" }).click();
  await expect(reseller.getByRole("alert")).toHaveText(`Your order was not placed.Only 2 pack of ${PRODUCT} left.`);
  await expect(reseller.getByText("can no longer be accepted")).toHaveCount(0);
  await fits(reseller);

  const page = await signedIn(browser, OWNER);
  await receive(page, "3", "18 on hand, 13 promised, 5 available");
  await reseller.getByRole("button", { name: "Accept and place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #3 placed" })).toBeVisible();
  await page.reload();
  await expect(stockRow(page)).toContainText("18 on hand, 18 promised, 0 available");
  await page.context().close();
  await reseller.context().close();
});

test("a counted product keeps its unit, also once it is no longer tracked", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  const plain = await addProductApi(OWNER, "Tocino", "pack", 90);
  const { variants } = await set(`/products/${plain}/stock`, "GET");
  await set(`/products/${plain}/stock-tracking/start`, "POST", { counts: [{ variantId: variants[0].id, branchId: variants[0].branchId, counted: 7, expectedCommitted: 0 }] });
  await page.goto("/products");
  const table = page.getByRole("table");
  await table.getByRole("button", { name: "Stop tracking, Tocino" }).click();
  await page.getByRole("dialog", { name: "Stop tracking the stock of Tocino?" }).getByRole("button", { name: "Stop tracking" }).click();
  await expect(table.getByRole("button", { name: "Track stock, Tocino" })).toBeVisible();
  await table.getByRole("row", { name: /Tocino/ }).getByRole("button", { name: "pack", exact: true }).click();
  await table.getByLabel("Unit of Tocino").selectOption("kg");
  await expect(page.getByText("This product is in use; its unit cannot change.")).toBeVisible();
  await page.context().close();
});

test("another business finds none of it, on the screens and through the API", async ({ browser }) => {
  await createBusinessApi(OTHER, "Other Stock Foods");
  await addProductApi(OTHER, "Tocino", "pack", 100);
  const before = await set(`/products/${productId}/stock`, "GET");
  // Their own branch, which is all that their request can get right.
  const branchId = await firstBranchApi(OTHER);
  const idempotencyKey = crypto.randomUUID();
  const calls: [path: string, method: string, body?: unknown][] = [
    [`/products/${productId}/stock`, "GET"],
    [`/stock/${variantId}/movements`, "GET"],
    [`/stock/${variantId}/open-orders`, "GET"],
    [`/stock/${variantId}/adjustments`, "POST", { branchId, reason: "lost", quantity: 1, idempotencyKey }],
    [`/stock/${variantId}/counts`, "POST", { branchId, counted: 0, expectedOnHand: 12, idempotencyKey }],
    [`/stock/${variantId}/reorder-point`, "PUT", { branchId, reorderPoint: 1 }],
    [`/products/${productId}/stock-tracking/start`, "POST", { counts: [{ variantId, branchId, counted: 1, expectedCommitted: 0 }] }],
    [`/products/${productId}/stock-tracking/stop`, "POST"],
  ];
  for (const [path, method, body] of calls) expect((await ownerApi(OTHER, path, { method, body })).status, `${method} ${path}`).toBe(404);
  expect((await ownerApi(OTHER, "/stock")).body.items).toEqual([]);
  expect(await set(`/products/${productId}/stock`, "GET")).toEqual(before);

  const page = await signedIn(browser, OTHER);
  await page.goto(`/stock/${variantId}?product=${productId}`);
  await expect(page.getByRole("heading", { name: "Stock not found" })).toBeVisible();
  await expect(page.getByText(PRODUCT)).toHaveCount(0);
  await page.goto("/stock");
  await expect(page.getByRole("heading", { name: "No product is tracked yet" })).toBeVisible();
  await page.context().close();
});
