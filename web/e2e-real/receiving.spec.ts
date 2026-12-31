// Receiving against a purchase order through the real stack (plan PI14 B, E4): what was ordered comes in two
// parts into a lot, the stock and the history show it, and the rest closes the purchase order. The expiry typed
// is the page's date plus days, since no clock is pinned here. Another business reaches none of it.
import { expect, test, type Page } from "@playwright/test";
import { formatDate, manilaDate } from "../lib/format";
import { addProductApi, createBusinessApi, ownerApi, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "receiving-story-owner";
const OTHER = "receiving-story-other";
const EXPIRES = manilaDate(new Date(Date.now() + 90 * 86_400_000));
const LOT = `F1, expires ${formatDate(EXPIRES)}`;
let orderId = 0;

const toReceive = (page: Page) => page.getByRole("list", { name: "To receive" }).getByRole("listitem");
const movement = (page: Page, what: RegExp) => page.getByRole("table", { name: "History" }).getByRole("row", { name: what });

async function call(sub: string, method: string, path: string, body?: unknown, status = 200) {
  const answer = await ownerApi(sub, path, { method, body });
  expect(answer.status, `${method} ${path}`).toBe(status);
  return answer.body;
}

/** Flour by the kg, tracked by lot with none of it there, of which 12 sacks of 25 kg are ordered. */
async function orderFlour(): Promise<{ productId: number; variantId: number }> {
  await createBusinessApi(OWNER, "Receiving Story Foods");
  const productId = await addProductApi(OWNER, "Flour", "kg", 60);
  const { variants } = await call(OWNER, "GET", `/products/${productId}/stock`);
  const variantId = variants[0].id as number;
  await call(OWNER, "POST", `/products/${productId}/stock-tracking/start`, { counts: [{ variantId, branchId: variants[0].branchId, counted: 0, expectedCommitted: 0 }] });
  await call(OWNER, "POST", `/products/${productId}/lot-tracking/start`);
  const sack = await call(OWNER, "POST", "/units", { name: "Sack", fractional: false }, 201);
  const supplier = await call(OWNER, "POST", "/suppliers", { name: "Acme Flour Mills" }, 201);
  const lines = [{ variantId, unitId: sack.id, contains: 25, quantity: 12, cost: 1250 }];
  const draft = await call(OWNER, "POST", "/purchase-orders", { supplierId: supplier.id, lines, idempotencyKey: crypto.randomUUID() }, 201);
  orderId = draft.id;
  await call(OWNER, "POST", `/purchase-orders/${orderId}/order`, { revision: draft.revision });
  return { productId, variantId };
}

test("what was ordered comes in two parts into a lot, and the rest of it closes the purchase order", async ({ browser }) => {
  const { productId, variantId } = await orderFlour();
  const page = await signedIn(browser, OWNER);
  await page.goto("/stock");
  await expect(page.getByRole("row", { name: /^Flour/ })).toContainText("0 on hand, 0 promised, 0 available, 300 on order");
  await page.getByRole("navigation", { name: "Stock" }).getByRole("link", { name: "Receiving" }).click();
  await expect(toReceive(page)).toContainText("Nothing came yet");

  await toReceive(page).getByRole("button", { name: "Receive" }).click();
  const dialog = page.getByRole("dialog", { name: "Receive purchase order 1" });
  await expect(dialog.getByLabel("Quantity")).toHaveValue("12");
  await dialog.getByLabel("Quantity").fill("4");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog.getByText("Give a lot code or an expiry date.")).toBeVisible();
  await dialog.getByLabel("Lot code").fill("F1");
  await dialog.getByLabel("Expiry date").fill(EXPIRES);
  await dialog.getByLabel("Supplier's delivery receipt no. (optional)").fill("DR 118");
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(toReceive(page)).toContainText("Partly received");

  await page.goto(`/stock/purchase-orders/${orderId}`);
  await page.getByRole("button", { name: "Cancel purchase order" }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Cancel purchase order" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toHaveText("Goods were received: close it instead");

  await page.goto("/stock/receiving");
  await toReceive(page).getByRole("button", { name: "Receive" }).click();
  await expect(dialog.getByText("100 of 300 kg received, 200 kg outstanding")).toBeVisible();
  await expect(dialog.getByRole("list", { name: "Receipts" })).toContainText(`100 kg Flour: ${LOT}`);
  await dialog.getByLabel("Quantity").fill("8.5");
  await expect(dialog.getByText("+212.5 kg Flour, 12.5 kg more than ordered")).toBeVisible();
  // The lot that is there is found by its code in other letters.
  await dialog.getByLabel("Lot code").fill("f1");
  await dialog.getByLabel("Expiry date").fill(EXPIRES);
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByRole("heading", { name: "Nothing is on its way" })).toBeVisible();

  await page.goto(`/stock/${variantId}?product=${productId}`);
  await expect(page.getByText("312.5 on hand, 0 promised, 312.5 available").first()).toBeVisible();
  await expect(movement(page, /Received from Acme Flour Mills, purchase order 1.*\+212\.5/)).toContainText(LOT);
  await expect(movement(page, /Received from Acme Flour Mills, purchase order 1.*\+100/)).toContainText("E2E Owner (owner)");
  await page.getByRole("region", { name: "Lots" }).getByRole("link", { name: LOT }).filter({ visible: true }).click();
  await expect(movement(page, /Received from Acme Flour Mills, purchase order 1.*\+212\.5/)).toBeVisible();

  await page.goto(`/stock/purchase-orders/${orderId}`);
  const came = page.getByRole("region", { name: "What came" });
  await expect(came.getByText("Closed by E2E Owner (owner)")).toBeVisible();
  await expect(came.getByText("312.5 of 300 kg received, 12.5 kg more than ordered")).toBeVisible();
  await expect(came.getByRole("list", { name: "Receipts" }).getByRole("listitem")).toContainText(["delivery receipt DR 118", `212.5 kg Flour: f1, expires ${formatDate(EXPIRES)}`]);
});

test("another business reaches nothing of what is received", async ({ browser }) => {
  await createBusinessApi(OTHER, "Other Receiving Foods");
  expect(await call(OTHER, "GET", "/receiving")).toEqual({ items: [], nextCursor: null });
  await call(OTHER, "GET", `/receiving/${orderId}`, undefined, 404);
  const receipt = { lines: [{ lineId: 1, baseQuantity: 1, expectedReceived: 0 }], idempotencyKey: crypto.randomUUID() };
  await call(OTHER, "POST", `/receiving/${orderId}/receipts`, receipt, 404);
  const page = await signedIn(browser, OTHER);
  await page.goto("/stock/receiving");
  await expect(page.getByRole("heading", { name: "Nothing is on its way" })).toBeVisible();
});
