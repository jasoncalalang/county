// Two branches through the real stack (plan PI15 B, B-E2): the owner adds Cebu on Settings, with a cut-off
// that is still to come while Main's has gone by, and puts one reseller at each. Two orders placed in the
// same minute are for different days, and a reseller is refused goods that only the other branch has, until
// they are moved there (C-E2).
import { expect, test, type Browser, type Page } from "@playwright/test";
import { formatShortDate } from "../lib/format";
import { API_URL } from "./env";
import { addProductApi, addReseller, createBusinessApi, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "branches-story-owner";
const PRODUCT = "Longganisa Hamonado";
const DAY = 86_400_000;
const MARKUP = "<img src=x onerror=alert(1)>";
let rosa = "";
let ben = "";

/** The date the API gives an order placed through this link now. */
async function dateNow(link: string): Promise<string> {
  const catalog = await fetch(`${API_URL}/order/${link.split("/order/")[1]}`);
  expect(catalog.status).toBe(200);
  return ((await catalog.json()) as { deliveryDate: string }).deliveryDate;
}

/** Changes the cut-off of a branch on its card. */
async function setCutoff(page: Page, name: string, cutoff: string, said: string) {
  await page.getByRole("button", { name: `Change ${name}` }).click();
  const dialog = page.getByRole("dialog", { name: `Change ${name}` });
  await dialog.getByLabel("Cut-off time").fill(cutoff);
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByRole("list", { name: "Branches" }).getByRole("listitem").filter({ hasText: name })).toContainText(`Cut-off ${said}`);
}

/** Opens a reseller's page, with JavaScript off, and orders so much. */
async function order(browser: Browser, link: string, quantity: string): Promise<Page> {
  const page = await resellerPage(browser);
  await page.goto(link);
  await page.getByLabel(`Quantity of ${PRODUCT}`).fill(quantity);
  await page.getByRole("button", { name: "Place order" }).click();
  return page;
}

const levelRow = (page: Page, branch: string) =>
  page.getByRole("table").getByRole("row").filter({ has: page.getByRole("link", { name: PRODUCT }) }).filter({ has: page.getByRole("cell", { name: branch, exact: true }) });

test("the owner adds a branch, gives each its cut-off and puts a reseller at each", async ({ browser }) => {
  await createBusinessApi(OWNER, "Branch Story Foods");
  await addProductApi(OWNER, PRODUCT, "pack", 120);
  const page = await signedIn(browser, OWNER);
  await page.goto("/settings");
  await page.getByRole("button", { name: "Add a branch" }).click();
  const adding = page.getByRole("dialog", { name: "Add a branch" });
  await adding.getByLabel("Branch name").fill("Cebu");
  await adding.getByRole("button", { name: "Add", exact: true }).click();
  await expect(adding).toBeHidden();
  await setCutoff(page, "Main", "00:00", "12:00 AM");
  await setCutoff(page, "Cebu", "23:59", "11:59 PM");

  await page.goto("/resellers");
  rosa = await addReseller(page, "Aling Rosa", "0917 123 4567", "Main");
  ben = await addReseller(page, "Mang Ben", "0918 765 4321", "Cebu");
  await page.context().close();
});

test("two orders placed in the same minute are for different days", async ({ browser }) => {
  const [late, early] = [await dateNow(rosa), await dateNow(ben)];
  expect(Date.parse(late) - Date.parse(early)).toBe(DAY);
  for (const [link, date, heading] of [[rosa, late, "Order #1 placed"], [ben, early, "Order #2 placed"]]) {
    const page = await order(browser, link, "2");
    await expect(page.getByRole("heading", { name: heading })).toBeVisible();
    await expect(page.getByText(`Delivery on ${formatShortDate(date)}`)).toBeVisible();
    await expect(page.locator("body")).not.toContainText(/Cebu|Main|branch/i);
    await page.context().close();
  }
  const { items } = (await ownerApi(OWNER, "/orders")).body as { items: { number: number; deliveryDate: string }[] };
  expect(items.map(({ number, deliveryDate }) => [number, deliveryDate]).sort()).toEqual([[1, late], [2, early]]);
});

test("a reseller is refused goods that only the other branch has, and has them once they come to their own", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await page.goto("/products");
  await page.getByRole("table").getByRole("button", { name: `Track stock, ${PRODUCT}` }).click();
  const start = page.getByRole("dialog", { name: `Track the stock of ${PRODUCT}` });
  await start.getByLabel(`${PRODUCT} at Main`).fill("40");
  await start.getByLabel(`${PRODUCT} at Cebu`).fill("5");
  await start.getByRole("button", { name: "Start tracking" }).click();
  await expect(start).toBeHidden();
  await page.goto("/stock");
  await expect(levelRow(page, "Main")).toContainText("40 on hand, 2 promised, 38 available");
  await expect(levelRow(page, "Cebu")).toContainText("5 on hand, 2 promised, 3 available");

  const refused = await order(browser, ben, "10");
  await expect(refused.getByRole("alert").getByRole("link", { name: `Only 3 pack of ${PRODUCT} left.` })).toBeVisible();
  const placed = await order(browser, rosa, "10");
  await expect(placed.getByRole("heading", { name: "Order #3 placed" })).toBeVisible();
  await placed.context().close();

  await page.reload();
  await expect(levelRow(page, "Main")).toContainText("40 on hand, 12 promised, 28 available");
  await levelRow(page, "Cebu").getByRole("button", { name: "Received or removed" }).click();
  const adjust = page.getByRole("dialog", { name: `Received or removed: ${PRODUCT} at Cebu` });
  await adjust.getByLabel("Reason").selectOption("Received");
  await adjust.getByLabel("Quantity in pack").fill("7");
  await adjust.getByRole("button", { name: "Save" }).click();
  await expect(levelRow(page, "Cebu")).toContainText("12 on hand, 2 promised, 10 available");
  await expect(levelRow(page, "Main")).toContainText("40 on hand, 12 promised, 28 available");

  await refused.getByRole("button", { name: "Place order" }).click();
  await expect(refused.getByRole("heading", { name: "Order #4 placed" })).toBeVisible();
  await refused.context().close();
  await page.reload();
  await expect(levelRow(page, "Cebu")).toContainText("12 on hand, 12 promised, 0 available");
  await page.context().close();
});

test("a transfer makes an order possible that was refused, and its note is text", async ({ browser }) => {
  const refused = await order(browser, ben, "6");
  await expect(refused.getByRole("alert").getByRole("link", { name: `${PRODUCT} is out of stock.` })).toBeVisible();

  const page = await signedIn(browser, OWNER);
  await page.goto("/stock/transfers");
  await page.getByRole("button", { name: "Move stock" }).click();
  const dialog = page.getByRole("dialog", { name: "Move stock" });
  await dialog.getByLabel("From").selectOption("Main");
  await dialog.getByLabel("Item", { exact: true }).selectOption(`${PRODUCT} (40 pack)`);
  await dialog.getByLabel("Quantity in pack").fill("41");
  await dialog.getByLabel("Note (optional)").fill(MARKUP);
  await dialog.getByRole("button", { name: "Move", exact: true }).click();
  await expect(dialog.getByText("Only 40 on hand: count the stock instead")).toBeVisible();
  await dialog.getByLabel("Quantity in pack").fill("10");
  await dialog.getByRole("button", { name: "Move", exact: true }).click();
  await expect(dialog).toBeHidden();
  const moved = page.getByRole("list", { name: "What was moved" }).getByRole("listitem");
  await expect(moved).toContainText("From Main to Cebu");
  await expect(moved).toContainText(`10 pack ${PRODUCT}`);
  await expect(moved).toContainText(MARKUP);
  await expect(page.locator("img[src='x']")).toHaveCount(0);
  await page.goto("/stock");
  await expect(levelRow(page, "Main")).toContainText("30 on hand, 12 promised, 18 available");
  await expect(levelRow(page, "Cebu")).toContainText("22 on hand, 12 promised, 10 available");
  await levelRow(page, "Cebu").getByRole("link", { name: PRODUCT }).click();
  await expect(page.getByRole("table", { name: "History" }).getByRole("row", { name: /^Moved from Main \+10 22 / })).toBeVisible();

  await refused.getByRole("button", { name: "Place order" }).click();
  await expect(refused.getByRole("heading", { name: "Order #5 placed" })).toBeVisible();
  await refused.context().close();
  await page.context().close();
});
