// Import (plan PI8, E8) through the real stack: the owner imports products and resellers from files
// on the Import screen. They are in the lists, an imported reseller's link opens the price list, a
// product named like a formula is text, and the Audit log names the owner beside each. The same
// files again name every line as already there and add nothing, to the lists or to the log. A second
// owner sees none of it.
import { expect, test, type Locator, type Page } from "@playwright/test";
import { createBusinessApi, linkDialog, ownerApi, readLink, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "import-story-owner";
const OTHER_OWNER = "import-story-other-owner";
const PRODUCTS = 'name,unit,price,minimum\r\nLongganisa Hamonado,pack,120,\r\nTocino,KG,"₱1,320.50",1.5\r\n=1+1,pc,15,3\r\n';
const RESELLERS = "Mobile,Name\r\n0917 123 4567,Aling Rosa\r\n+639181234567,Ka Bert\r\n";

const section = (page: Page, kind: "products" | "resellers") => page.getByRole("region", { name: `Import ${kind}` });

async function importFile(part: Locator, text: string) {
  // The chooser of a products file opens once the units are there; setInputFiles does not wait for that.
  await expect(part.getByLabel("Choose a CSV file")).toBeEnabled();
  await part.getByLabel("Choose a CSV file").setInputFiles({ name: "list.csv", mimeType: "text/csv", buffer: Buffer.from(text) });
  await part.getByRole("button", { name: "Import", exact: true }).click();
}

async function counts(sub: string) {
  const sizes = [];
  for (const path of ["/products?limit=50", "/resellers?limit=50", "/audit-log"]) sizes.push((await ownerApi(sub, path)).body.items.length);
  return sizes;
}

test("products and resellers from two files are in the lists, and a link opens the price list", async ({ browser }) => {
  await createBusinessApi(OWNER, "Import Story Foods");
  const owner = await signedIn(browser, OWNER);
  await owner.goto("/products");
  await owner.getByRole("link", { name: "Import", exact: true }).click();

  await importFile(section(owner, "products"), PRODUCTS);
  await expect(section(owner, "products").getByText("Imported 3 products", { exact: true })).toBeVisible();
  await importFile(section(owner, "resellers"), RESELLERS);
  await expect(section(owner, "resellers").getByText("Imported 2 resellers", { exact: true })).toBeVisible();

  const nav = owner.getByRole("navigation", { name: "Dashboard" });
  await nav.getByRole("link", { name: "Products", exact: true }).click();
  const table = owner.getByRole("table");
  await expect(table.locator("tbody tr")).toHaveCount(3);
  await expect(table.getByRole("row", { name: /Longganisa Hamonado/ })).toContainText("₱120.00");
  await expect(table.getByRole("row", { name: /Tocino/ })).toContainText("₱1,320.50");
  await expect(table.getByRole("row", { name: /Tocino/ })).toContainText("1.5 kg");
  await expect(table.getByRole("row", { name: /=1\+1/ })).toContainText("₱15.00");

  await nav.getByRole("link", { name: "Resellers", exact: true }).click();
  await expect(table.locator("tbody tr")).toHaveCount(2);
  const row = table.getByRole("row", { name: /Ka Bert/ });
  await expect(row).toContainText("0918 123 4567");
  await row.getByRole("button", { name: "Link", exact: true }).click();
  const link = await readLink(linkDialog(owner, "Ka Bert"));
  await owner.context().close();

  const order = await resellerPage(browser);
  await order.goto(link);
  await expect(order.getByText("Ordering as Ka Bert")).toBeVisible();
  for (const name of ["Longganisa Hamonado", "Tocino", "=1+1"]) await expect(order.getByText(name, { exact: true })).toBeVisible();
  await order.context().close();
});

test("the Audit log names the owner beside each imported product and reseller", async ({ browser }) => {
  const owner = await signedIn(browser, OWNER);
  await owner.goto("/audit-log");
  const rows = owner.getByRole("table").locator("tbody tr");
  // Newest first, so each file's last line comes first.
  const expected: [what: string, change?: string][] = [
    ["Added reseller Ka Bert"],
    ["Added reseller Aling Rosa"],
    ["Added product =1+1", "Price: none → ₱15.00"],
    ["Added product Tocino", "Price: none → ₱1,320.50"],
    ["Added product Longganisa Hamonado", "Price: none → ₱120.00"],
  ];
  await expect(rows).toHaveCount(expected.length);
  for (const [i, [what, change]] of expected.entries()) {
    await expect(rows.nth(i).locator("td").nth(1)).toHaveText("E2E Owner (owner)");
    await expect(rows.nth(i)).toContainText(what);
    if (change) await expect(rows.nth(i)).toContainText(change);
  }
  const text = await owner.locator("main").innerText();
  for (const secret of ["0917", "0918", "/order/"]) expect(text).not.toContain(secret);
  await owner.context().close();
});

test("the same files again name every line as already there and add nothing", async ({ browser }) => {
  const before = await counts(OWNER);
  expect(before).toEqual([3, 2, 5]);
  const owner = await signedIn(browser, OWNER);
  await owner.goto("/import");
  await importFile(section(owner, "products"), PRODUCTS);
  await expect(section(owner, "products").getByRole("listitem")).toHaveText(
    [2, 3, 4].map((line) => `Line ${line}, Name: An active product already has this name`),
  );
  await importFile(section(owner, "resellers"), RESELLERS);
  await expect(section(owner, "resellers").getByRole("listitem")).toHaveText(
    [2, 3].map((line) => `Line ${line}, Mobile: Another reseller already has this number`),
  );
  await owner.context().close();
  expect(await counts(OWNER)).toEqual(before);
});

test("a second owner sees none of it, and imports the same names and numbers as their own", async ({ browser }) => {
  await createBusinessApi(OTHER_OWNER, "Other Import Foods");
  expect(await counts(OTHER_OWNER)).toEqual([0, 0, 0]);
  const other = await signedIn(browser, OTHER_OWNER);
  await other.goto("/products");
  await expect(other.getByRole("heading", { name: "No products yet" })).toBeVisible();
  await other.goto("/import");
  await importFile(section(other, "products"), PRODUCTS);
  await expect(section(other, "products").getByText("Imported 3 products", { exact: true })).toBeVisible();
  await importFile(section(other, "resellers"), RESELLERS);
  await expect(section(other, "resellers").getByText("Imported 2 resellers", { exact: true })).toBeVisible();
  await other.context().close();
  expect(await counts(OTHER_OWNER)).toEqual([3, 2, 5]);
  expect(await counts(OWNER)).toEqual([3, 2, 5]);
});
