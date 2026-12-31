// Lots and expiry through the real stack (plan PI12 A, E2): the owner turns the lots of a tracked product
// on and receives two, 60 and then 30 days ahead; an order takes the one that expires first until it is
// empty and the rest out of the other. The dates are worked out from today in Manila, weeks clear of it,
// since no clock is pinned here. The reseller's page says nothing of any of it, and another business
// reaches none of it. Goods a week expired are not offered (PI12 B, E4): the reseller is refused them in
// the words of any shortage, the owner writes them off and sorts the rest, and the lot's page then names
// who received of it.
import { expect, test, type Page } from "@playwright/test";
import { formatDate, manilaDate } from "../lib/format";
import { addProductApi, addResellerApi, createBusinessApi, firstBranchApi, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "lots-owner";
const OTHER = "lots-other-owner";
const PRODUCT = "Tocino";
const daysAhead = (days: number) => manilaDate(new Date(Date.now() + days * 86_400_000));
const SOON = daysAhead(30);
const LATER = daysAhead(60);
const EARLIER_LOT = `A1, expires ${formatDate(SOON)}`;
const LATER_LOT = `B2, expires ${formatDate(LATER)}`;
/** What a reseller is never told. Her page has a date of its own: when her link expires. */
const OF_LOTS = new RegExp(`\\blots?\\b|\\bA1\\b|\\bB2\\b|${formatDate(SOON)}|${formatDate(LATER)}`, "i");
let productId = 0;
let variantId = 0;

const lotRow = (page: Page, name: string) => page.getByRole("table", { name: "Lots" }).getByRole("row").filter({ hasText: name });
const movement = (page: Page, what: RegExp) => page.getByRole("table", { name: "History" }).getByRole("row", { name: what });

/** Receives into a lot on the page of the variant. */
async function receive(page: Page, code: string, expiresOn: string, quantity: string) {
  await page.getByRole("button", { name: "Receive into a lot" }).click();
  const dialog = page.getByRole("dialog", { name: `Receive into a lot: ${PRODUCT}` });
  await dialog.getByLabel("Reason").selectOption("Received");
  await dialog.getByLabel("Quantity in pack").fill(quantity);
  await dialog.getByLabel("Lot code").fill(code);
  await dialog.getByLabel("Expiry date").fill(expiresOn);
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
}

test("the owner turns lots on and receives two, and the list has the soonest to expire first", async ({ browser }) => {
  await createBusinessApi(OWNER, "Shelf Test Foods");
  productId = await addProductApi(OWNER, PRODUCT, "pack", 110);
  variantId = (await ownerApi(OWNER, "/products")).body.items[0].variants[0].id;
  const counts = [{ variantId, branchId: await firstBranchApi(OWNER), counted: 0, expectedCommitted: 0 }];
  expect((await ownerApi(OWNER, `/products/${productId}/stock-tracking/start`, { method: "POST", body: { counts } })).status).toBe(200);

  const page = await signedIn(browser, OWNER);
  await page.goto("/products");
  await page.getByRole("table").getByRole("button", { name: `Track lots, ${PRODUCT}` }).click();
  const on = page.getByRole("dialog", { name: `Track the lots of ${PRODUCT}` });
  await on.getByRole("button", { name: "Track lots" }).click();
  await expect(on).toBeHidden();
  await expect(page.getByRole("table").getByRole("button", { name: `Stop lot tracking, ${PRODUCT}` })).toBeVisible();

  await page.goto("/stock");
  await page.getByRole("table").getByRole("link", { name: "Receive into a lot" }).click();
  await receive(page, "B2", LATER, "10");
  await expect(lotRow(page, LATER_LOT)).toContainText("Expires in 60 days");
  await receive(page, "A1", SOON, "5");
  await expect(lotRow(page, EARLIER_LOT)).toContainText("Expires in 30 days");
  await expect(page.getByRole("table", { name: "Lots" }).locator("tbody tr")).toHaveText([new RegExp(`^${EARLIER_LOT}`), new RegExp(`^${LATER_LOT}`)]);
  await expect(page.getByText("15 on hand, 0 promised, 15 available")).toBeVisible();
  await expect(page.getByText("0 without a lot")).toBeVisible();
  await page.context().close();
});

test("a delivered order empties the lot that expires first and takes the rest out of the other", async ({ browser }) => {
  const { orderLink } = await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567");
  const reseller = await resellerPage(browser);
  await reseller.goto(orderLink);
  await expect(reseller.locator("body")).not.toContainText(OF_LOTS);
  await reseller.getByLabel(`Quantity of ${PRODUCT}`).fill("8");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await expect(reseller.locator("body")).not.toContainText(OF_LOTS);
  await reseller.context().close();

  const [order] = (await ownerApi(OWNER, "/orders")).body.items;
  const page = await signedIn(browser, OWNER);
  await page.goto(`/orders/${order.id}`);
  await page.getByRole("button", { name: "Confirm" }).click();
  await page.getByRole("button", { name: "Deliver" }).click();
  await page.getByRole("dialog", { name: "Deliver order #1?" }).getByRole("button", { name: "Deliver", exact: true }).click();
  await expect(page.getByRole("button", { name: "Record payment" })).toBeVisible();

  await page.goto(`/stock/${variantId}?product=${productId}`);
  await expect(lotRow(page, LATER_LOT)).toContainText("7");
  await expect(lotRow(page, EARLIER_LOT)).toHaveCount(0);
  await expect(page.getByText("7 on hand, 0 promised, 7 available")).toBeVisible();
  await expect(movement(page, new RegExp(`^Delivered order #1 to Aling Rosa ${EARLIER_LOT} -5 10 `))).toBeVisible();
  await expect(movement(page, new RegExp(`^Delivered order #1 to Aling Rosa ${LATER_LOT} -3 7 `))).toBeVisible();
  await page.context().close();
});

test("another business is 404 to every operation on the lots, and nothing changes", async () => {
  await createBusinessApi(OTHER, "Other Shelf Foods");
  const before = (await ownerApi(OWNER, `/stock/${variantId}/lots`)).body;
  const lotId = before.items[0].id;
  const orderId = (await ownerApi(OWNER, "/orders")).body.items[0].id;
  // Their own branch, which is all that their request can get right.
  const branchId = await firstBranchApi(OTHER);
  const idempotencyKey = crypto.randomUUID();
  const calls: [path: string, method: string, body?: unknown][] = [
    [`/stock/${variantId}/lots`, "GET"],
    [`/stock/${variantId}/lots`, "POST", { branchId, reason: "received", quantity: 1, code: "C3", idempotencyKey }],
    [`/lots/${lotId}/removals`, "POST", { reason: "lost", quantity: 1, idempotencyKey }],
    [`/lots/${lotId}/counts`, "POST", { counted: 0, expectedOnHand: 7, idempotencyKey }],
    [`/products/${productId}/lot-tracking/start`, "POST"],
    [`/products/${productId}/lot-tracking/stop`, "POST"],
    [`/stock/${variantId}/sorts`, "POST", { branchId, quantity: 1, code: "C3", idempotencyKey }],
    [`/lots/${lotId}`, "GET"],
    [`/lots/${lotId}/movements`, "GET"],
    [`/lots/${lotId}`, "PUT", { code: "C3" }],
    [`/orders/${orderId}/lots`, "GET"],
  ];
  for (const [path, method, body] of calls) expect((await ownerApi(OTHER, path, { method, body })).status, `${method} ${path}`).toBe(404);
  expect((await ownerApi(OTHER, "/lots/expiring?days=90")).body).toEqual({ days: 90, count: 0, items: [], withoutLotCount: 0, withoutLot: [] });
  expect((await ownerApi(OWNER, `/stock/${variantId}/lots`)).body).toEqual(before);
});

const KEEPER = "lots-expired-owner";
const PAST = daysAhead(-7);
const EXPIRED_LOT = `OLD, expires ${formatDate(PAST)}`;
const SORTED_LOT = `C4, expires ${formatDate(LATER)}`;
/** What a refusal never tells her: why the goods are not offered. */
const OF_EXPIRY = new RegExp(`expired|\\blots?\\b|\\bOLD\\b|\\bC4\\b|${formatDate(PAST)}`, "i");
let keptId = 0;
let keptVariantId = 0;
let keptLink = "";

/** The reseller orders so many on her phone, with no JavaScript. */
async function order(page: Page, quantity: string) {
  await page.goto(keptLink);
  await page.getByLabel(`Quantity of ${PRODUCT}`).fill(quantity);
  await page.getByRole("button", { name: "Place order" }).click();
}

test("a reseller is refused what only expired goods could fill, in the words of any shortage", async ({ browser }) => {
  await createBusinessApi(KEEPER, "Pantry Test Foods");
  keptId = await addProductApi(KEEPER, PRODUCT, "pack", 110);
  keptVariantId = (await ownerApi(KEEPER, "/products")).body.items[0].variants[0].id;
  const branchId = await firstBranchApi(KEEPER);
  const counts = [{ variantId: keptVariantId, branchId, counted: 4, expectedCommitted: 0 }];
  expect((await ownerApi(KEEPER, `/products/${keptId}/stock-tracking/start`, { method: "POST", body: { counts } })).status).toBe(200);
  expect((await ownerApi(KEEPER, `/products/${keptId}/lot-tracking/start`, { method: "POST" })).status).toBe(200);
  const old = { branchId, reason: "received", quantity: 6, code: "OLD", expiresOn: PAST, idempotencyKey: crypto.randomUUID() };
  expect((await ownerApi(KEEPER, `/stock/${keptVariantId}/lots`, { method: "POST", body: old })).status).toBe(201);
  ({ orderLink: keptLink } = await addResellerApi(KEEPER, "Aling Rosa", "0917 123 4567"));

  const reseller = await resellerPage(browser);
  await order(reseller, "5");
  await expect(reseller.getByRole("alert")).toContainText(`Only 4 pack of ${PRODUCT} left.`);
  await expect(reseller.locator("body")).not.toContainText(OF_EXPIRY);
  expect(await reseller.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  expect((await ownerApi(KEEPER, "/orders")).body.items).toEqual([]);
  await reseller.context().close();
});

test("the owner writes the expired goods off, sorts the rest, and finds who received of the lot", async ({ browser }) => {
  const page = await signedIn(browser, KEEPER);
  await page.goto("/stock");
  await expect(page.getByRole("table").getByRole("row").filter({ hasText: PRODUCT })).toContainText("10 on hand, 6 expired, 0 promised, 4 available");
  await page.getByRole("link", { name: "Expiring" }).click();
  await expect(page.getByRole("table", { name: "Expired" }).getByRole("row").filter({ hasText: EXPIRED_LOT })).toContainText("6 pack");
  await page.getByRole("region", { name: "Without a lot" }).getByRole("link", { name: PRODUCT }).click();

  await lotRow(page, EXPIRED_LOT).getByRole("button", { name: "Remove" }).click();
  const remove = page.getByRole("dialog", { name: `Remove from lot: ${EXPIRED_LOT}` });
  await remove.getByLabel("Reason").selectOption("Spoiled");
  await remove.getByLabel("Quantity in pack").fill("6");
  await remove.getByRole("button", { name: "Save" }).click();
  await expect(lotRow(page, EXPIRED_LOT)).toHaveCount(0);
  await expect(page.getByText("4 on hand, 0 promised, 4 available")).toBeVisible();

  await page.getByRole("button", { name: "Sort into a lot" }).click();
  const sort = page.getByRole("dialog", { name: `Sort into a lot: ${PRODUCT}` });
  await sort.getByLabel("Quantity in pack").fill("4");
  await sort.getByLabel("Lot code").fill("C4");
  await sort.getByLabel("Expiry date").fill(LATER);
  await sort.getByRole("button", { name: "Save" }).click();
  await expect(lotRow(page, SORTED_LOT)).toContainText("4");
  await expect(page.getByText("0 without a lot")).toBeVisible();

  const reseller = await resellerPage(browser);
  await order(reseller, "3");
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await expect(reseller.locator("body")).not.toContainText(OF_EXPIRY);
  await reseller.context().close();

  const [placed] = (await ownerApi(KEEPER, "/orders")).body.items;
  await page.goto(`/orders/${placed.id}`);
  await page.getByRole("button", { name: "Confirm" }).click();
  await page.getByRole("button", { name: "Deliver" }).click();
  await page.getByRole("dialog", { name: "Deliver order #1?" }).getByRole("button", { name: "Deliver", exact: true }).click();
  await page.getByRole("region", { name: "Lots delivered" }).getByRole("link", { name: SORTED_LOT }).click();
  await expect(page.getByRole("heading", { name: SORTED_LOT, level: 1 })).toBeVisible();
  await expect(page.getByText("1 pack in this lot")).toBeVisible();
  await expect(movement(page, /^Delivered order #1 to Aling Rosa -3 /)).toBeVisible();
  await page.context().close();
});

test("the owner corrects the date of the lot, and the audit log has what it was and is", async ({ browser }) => {
  const page = await signedIn(browser, KEEPER);
  const [{ id }] = (await ownerApi(KEEPER, `/stock/${keptVariantId}/lots`)).body.items;
  await page.goto(`/stock/lots/${id}`);
  await page.getByRole("button", { name: "Correct" }).click();
  const correct = page.getByRole("dialog", { name: `Correct ${SORTED_LOT}` });
  await correct.getByLabel("Expiry date").fill(SOON);
  await correct.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: `C4, expires ${formatDate(SOON)}`, level: 1 })).toBeVisible();
  await page.goto("/audit-log");
  const entry = page.getByRole("row", { name: new RegExp(`Corrected a lot of product ${PRODUCT}`) });
  await expect(entry).toContainText("Lot code: C4 → C4");
  await expect(entry).toContainText(`Expiry: ${formatDate(LATER)} → ${formatDate(SOON)}`);
  await page.context().close();
});
