// Ordering hours (PI2) through the real stack: the owner sets hours on Settings, the reseller's
// price list (JavaScript off) says ordering is closed and when it opens with the form disabled,
// the API refuses a direct post with 422 and makes no order, and once the owner reopens ordering
// the same page takes the order.
import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { API_URL } from "./env";
import { addProduct, addReseller, createBusiness, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "order-window-owner";
let link = "";

/**
 * The run is in real time, so the hours are chosen from the current Manila hour to leave ordering
 * closed for the whole run, whatever the hour: from the morning, 20:00 to 21:00 is eight hours
 * away; from the afternoon, 01:00 to 02:00 is past midnight, and at least an hour away even
 * from 23:59.
 */
function closedHours(): { start: string; end: string; opens: string; closes: string } {
  const manilaHour = new Date(Date.now() + 8 * 3_600_000).getUTCHours();
  return manilaHour < 12
    ? { start: "20:00", end: "21:00", opens: "8:00 PM", closes: "9:00 PM" }
    : { start: "01:00", end: "02:00", opens: "1:00 AM", closes: "2:00 AM" };
}

test("set up a business with a product and a reseller", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await createBusiness(page, "Window Test Foods");
  await page.getByRole("link", { name: "Products" }).click();
  await addProduct(page, "Longganisa Hamonado", "pack", "120");
  await page.getByRole("link", { name: "Resellers" }).click();
  link = await addReseller(page, "Aling Rosa", "0917 123 4567");
});

test("the owner sets ordering hours on Settings, and the reseller's page is closed with the form disabled", async ({ browser }) => {
  const { start, end, opens, closes } = closedHours();
  const owner = await signedIn(browser, OWNER);
  await owner.goto("/settings");
  const hours = owner.getByRole("region", { name: "Ordering hours" });
  await expect(hours.getByText("Open all day, every day")).toBeVisible();

  await hours.getByLabel("Opens at").fill(start);
  await hours.getByLabel("Closes at").fill("");
  await hours.getByRole("button", { name: "Save hours" }).click();
  await expect(hours.getByText("Enter both a start and an end time, or neither")).toBeVisible();
  await hours.getByLabel("Closes at").fill(end);
  await hours.getByRole("button", { name: "Save hours" }).click();
  await expect(hours.getByText(`Open ${opens} to ${closes}, every day`)).toBeVisible();
  const saved = (await ownerApi(OWNER, "/settings")).body as { orderWindowStart: string; orderWindowEnd: string; restrictedDays: number[] };
  expect([saved.orderWindowStart, saved.orderWindowEnd, saved.restrictedDays]).toEqual([`${start}:00`, `${end}:00`, []]);

  const page = await resellerPage(browser);
  await page.goto(link);
  await expect(page.getByText(new RegExp(`^Ordering is closed\\. It opens \\w{3}, \\d{1,2} \\w{3} at ${opens}\\.$`))).toBeVisible();
  await expect(page.getByRole("button", { name: "Place order" })).toBeDisabled();
  await expect(page.getByLabel("Quantity of Longganisa Hamonado")).toBeDisabled();
  await expect(page.getByLabel("Note for your supplier (optional)")).toBeDisabled();
  await expect(page.getByText("Longganisa Hamonado")).toBeVisible();

  // Straight to the API, as a cached page or a script would: refused, and no order is made.
  const token = link.split("/order/")[1];
  const [product] = (await ownerApi(OWNER, "/products")).body.items as { sellingUnits: { id: number }[] }[];
  const direct = await fetch(`${API_URL}/order/${token}/orders`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [{ sellingUnitId: product.sellingUnits[0].id, quantity: 1 }], idempotencyKey: randomUUID() }),
  });
  expect(direct.status).toBe(422);
  expect(((await direct.json()) as { detail: string }).detail).toBe("Ordering is closed");
  expect((await ownerApi(OWNER, "/orders")).body.items).toEqual([]);
  await page.context().close();
});

test("once the owner reopens ordering, the same page takes the order", async ({ browser }) => {
  const owner = await signedIn(browser, OWNER);
  await owner.goto("/settings");
  const hours = owner.getByRole("region", { name: "Ordering hours" });
  await hours.getByLabel("Opens at").fill("");
  await hours.getByLabel("Closes at").fill("");
  await hours.getByRole("button", { name: "Save hours" }).click();
  await expect(hours.getByText("Open all day, every day")).toBeVisible();

  const page = await resellerPage(browser);
  await page.goto(link);
  await expect(page.getByText("Ordering is closed")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Place order" })).toBeEnabled();
  await page.getByLabel("Quantity of Longganisa Hamonado").fill("2");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await page.context().close();
});
