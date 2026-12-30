// Lots and expiry through the real stack (plan PI12 A, E2): the owner turns the lots of a tracked product
// on and receives two, 60 and then 30 days ahead; an order takes the one that expires first until it is
// empty and the rest out of the other. The dates are worked out from today in Manila, weeks clear of it,
// since no clock is pinned here. The reseller's page says nothing of any of it, and another business
// reaches none of it.
import { expect, test, type Page } from "@playwright/test";
import { formatDate, manilaDate } from "../lib/format";
import { addProductApi, addResellerApi, createBusinessApi, ownerApi, resellerPage, signedIn } from "./support";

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
  const counts = [{ variantId, counted: 0, expectedCommitted: 0 }];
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
  await page.getByRole("dialog", { name: "Was order #1 paid?" }).getByRole("button", { name: "No" }).click();
  await expect(page.getByRole("button", { name: "Mark paid" })).toBeVisible();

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
  const idempotencyKey = crypto.randomUUID();
  const calls: [path: string, method: string, body?: unknown][] = [
    [`/stock/${variantId}/lots`, "GET"],
    [`/stock/${variantId}/lots`, "POST", { reason: "received", quantity: 1, code: "C3", idempotencyKey }],
    [`/lots/${lotId}/removals`, "POST", { reason: "lost", quantity: 1, idempotencyKey }],
    [`/lots/${lotId}/counts`, "POST", { counted: 0, expectedOnHand: 7, idempotencyKey }],
    [`/products/${productId}/lot-tracking/start`, "POST"],
    [`/products/${productId}/lot-tracking/stop`, "POST"],
  ];
  for (const [path, method, body] of calls) expect((await ownerApi(OTHER, path, { method, body })).status, `${method} ${path}`).toBe(404);
  expect((await ownerApi(OWNER, `/stock/${variantId}/lots`)).body).toEqual(before);
});
