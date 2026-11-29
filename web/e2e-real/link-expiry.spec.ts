// Reseller link expiry through the real stack. The API has no clock to move, so the spec moves one
// reseller's expiry into the past in the run's own schema (`expireResellerLink` in support.ts).
import { expect, test } from "@playwright/test";
import { API_URL } from "./env";
import { addProduct, createBusiness, expireResellerLink, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "link-expiry-owner";

/** The calendar date of an instant in Manila as the resellers page words it, such as `26 Feb 2027`. */
function manilaDay(instant: Date): string {
  const parts = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", year: "numeric", timeZone: "Asia/Manila" }).formatToParts(instant);
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
  return `${get("day")} ${get("month")} ${get("year")}`;
}

test("the expiry helper refuses a schema that is not a county_e2e_ one", () => {
  for (const schema of ["public", "county", "county_e2e", "county_test_1", ""]) {
    expect(() => expireResellerLink("any-token", schema)).toThrow(/only county_e2e_\* schemas/);
  }
});

test("the expiry helper fails when no reseller has the token, without repeating it", () => {
  const token = "no-such-token-9f3a";
  let message = "";
  try {
    expireResellerLink(token);
  } catch (error) {
    message = (error as Error).message;
  }
  expect(message).toMatch(/exactly one reseller row/);
  expect(message).not.toContain(token);
});

let oldLink = "";
let newLink = "";

test("a new link expires in 90 days, then reads as expired and answers 404, also to an order", async ({ browser }) => {
  const inNinetyDays = manilaDay(new Date(Date.now() + 90 * 86_400_000));
  const page = await signedIn(browser, OWNER);
  await createBusiness(page, "Expiry Test Foods");
  await page.getByRole("link", { name: "Products" }).click();
  await addProduct(page, "Longganisa Hamonado", "pack", "120");
  await page.getByRole("link", { name: "Resellers" }).click();
  await page.getByRole("button", { name: "Add reseller" }).first().click();
  const add = page.getByRole("dialog", { name: "Add reseller" });
  await add.getByLabel("Name").fill("Ka Bert");
  await add.getByLabel("Mobile number").fill("0918 765 4321");
  await add.getByRole("button", { name: "Add", exact: true }).click();
  const reveal = page.getByRole("dialog", { name: "Send this link to Ka Bert" });
  await expect(reveal.getByText(`Link expires ${inNinetyDays}`)).toBeVisible();
  oldLink = (await reveal.locator("div", { hasText: "/order/" }).last().textContent())!.trim();
  await reveal.getByRole("button", { name: "Done" }).click();

  const bert = page.getByRole("row", { name: /Ka Bert/ });
  await expect(bert.getByText(`Link expires ${inNinetyDays}`)).toBeVisible();
  await expect(bert.getByRole("button", { name: "Link", exact: true })).toBeVisible();

  // What an order from the live link looks like, kept to post again once the link has expired.
  const reseller = await resellerPage(browser);
  await reseller.goto(oldLink);
  const product = (await reseller.getByLabel("Quantity of Longganisa Hamonado").getAttribute("name"))!;
  const key = await reseller.locator('input[name="idempotencyKey"]').inputValue();

  // Ninety days pass.
  const token = oldLink.split("/").pop()!;
  expireResellerLink(token);
  await page.reload();
  await expect(bert.getByText(`Link expired ${manilaDay(new Date())}`)).toBeVisible();
  await expect(bert.getByRole("button", { name: "Link", exact: true })).toHaveCount(0);

  expect((await reseller.goto(oldLink))?.status()).toBe(404);
  await expect(reseller.getByText("This link is no longer active.")).toBeVisible();
  const viaPage = await reseller.request.post(oldLink, { form: { idempotencyKey: key, [product]: "1" } });
  expect(viaPage.status()).toBe(404);
  const viaApi = await fetch(`${API_URL}/order/${token}/orders`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [{ productId: Number(product.slice(1)), quantity: 1 }], idempotencyKey: key }),
  });
  expect(viaApi.status).toBe(404);
  await reseller.context().close();
});

test("reissuing gives a different link that expires in 90 days and opens; the old one stays 404", async ({ browser }) => {
  const inNinetyDays = manilaDay(new Date(Date.now() + 90 * 86_400_000));
  const page = await signedIn(browser, OWNER);
  await page.goto("/resellers");
  const bert = page.getByRole("row", { name: /Ka Bert/ });
  await bert.getByRole("button", { name: "Reissue link" }).click();
  await page.getByRole("dialog", { name: "Reissue the link for Ka Bert?" }).getByRole("button", { name: "Reissue" }).click();
  const fresh = page.getByRole("dialog", { name: "Send this link to Ka Bert" });
  await expect(fresh.getByText(`Link expires ${inNinetyDays}`)).toBeVisible();
  newLink = (await fresh.locator("div", { hasText: "/order/" }).last().textContent())!.trim();
  expect(newLink).not.toBe(oldLink);
  await fresh.getByRole("button", { name: "Done" }).click();
  await expect(bert.getByText(`Link expires ${inNinetyDays}`)).toBeVisible();
  await expect(bert.getByRole("button", { name: "Link", exact: true })).toBeVisible();

  const reseller = await resellerPage(browser);
  await reseller.goto(newLink);
  await expect(reseller.getByText("Ordering as Ka Bert")).toBeVisible();
  expect((await reseller.goto(oldLink))?.status()).toBe(404);
  await reseller.context().close();
});
