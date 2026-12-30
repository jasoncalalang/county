// The business's own units through the real stack (plan PI9 A): the owner adds a whole one and one
// that takes fractions, a reseller orders by both, an order keeps the name it was placed with, and
// another business has neither.
import { expect, test } from "@playwright/test";
import { addProduct, addReseller, createBusiness, createBusinessApi, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "units-owner";
const OTHER = "units-other-owner";
let link = "";

test("the owner adds Tray and g on the Units screen and puts a product on each", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await createBusiness(page, "Units Test Foods");
  await page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Products", exact: true }).click();
  await page.getByRole("link", { name: "Units", exact: true }).click();
  for (const [name, fractional] of [
    ["Tray", false],
    ["g", true],
  ] as const) {
    await page.getByRole("button", { name: "Add unit" }).click();
    const dialog = page.getByRole("dialog", { name: "Add unit" });
    await dialog.getByLabel("Name").fill(name);
    if (fractional) await dialog.getByLabel(/^Takes fractions/).check();
    await dialog.getByRole("button", { name: "Add", exact: true }).click();
    await expect(page.getByRole("row", { name: `${name} ${fractional ? "Takes fractions" : "Whole numbers only"} Active Retire`, exact: true })).toBeVisible();
  }
  await page.getByRole("link", { name: "\u2190 Products" }).click();
  await addProduct(page, "Itlog na Maalat", "Tray", "210");
  await addProduct(page, "Kasubha", "g", "90.50");
  await page.getByRole("link", { name: "Resellers" }).click();
  link = await addReseller(page, "Aling Rosa", "0917 123 4567");
});

test("a reseller orders 2 Tray and 0.5 g, and half a Tray is refused", async ({ browser }) => {
  const page = await resellerPage(browser);
  await page.goto(link);
  const tray = page.getByLabel("Quantity of Itlog na Maalat");
  await expect(tray).toHaveAttribute("step", "1");
  await expect(page.getByLabel("Quantity of Kasubha")).toHaveAttribute("step", "0.001");

  // The browser stops half a Tray before it is sent, so the server's answer is read by posting the form.
  const key = await page.locator('input[name="idempotencyKey"]').inputValue();
  const refused = await page.request.post(link, { form: { idempotencyKey: key, [(await tray.getAttribute("name"))!]: "0.5" } });
  expect(refused.status()).toBe(422);
  expect(await refused.text()).toContain("Enter a whole number from 0 to 9999.");

  await tray.fill("2");
  await page.getByLabel("Quantity of Kasubha").fill("0.5");
  await page.getByRole("button", { name: "Place order" }).click();
  await expect(page.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "2 Tray \u00d7 \u20b1210.00" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "0.5 g \u00d7 \u20b190.50" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "\u20b1465.25" })).toBeVisible();
});

test("after a rename the order still says Tray, and the price list says the new name", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await page.goto("/products/units");
  const table = page.getByRole("table");
  await table.getByRole("button", { name: "Tray", exact: true }).click();
  await table.getByLabel("Name of Tray").fill("Flat");
  await table.getByRole("button", { name: "Save" }).click();
  await expect(table.getByRole("button", { name: "Flat", exact: true })).toBeVisible();

  await page.goto("/orders");
  await page.getByRole("row", { name: /#1/ }).getByRole("link", { name: "#1" }).click();
  await expect(page.getByRole("cell", { name: "2 Tray", exact: true })).toBeVisible();
  await expect(page.getByRole("cell", { name: "0.5 g", exact: true })).toBeVisible();

  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await expect(reseller.getByText("Flat \u00b7 \u20b1210.00")).toBeVisible();
  await expect(reseller.getByText("Tray")).toHaveCount(0);
});

test("the audit log names the units, and another business has neither", async ({ browser }) => {
  const page = await signedIn(browser, OWNER);
  await page.goto("/audit-log");
  await expect(page.getByRole("row", { name: "Added the unit g Name: none \u2192 g Takes fractions: none \u2192 yes" })).toBeVisible();
  await expect(page.getByRole("row", { name: "Changed the unit Flat Name: Tray \u2192 Flat" })).toBeVisible();

  await createBusinessApi(OTHER, "Other Units Foods");
  const other = await signedIn(browser, OTHER);
  await other.goto("/products/units");
  await expect(other.getByRole("row", { name: /^kg/ })).toBeVisible();
  await expect(other.getByRole("row")).toHaveCount(4);

  // An id of the first business is no unit of this one: not to rename, and not to sell by.
  const [first] = ((await ownerApi(OWNER, "/units")).body as { id: number; name: string }[]).filter((unit) => unit.name === "Flat");
  expect((await ownerApi(OTHER, `/units/${first.id}`, { method: "PUT", body: { name: "Mine" } })).status).toBe(404);
  expect((await ownerApi(OTHER, "/products", { method: "POST", body: { name: "Itlog", unitId: first.id, price: 1 } })).status).toBe(404);
  expect((await ownerApi(OWNER, "/units")).body).toContainEqual(expect.objectContaining({ id: first.id, name: "Flat" }));
});
