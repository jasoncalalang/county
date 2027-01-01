// Online payments through the real stack (plan PI17, C-E3), on a stand-in for PayMongo: the owner connects an account,
// a reseller pays an order from the link and the signed event records it. Of a second order nothing is told, and
// "Check now" finds it. Another business is 404 to the check, and an event that PayMongo did not sign is 404 too.
import { randomBytes, randomUUID } from "node:crypto";
import { expect, test, type Page } from "@playwright/test";
import { API_URL, PAYMONGO_URL } from "./env";
import { addProductApi, addResellerApi, baseSellingUnitApi, createBusinessApi, ownerApi, resellerPage, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "online-payments-owner";
const OTHER_OWNER = "online-payments-other-owner";
/** Made here, so that no file holds what looks like a key. */
const KEY = ["sk", "live", randomBytes(12).toString("hex")].join("_");
let link = "";
let sellingUnitId = 0;
let resellerId = 0;

/** An order of so many packs at ₱120.00, placed through the link and confirmed. */
async function place(quantity: number): Promise<number> {
  const placed = await fetch(`${API_URL}/order/${link.split("/order/")[1]}/orders`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [{ sellingUnitId, quantity }], idempotencyKey: randomUUID(), note: "" }),
  });
  expect(placed.status).toBe(201);
  const { id } = (await placed.json()) as { id: number };
  expect((await ownerApi(OWNER, `/orders/${id}/confirm`, { method: "POST" })).status).toBe(200);
  return id;
}

/** The order's page as its reseller opens it. */
const openOrder = (page: Page, id: number) => page.goto(`${link}/orders/${id}`);
/** From the order's page to PayMongo's, as the reseller goes, and back. */
async function pay(page: Page, button: string, amount: string, how: string) {
  await page.getByRole("button", { name: button }).click();
  await expect(page.getByText(amount)).toBeVisible();
  await page.getByRole("button", { name: how }).click();
  await expect(page).toHaveURL(/\/order\/payment-return$/);
  await expect(page.getByRole("heading", { name: "To see your order, open the link your supplier sent you." })).toBeVisible();
}
const recorded = async () => (await ownerApi(OWNER, `/resellers/${resellerId}/payments`)).body.items as { amount: number; online: boolean; onlineChannel: string }[];

test("the owner connects an account on Settings, and the key is not there again", async ({ browser }) => {
  await createBusinessApi(OWNER, "Online Payments Foods");
  sellingUnitId = await baseSellingUnitApi(OWNER, await addProductApi(OWNER, "Longganisa Hamonado", "pack", 120));
  ({ id: resellerId, orderLink: link } = await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567"));

  const page = await signedIn(browser, OWNER);
  await page.goto("/settings");
  const section = page.getByRole("region", { name: "Online payments" });
  await expect(section).toContainText("No PayMongo account is connected");
  await section.getByLabel("PayMongo secret key").fill(KEY);
  await section.getByRole("button", { name: "Connect" }).click();
  await expect(section).toContainText("Connected in live mode since");
  await expect(section.getByLabel("PayMongo secret key")).toHaveValue("");
  const account = await ownerApi(OWNER, "/settings/online-payments");
  expect(account.body).toEqual({ available: true, state: "live", connectedAt: expect.any(String) });
  await page.goto("/audit-log");
  await expect(page.getByText("Online payments: none → live mode")).toBeVisible();
  await page.context().close();
});

test("a reseller pays an order from the link, and the event that PayMongo signed records it", async ({ browser }) => {
  const id = await place(10);
  const reseller = await resellerPage(browser);
  await openOrder(reseller, id);
  await pay(reseller, "Pay ₱1,200.00 online", "PHP 1200.00", "Pay with QR Ph");
  await openOrder(reseller, id);
  await expect(reseller.getByText("Paid", { exact: true })).toBeVisible();
  await expect(reseller.getByRole("button", { name: /^Pay/ })).toHaveCount(0);
  await reseller.context().close();

  const page = await signedIn(browser, OWNER);
  await page.goto(`/orders/${id}`);
  await expect(page.getByRole("region", { name: "Payments" }).getByRole("listitem")).toContainText("₱1,200.00 · Paid online (QR Ph)");
  await page.context().close();
});

test("an event that PayMongo did not sign is 404 and records nothing, of an order whose payment is awaited too", async () => {
  const before = await recorded();
  const id = await place(1);
  const started = await fetch(`${API_URL}/order/${link.split("/order/")[1]}/orders/${id}/online-payment`, { method: "POST" });
  const session = ((await started.json()) as { checkoutUrl: string }).checkoutUrl.split("/pay/")[1];
  const payment = { id: "pay_1", attributes: { status: "paid", amount: 12_000, currency: "PHP", source: { type: "qrph" } } };
  const forged = JSON.stringify({ data: { type: "event", attributes: { type: "checkout_session.payment.paid", data: { id: session, attributes: { status: "active", payments: [payment] } } } } });
  const signature = `t=${Math.floor(Date.now() / 1000)},te=,li=${"0".repeat(64)}`;
  const headers = { "content-type": "application/json", "paymongo-signature": signature };
  const hooks = (await (await fetch(`${PAYMONGO_URL}/hooks`)).json()) as string[];
  expect(hooks).toHaveLength(1);
  for (const hook of [hooks[0], hooks[0].replace(/[^/]+$/, "A".repeat(22))]) {
    expect((await fetch(hook, { method: "POST", headers, body: forged })).status).toBe(404);
  }
  expect(await recorded()).toEqual(before);
  expect((await ownerApi(OWNER, `/orders/${id}`)).body).toMatchObject({ paid: false, onlinePayment: { state: "open", amount: 120 } });
});

test("a payment that no event told of is found by Check now, once a minute at most, and not by another business", async ({ browser }) => {
  // County called PayMongo when it made the session, and asks it again a minute later at the earliest.
  test.setTimeout(150_000);
  const id = await place(2);
  const reseller = await resellerPage(browser);
  await openOrder(reseller, id);
  await pay(reseller, "Pay ₱240.00 online", "PHP 240.00", "Pay, and tell nobody");
  await openOrder(reseller, id);
  await expect(reseller.getByText("If you have paid, it shows here within a few minutes.")).toBeVisible();

  await createBusinessApi(OTHER_OWNER, "Other Online Foods");
  expect((await ownerApi(OTHER_OWNER, `/orders/${id}/online-payment/check`, { method: "POST" })).status).toBe(404);

  const page = await signedIn(browser, OWNER);
  await page.goto(`/orders/${id}`);
  const awaited = page.getByRole("region", { name: "Online payment", exact: true });
  const check = awaited.getByRole("button", { name: "Check now" });
  await expect(awaited).toContainText(/Online payment of ₱240\.00 started .+, not confirmed/);
  await check.click();
  await expect(awaited.getByRole("status")).toHaveText("PayMongo was asked less than a minute ago. Try again shortly.");
  expect(await recorded()).toHaveLength(1);

  await expect(async () => {
    await check.click();
    await expect(awaited.getByRole("status")).toHaveText("No online payment is awaited any more", { timeout: 2_000 });
  }).toPass({ timeout: 90_000, intervals: [5_000] });
  await expect(page.getByRole("region", { name: "Payments" }).getByRole("listitem")).toContainText("₱240.00 · Paid online (QR Ph)");
  await page.context().close();
  expect(await recorded()).toMatchObject([{ amount: 240, online: true, onlineChannel: "qrph" }, { amount: 1200, online: true, onlineChannel: "qrph" }]);

  await openOrder(reseller, id);
  await expect(reseller.getByText("Paid", { exact: true })).toBeVisible();
  await reseller.context().close();
});
