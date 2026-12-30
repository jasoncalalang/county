// Suppliers and purchase orders through the real stack (plan PI14, E2): the owner adds a supplier, writes a
// draft, orders it as it is stored, and cancels it; the next draft is filled in by what was ordered of the
// supplier; the audit log names each. A product on one keeps its unit, and another business reaches none of it.
import { expect, test } from "@playwright/test";
import { addProductApi, createBusinessApi, ownerApi, signedIn } from "./support";

const OWNER = "purchasing-story-owner";
const OTHER = "purchasing-story-other";

test("the owner orders of a supplier, cancels it, and the audit log names both", async ({ browser }) => {
  await createBusinessApi(OWNER, "Buying Story Foods");
  const flourId = await addProductApi(OWNER, "Flour", "kg", 60);
  const sack = (await ownerApi(OWNER, "/units", { method: "POST", body: { name: "Sack", fractional: false } })).body;
  const page = await signedIn(browser, OWNER);
  await page.goto("/stock");
  await page.getByRole("navigation", { name: "Stock" }).getByRole("link", { name: "Purchase orders" }).click();
  await page.getByRole("link", { name: "Suppliers", exact: true }).click();
  await page.getByRole("button", { name: "Add supplier" }).click();
  const adding = page.getByRole("dialog", { name: "Add supplier" });
  await adding.getByLabel("Name", { exact: true }).fill("Acme Flour Mills");
  await adding.getByLabel("Mobile number (optional)").fill("0917 555 0101");
  await adding.getByLabel("Email address (optional)").fill("orders@example.test");
  await adding.getByRole("button", { name: "Add", exact: true }).click();
  await expect(page.getByRole("row", { name: /Acme Flour Mills/ })).toContainText("0917 555 0101");

  await page.getByRole("link", { name: "← Purchase orders" }).click();
  await page.getByRole("link", { name: "New purchase order" }).first().click();
  await page.getByLabel("Supplier", { exact: true }).selectOption("Acme Flour Mills");
  const line = page.getByRole("list", { name: "Items" }).getByRole("listitem").first();
  await line.getByLabel("Item").selectOption("Flour");
  await line.getByLabel("Unit").selectOption("Sack");
  await line.getByLabel("kg in one Sack").fill("25");
  await line.getByLabel("Quantity").fill("10");
  await line.getByLabel("Cost of one Sack").fill("1,250.00");
  await expect(page.getByText("Total ₱12,500.00")).toBeVisible();
  await page.getByRole("button", { name: "Save draft" }).click();
  await expect(page.getByRole("heading", { name: "Purchase order 1", level: 1 })).toBeVisible();

  const order = page.getByRole("button", { name: "Order", exact: true });
  await line.getByLabel("Quantity").fill("12");
  await expect(order).toBeDisabled();
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await order.click();
  // The list that was left stays on the page, hidden, and has the word on a chip.
  await expect(page.getByText("Ordered", { exact: true }).filter({ visible: true })).toBeVisible();
  const paper = page.getByRole("region", { name: "Purchase order 1" });
  await expect(paper.getByText("12 Sack of 25 kg = 300 kg").filter({ visible: true })).toBeVisible();
  await expect(paper.getByRole("cell", { name: "₱15,000.00" }).first()).toBeVisible();

  const kept = await ownerApi(OWNER, `/products/${flourId}`, { method: "PUT", body: { name: "Flour", unitId: sack.id, minOrderQuantity: 0 } });
  expect(kept.status).toBe(409);
  expect(kept.body.detail).toBe("Unit cannot change once the product is on a purchase order");

  // The next one is filled in by how it was last bought.
  await page.goto("/stock/purchase-orders/new");
  const last = page.waitForResponse(/\/last-lines$/);
  await page.getByLabel("Supplier", { exact: true }).selectOption("Acme Flour Mills");
  await (await last).finished();
  await expect(async () => {
    await line.getByLabel("Item").selectOption("");
    await line.getByLabel("Item").selectOption("Flour");
    await expect(line.getByLabel("Cost of one Sack")).toHaveValue("1250.00", { timeout: 500 });
  }).toPass();
  await expect(line.getByLabel("kg in one Sack")).toHaveValue("25");

  const [ordered] = (await ownerApi(OWNER, "/purchase-orders")).body.items as { id: number }[];
  await page.goto(`/stock/purchase-orders/${ordered.id}`);
  await page.getByRole("button", { name: "Cancel purchase order" }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Cancel purchase order" }).click();
  await expect(page.getByText("Cancelled", { exact: true }).filter({ visible: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "Print" })).toHaveCount(0);

  await page.goto("/audit-log");
  await page.getByRole("button", { name: "Purchasing", exact: true }).click();
  for (const entry of ["Cancelled purchase order 1", "Ordered purchase order 1", "Changed purchase order 1", "Created purchase order 1", "Added supplier Acme Flour Mills"]) {
    await expect(page.getByText(entry).filter({ visible: true }).first()).toBeVisible();
  }
  await expect(page.getByRole("main")).not.toContainText(/0917|orders@example\.test|15,000/);
});

test("another business reaches no supplier and no purchase order of the first", async ({ browser }) => {
  await createBusinessApi(OTHER, "Other Buying Foods");
  const [supplier] = (await ownerApi(OWNER, "/suppliers")).body as { id: number }[];
  const order = (await ownerApi(OWNER, "/purchase-orders")).body.items[0] as { id: number };
  expect((await ownerApi(OTHER, "/suppliers")).body).toEqual([]);
  expect((await ownerApi(OTHER, "/purchase-orders")).body).toEqual({ items: [], nextCursor: null });
  expect((await ownerApi(OTHER, `/suppliers/${supplier.id}/last-lines`)).status).toBe(404);
  expect((await ownerApi(OTHER, `/suppliers/${supplier.id}`, { method: "PUT", body: { name: "Mine" } })).status).toBe(404);
  expect((await ownerApi(OTHER, `/purchase-orders/${order.id}`)).status).toBe(404);
  for (const [action, body] of [["order", { revision: 1 }], ["close", undefined], ["cancel", undefined]] as const) {
    expect((await ownerApi(OTHER, `/purchase-orders/${order.id}/${action}`, { method: "POST", body })).status).toBe(404);
  }
  const page = await signedIn(browser, OTHER);
  await page.goto(`/stock/purchase-orders/${order.id}`);
  await expect(page.getByRole("heading", { name: "Purchase order not found" })).toBeVisible();
});
