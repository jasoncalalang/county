// Payments through the real stack (plan PI16, B-E2): the owner delivers an order and records a part of it at once,
// then the rest, voids the first as a mistake, and reads what is owed on the reseller's payments page, in the list of
// resellers and on the statement. Then the money of an order that is cancelled goes on the one that owes (C-E1). The
// payments of one business are not there for another.
import { randomUUID } from "node:crypto";
import { expect, test, type Page } from "@playwright/test";
import { API_URL } from "./env";
import { addProductApi, addResellerApi, baseSellingUnitApi, createBusinessApi, ownerApi, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "payments-story-owner";
const OTHER_OWNER = "payments-story-other-owner";
const NAME = "Aling Rosa";
let resellerId = 0;
let orderId = 0;
let sellingUnitId = 0;
let token = "";
let deliveryDate = "";

const paymentForm = (page: Page) => page.getByRole("dialog", { name: "Record payment for order #1" });
const payments = (page: Page) => page.getByRole("list", { name: "Payments" }).getByRole("listitem");
const balance = (page: Page) => page.getByRole("region", { name: "Balance" });

/** An order of so many packs at ₱120.00, placed through the link. */
async function place(quantity: number): Promise<{ id: number; deliveryDate: string }> {
  const placed = await fetch(`${API_URL}/order/${token}/orders`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [{ sellingUnitId, quantity }], idempotencyKey: randomUUID(), note: "" }),
  });
  expect(placed.status).toBe(201);
  return placed.json();
}

test("set up: an order of ₱1,200.00, confirmed", async () => {
  await createBusinessApi(OWNER, "Payments Story Foods");
  sellingUnitId = await baseSellingUnitApi(OWNER, await addProductApi(OWNER, "Longganisa Hamonado", "pack", 120));
  const reseller = await addResellerApi(OWNER, NAME, "0917 123 4567");
  resellerId = reseller.id;
  token = reseller.orderLink.split("/order/")[1];
  ({ id: orderId, deliveryDate } = await place(10));
  expect((await ownerApi(OWNER, `/orders/${orderId}/confirm`, { method: "POST" })).status).toBe(200);
});

test("the order is delivered with a part of its money, and the rest is recorded from its page", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await page.goto(`/orders?date=${deliveryDate}`);
  const row = page.getByRole("row", { name: /#1/ });
  await row.getByRole("button", { name: "Deliver" }).click();
  await page.getByRole("dialog", { name: "Deliver order #1?" }).getByRole("button", { name: "Deliver and record payment" }).click();
  const form = paymentForm(page);
  await expect(form.getByLabel("Amount")).toHaveValue("1200.00");
  await form.getByLabel("Amount").fill("400");
  await form.getByLabel("Paid by").selectOption("GCash");
  await form.getByLabel("Reference (optional)").fill("GC-1");
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(row.getByText("Part paid", { exact: true })).toBeVisible();

  await row.getByRole("link", { name: "#1" }).click();
  await page.getByRole("button", { name: "Record payment" }).click();
  await expect(form.getByLabel("Amount")).toHaveValue("800.00");
  await form.getByLabel("Paid by").selectOption("Cash");
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(page.getByRole("main").getByText("Paid", { exact: true }).first()).toBeVisible();
  await expect(page.getByRole("button", { name: "Record payment" })).toHaveCount(0);
  await expect(payments(page)).toHaveText([/₱800\.00 · Cash/, /₱400\.00 · GCash/]);
  await page.context().close();
});

test("the owner voids the first, and the balance, the list and the statement say what is owed again", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await page.goto("/resellers");
  const reseller = page.getByRole("table").getByRole("row", { name: NAME });
  await expect(reseller.getByText("Settled", { exact: true })).toBeVisible();
  await reseller.getByRole("link", { name: "Payments" }).click();
  await expect(page.getByRole("heading", { name: `Payments of ${NAME}`, level: 1 })).toBeVisible();
  await expect(balance(page)).toContainText("Settled");

  await payments(page).filter({ hasText: "GC-1" }).getByRole("button", { name: "Void" }).click();
  const dialog = page.getByRole("dialog", { name: "Void the payment of ₱400.00?" });
  await dialog.getByLabel("Reason").fill("It was for someone else");
  await dialog.getByRole("button", { name: "Void payment" }).click();
  await expect(balance(page)).toContainText("Owes ₱400.00");
  const voided = payments(page).filter({ hasText: "It was for someone else" });
  await expect(voided.locator("del")).toContainText("GC-1");
  await expect(voided).toContainText(/Voided .* by E2E Owner \(owner\)/);
  await expect(voided.getByRole("button")).toHaveCount(0);

  await page.goto("/resellers");
  await expect(reseller.getByText("Owes ₱400.00", { exact: true })).toBeVisible();

  const paidOn = (await ownerApi(OWNER, `/resellers/${resellerId}/payments`)).body.items[0].paidOn as string;
  await page.goto(`/resellers/${resellerId}/statement`);
  await page.getByLabel("From").filter({ visible: true }).fill(paidOn);
  await page.getByLabel("To", { exact: true }).filter({ visible: true }).fill(deliveryDate);
  await page.getByRole("button", { name: "Show", exact: true }).click();
  const main = page.getByRole("main");
  await expect(main.getByRole("table", { name: "Delivered orders" }).locator("tbody tr").getByRole("cell").filter({ hasText: "₱" })).toHaveText(["₱1,200.00", "₱800.00", "₱400.00"]);
  const paid = main.getByRole("table", { name: "Payments in this period" }).locator("tbody tr");
  await expect(paid).toHaveCount(1);
  await expect(paid).toContainText("₱800.00");
  await page.context().close();
});

// C-E1
test("the money of an order that is cancelled is credit, and Use credit puts it on the order that owes", async ({ browser }) => {
  const second = await place(2);
  const page = await signedIn(browser, OWNER);
  await page.goto(`/orders/${second.id}`);
  await page.getByRole("button", { name: "Record payment" }).click();
  const form = page.getByRole("dialog", { name: "Record payment for order #2" });
  await form.getByLabel("Paid by").selectOption("Maya");
  await form.getByRole("button", { name: "Record payment" }).click();
  await expect(page.getByText("Payment of ₱240.00 recorded")).toBeVisible();
  const useCredit = page.getByRole("button", { name: "Use credit" });
  await page.goto(`/resellers/${resellerId}/payments`);
  await expect(balance(page)).toContainText("₱400.00 owed for deliveries · ₱0.00 credit");
  await expect(useCredit).toHaveCount(0);

  await page.goto(`/orders/${second.id}`);
  await page.getByRole("button", { name: "Cancel" }).click();
  await page.getByRole("dialog", { name: "Cancel order #2?" }).getByRole("button", { name: "Cancel order" }).click();
  await expect(page.getByText("Order #2 cancelled")).toBeVisible();

  await page.goto(`/resellers/${resellerId}/payments`);
  await expect(balance(page)).toContainText("₱400.00 owed for deliveries · ₱240.00 credit");
  const owing = page.getByRole("list", { name: "Orders that owe" }).getByRole("listitem");
  await owing.filter({ hasText: "#1" }).getByRole("button", { name: "Use credit" }).click();
  await expect(page.getByText("Credit used on order #1")).toBeVisible();
  await expect(owing).toHaveText([/#1.*₱160\.00 left of ₱1,200\.00/]);
  await expect(balance(page)).toContainText("₱160.00 owed for deliveries · ₱0.00 credit");
  await expect(useCredit).toHaveCount(0);
  await expect(payments(page).first()).toContainText("₱240.00 for order #2, cancelled");
  await expect(payments(page).first()).toContainText(/₱240\.00 for order #1, credit used .* by E2E Owner \(owner\)/);
  await page.context().close();
});

test("another business finds no payments there, and cannot void one or use credit", async ({ browser }) => {
  await createBusinessApi(OTHER_OWNER, "Other Payments Foods");
  const { items } = (await ownerApi(OWNER, `/resellers/${resellerId}/payments`)).body as { items: { id: number; voided: unknown }[] };
  const counted = items.find(({ voided }) => !voided)!;
  expect((await ownerApi(OTHER_OWNER, `/payments/${counted.id}/void`, { method: "POST", body: { reason: "Mine" } })).status).toBe(404);
  expect((await ownerApi(OTHER_OWNER, `/orders/${orderId}/credit`, { method: "POST", body: { idempotencyKey: randomUUID() } })).status).toBe(404);

  const other = await signedIn(browser, OTHER_OWNER);
  await other.goto(`/resellers/${resellerId}/payments`);
  await expect(other.getByText("Payments are not available yet, or this record no longer exists. Reload and try again.")).toBeVisible();
  await expect(other.getByText(NAME)).toHaveCount(0);
  await expect(payments(other)).toHaveCount(0);
  await expect(other.getByRole("button", { name: "Record payment" })).toHaveCount(0);
  await other.context().close();
});
