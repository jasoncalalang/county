// Reports and the statement of account (plan PI8, E5) through the real stack: a reseller named like
// a spreadsheet formula orders with a note like one, and the owner delivers. For the order's own
// delivery date (the API dates it, in real time), the orders file has the byte order mark, CRLF and
// both cells guarded with a leading '; the three sales files agree; the statement shows the order
// and the line on input tax. A second owner's files are headers alone, and the first owner's
// statement address shows them nothing.
import { randomUUID } from "node:crypto";
import { readFile } from "node:fs/promises";
import { expect, test, type Page } from "@playwright/test";
import { API_URL } from "./env";
import { addProductApi, addResellerApi, baseSellingUnitApi, createBusinessApi, ownerApi, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "reports-story-owner";
const OTHER_OWNER = "reports-story-other-owner";
const NAME = '=HYPERLINK("https://example.test","Rosa")';
const NOTE = "@SUM(1,2)";
const NOT_FOR_INPUT_TAX = "THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX";
const FILES = ["Orders", "Sales by reseller", "Sales by product", "Sales by delivery date"];
let resellerId = 0;
let orderNumber = 0;
let date = "";

/** A CSV cell as the API writes text: quoted, quotes doubled. */
const quoted = (text: string) => `"${text.replaceAll('"', '""')}"`;

/** Saves the file of this button, and checks it starts with the byte order mark and ends every record with CRLF. */
async function download(page: Page, label: string): Promise<{ name: string; records: string[] }> {
  const saved = page.waitForEvent("download");
  await page.getByRole("button", { name: label, exact: true }).click();
  const file = await saved;
  const bytes = await readFile((await file.path())!);
  expect([...bytes.subarray(0, 3)], `${label} starts with the byte order mark`).toEqual([0xef, 0xbb, 0xbf]);
  const text = bytes.subarray(3).toString("utf8");
  expect(text.endsWith("\r\n"), `${label} ends its last record with CRLF`).toBe(true);
  expect(text.replaceAll("\r\n", ""), `${label} has no bare line feed`).not.toContain("\n");
  return { name: file.suggestedFilename(), records: text.split("\r\n").slice(0, -1) };
}

async function reportsFor(page: Page) {
  await page.goto("/reports");
  await page.getByLabel("From").fill(date);
  await page.getByLabel("To", { exact: true }).fill(date);
}

test("set up: a reseller named like a formula orders with a note like one, and the owner delivers", async () => {
  await createBusinessApi(OWNER, "Reports Story Foods");
  const sellingUnitId = await baseSellingUnitApi(OWNER, await addProductApi(OWNER, "Longganisa Hamonado", "pack", 120));
  const reseller = await addResellerApi(OWNER, NAME, "0917 123 4567");
  resellerId = reseller.id;
  const token = reseller.orderLink.split("/order/")[1];
  const posted = await fetch(`${API_URL}/order/${token}/orders`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [{ sellingUnitId, quantity: 10 }], idempotencyKey: randomUUID(), note: NOTE }),
  });
  expect(posted.status).toBe(201);
  const order = (await posted.json()) as { id: number; number: number; deliveryDate: string };
  orderNumber = order.number;
  date = order.deliveryDate;
  expect((await ownerApi(OWNER, `/orders/${order.id}/confirm`, { method: "POST" })).status).toBe(200);
  expect((await ownerApi(OWNER, `/orders/${order.id}/deliver`, { method: "POST", body: { paid: false } })).status).toBe(200);
});

test("the orders file guards both cells, and the three sales files agree", async ({ browser }) => {
  const owner = await signedIn(browser, OWNER);
  await reportsFor(owner);

  const orders = await download(owner, "Orders");
  expect(orders.name).toBe(`county-orders-${date}-to-${date}.csv`);
  expect(orders.records).toHaveLength(2);
  expect(orders.records[1]).toContain(quoted(`'${NAME}`));
  expect(orders.records[1]).toContain(quoted(`'${NOTE}`));
  expect(orders.records[1]).toContain(quoted("0917 123 4567"));

  const byReseller = await download(owner, "Sales by reseller");
  expect(byReseller.records.slice(1)).toEqual([`${quoted(`'${NAME}`)},${quoted("0917 123 4567")},1,1200.00,0.00,1200.00`]);
  const byProduct = await download(owner, "Sales by product");
  expect(byProduct.records.slice(1)).toEqual([`${quoted("Longganisa Hamonado")},${quoted("pack")},10,1200.00,${quoted("")}`]);
  const byDate = await download(owner, "Sales by delivery date");
  expect(byDate.records.slice(1)).toEqual([`${date},1,1200.00,0.00,1200.00`]);
  await owner.context().close();
});

test("the statement shows the order and the line", async ({ browser }) => {
  const owner = await signedIn(browser, OWNER);
  await owner.goto("/resellers");
  await owner.getByRole("table").getByRole("row", { name: /HYPERLINK/ }).getByRole("link", { name: "Statement" }).click();
  await owner.getByLabel("From").fill(date);
  await owner.getByLabel("To", { exact: true }).fill(date);
  await owner.getByRole("button", { name: "Show", exact: true }).click();
  const main = owner.getByRole("main");
  await expect(main.getByText(NAME, { exact: true }).filter({ visible: true })).toBeVisible();
  const rows = main.getByRole("table").locator("tbody tr");
  await expect(rows).toHaveCount(1);
  await expect(rows.first()).toContainText(`#${orderNumber}`);
  // Its total, nothing paid of it, and all of it left.
  await expect(rows.first().getByRole("cell").filter({ hasText: "₱" })).toHaveText(["₱1,200.00", "₱0.00", "₱1,200.00"]);
  await expect(main.getByText(NOT_FOR_INPUT_TAX)).toBeVisible();
  await owner.context().close();
});

test("a second owner's files are headers alone, and the first owner's statement shows them nothing", async ({ browser }) => {
  await createBusinessApi(OTHER_OWNER, "Other Reports Foods");
  const other = await signedIn(browser, OTHER_OWNER);
  await reportsFor(other);
  for (const label of FILES) expect((await download(other, label)).records, label).toHaveLength(1);

  await other.goto(`/resellers/${resellerId}/statement`);
  await expect(other.getByText("Could not load the statement, try again")).toBeVisible();
  await expect(other.getByText(NAME)).toHaveCount(0);
  await expect(other.getByText(NOT_FOR_INPUT_TAX)).toHaveCount(0);
  expect((await ownerApi(OTHER_OWNER, `/resellers/${resellerId}/statement?from=${date}&to=${date}`)).status).toBe(404);
  await other.context().close();
});
