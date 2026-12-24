// The delivery calendar (plan PI7, E5) through the real stack: the reseller's page (JavaScript off)
// shows a date; the owner closes that date on Settings and the page moves to a later one; a post
// that names the closed date is dated by the API all the same; the owner limits the reseller to
// one weekday and the page follows; the owner opens the day again; and the Audit log names the
// owner beside each of the three changes. The run is in real time, so every date is read from the
// API, never assumed.
import { randomUUID } from "node:crypto";
import { expect, test, type Browser } from "@playwright/test";
import { formatLongDate, formatShortDate } from "../lib/format";
import { API_URL } from "./env";
import { addProductApi, addResellerApi, baseSellingUnitApi, createBusinessApi, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "calendar-story-owner";
const WEEKDAY = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
let link = "";
let token = "";
let sellingUnitId = 0;

/** The date the API gives an order the reseller places now, as `YYYY-MM-DD`. */
async function dateNow(): Promise<string> {
  const catalog = await fetch(`${API_URL}/order/${token}`);
  expect(catalog.status).toBe(200);
  return ((await catalog.json()) as { deliveryDate: string }).deliveryDate;
}

/** The reseller's page, with JavaScript off, shows this date. */
async function pageShows(browser: Browser, date: string) {
  const page = await resellerPage(browser);
  await page.goto(link);
  await expect(page.getByText(`Delivery on ${formatShortDate(date)}`, { exact: true })).toBeVisible();
  await page.context().close();
}

/** 1 Monday to 7 Sunday. */
const weekdayOf = (date: string) => ((new Date(`${date}T00:00:00Z`).getUTCDay() + 6) % 7) + 1;
const addDays = (date: string, days: number) => new Date(Date.parse(`${date}T00:00:00Z`) + days * 86_400_000).toISOString().slice(0, 10);

test("set up a business with a product and a reseller", async () => {
  await createBusinessApi(OWNER, "Calendar Story Foods");
  sellingUnitId = await baseSellingUnitApi(OWNER, await addProductApi(OWNER, "Longganisa Hamonado", "pack", 120));
  link = (await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567")).orderLink;
  token = link.split("/order/")[1];
});

test("a closed day moves the reseller's date, and a post naming it is dated after it", async ({ browser }) => {
  const first = await dateNow();
  await pageShows(browser, first);

  const owner = await signedIn(browser, OWNER);
  await owner.goto("/settings");
  const calendar = owner.getByRole("region", { name: "Delivery calendar" });
  await calendar.getByLabel("Date").fill(first);
  await calendar.getByLabel("Note (optional)").fill("Supplier strike");
  await calendar.getByRole("button", { name: "Add day" }).click();
  await expect(calendar.getByRole("listitem").filter({ hasText: formatLongDate(first) })).toContainText("Supplier strike");
  await owner.context().close();

  const later = await dateNow();
  expect(later > first).toBe(true);
  await pageShows(browser, later);

  // A cached page or a script names the closed date: the API takes the order and dates it itself.
  const posted = await fetch(`${API_URL}/order/${token}/orders`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [{ sellingUnitId, quantity: 1 }], idempotencyKey: randomUUID(), deliveryDate: first }),
  });
  expect(posted.status).toBe(201);
  const order = (await posted.json()) as { id: number; deliveryDate: string };
  expect(order.deliveryDate).toBe(later);
  const confirmation = await resellerPage(browser);
  await confirmation.goto(`${link}/orders/${order.id}`);
  await expect(confirmation.getByText(`Delivery on ${formatShortDate(later)}`)).toBeVisible();
  await confirmation.context().close();
});

test("a reseller limited to one weekday is dated on it, and the day opens again", async ({ browser }) => {
  const before = await dateNow();
  const weekday = weekdayOf(addDays(before, 2));
  const owner = await signedIn(browser, OWNER);
  await owner.goto("/resellers");
  const row = owner.getByRole("table").getByRole("row", { name: /Aling Rosa/ });
  await row.getByRole("button", { name: "Delivery days" }).click();
  const dialog = owner.getByRole("dialog", { name: "Delivery days for Aling Rosa" });
  await dialog.getByRole("group", { name: "Delivery days" }).getByLabel(WEEKDAY[weekday - 1]).check();
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(row.getByText(`Delivered ${WEEKDAY[weekday - 1]}`)).toBeVisible();

  const limited = await dateNow();
  expect(weekdayOf(limited)).toBe(weekday);
  await pageShows(browser, limited);

  await owner.goto("/settings");
  const calendar = owner.getByRole("region", { name: "Delivery calendar" });
  await calendar.getByRole("button", { name: "Remove" }).click();
  await expect(calendar.getByRole("listitem")).toHaveCount(0);
  expect((await ownerApi(OWNER, "/settings/delivery-calendar")).body.blackouts).toEqual([]);
  await owner.context().close();
});

test("the Audit log names the owner beside each change to the calendar", async ({ browser }) => {
  const owner = await signedIn(browser, OWNER);
  await owner.goto("/audit-log");
  const rows = owner.getByRole("table").locator("tbody tr");
  for (const what of ["Removed a day without delivery", "Changed the delivery days of reseller Aling Rosa", "Added a day without delivery"]) {
    const row = rows.filter({ hasText: what });
    await expect(row).toHaveCount(1);
    await expect(row.locator("td").nth(1)).toHaveText("E2E Owner (owner)");
  }
  await expect(rows.filter({ hasText: "Added a day without delivery" })).toContainText(/Day without delivery: none → \w{3}, \d{1,2} \w{3} \d{4}/);
  // The note is the owner's and is never recorded.
  await expect(owner.locator("main")).not.toContainText("Supplier strike");
  await owner.context().close();
});
