// Texts to resellers through the real stack (plan PI19, E-R1), on a stand-in for Semaphore: the owner connects an
// account, turns a reseller's texts on and confirms an order, and the list says what became of the text. Another
// business sees nothing of it and cannot switch the reseller. What staff may do of it is in staff.spec.ts.
import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { API_URL, SEMAPHORE_URL } from "./env";
import { addProductApi, addResellerApi, baseSellingUnitApi, createBusinessApi, ownerApi, signedIn } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "sms-owner";
const OTHER = "sms-other-owner";
/** Made here, so that no file holds what looks like a key. */
const KEY = randomUUID().replaceAll("-", "");
let orderLink = "";
let sellingUnitId = 0;
let resellerId = 0;

/** What the stand-in was asked to send for this account. */
const sent = async () => (await (await fetch(`${SEMAPHORE_URL}/texts?apikey=${KEY}`)).json()) as { number: string; message: string; sender: string }[];

/** Whether it is a time of day in Manila when the API, which reads the real clock, sends: 5 minutes clear of 7:00 and of 21:00. */
function sending(now = new Date()): boolean {
  const clock = new Intl.DateTimeFormat("en-GB", { timeZone: "Asia/Manila", hour: "2-digit", minute: "2-digit" }).format(now);
  return clock >= "07:05" && clock < "20:55";
}

test("the owner connects an account on Settings, and turns a reseller's texts on", async ({ browser }) => {
  await createBusinessApi(OWNER, "Texted Foods");
  sellingUnitId = await baseSellingUnitApi(OWNER, await addProductApi(OWNER, "Longganisa Hamonado", "pack", 120));
  ({ id: resellerId, orderLink } = await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567"));

  const page = await signedIn(browser, OWNER);
  await page.goto("/settings");
  const section = page.getByRole("region", { name: "Text messages" });
  await expect(section.getByRole("status")).toContainText("No Semaphore account is connected");
  await section.getByLabel("Semaphore API key").fill(KEY);
  await section.getByLabel("Sender name (optional)").fill("ROSAS");
  await section.getByRole("button", { name: "Connect" }).click();
  await expect(section.getByRole("status")).toHaveText(/^Connected since .+\. Texts show as from ROSAS\.$/);
  await expect(section.getByLabel("Semaphore API key")).toHaveValue("");
  const account = await ownerApi(OWNER, "/settings/sms");
  expect(account.body).toEqual({ available: true, connected: true, senderName: "ROSAS", connectedAt: expect.any(String) });

  await page.goto("/resellers");
  const row = page.getByRole("row", { name: /Aling Rosa/ });
  await row.getByRole("button", { name: "Turn on texts" }).click();
  const dialog = page.getByRole("dialog", { name: "Turn on texts for Aling Rosa?" });
  await expect(dialog).toContainText("They get a text at 0917 123 4567");
  await dialog.getByRole("button", { name: "Turn on", exact: true }).click();
  await expect(row.getByText("Texts on", { exact: true })).toBeVisible();

  await page.goto("/audit-log");
  await expect(page.getByText("Sender name: none → ROSAS")).toBeVisible();
  await expect(page.getByText("Turned on texts for reseller Aling Rosa")).toBeVisible();
  await page.context().close();
});

test("a confirmed order makes one text, without a link, and the list says what became of it with neither number nor words", async ({ browser }) => {
  const placed = await fetch(`${API_URL}/order/${orderLink.split("/order/")[1]}/orders`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [{ sellingUnitId, quantity: 10 }], idempotencyKey: randomUUID(), note: "" }),
  });
  expect(placed.status).toBe(201);
  const { id } = (await placed.json()) as { id: number };
  const goes = sending();
  expect((await ownerApi(OWNER, `/orders/${id}/confirm`, { method: "POST" })).status).toBe(200);

  const page = await signedIn(browser, OWNER);
  const row = page.getByRole("table").locator("tbody tr");
  await expect(async () => {
    await page.goto("/settings/texts");
    await expect(row).toHaveText(goes ? /Sent$/ : /Sent$|Waiting/, { timeout: 2_000 });
  }).toPass({ timeout: 30_000 });
  await expect(row).toContainText("#1");
  await expect(row).toContainText("Aling Rosa");
  await expect(row).toContainText("Order confirmed");

  // Two rounds later it was still sent once. By night it waits, or was sent if the run went past 7:00.
  await page.waitForTimeout(5_000);
  const texts = await sent();
  if (goes) expect(texts).toHaveLength(1);
  else expect(texts.length).toBeLessThanOrEqual(1);
  for (const { number, message, sender } of texts) {
    expect(number).toBe("639171234567");
    expect(sender).toBe("ROSAS");
    expect(message).toContain("Texted Foods");
    expect(message).not.toMatch(/https?:|www\.|\/|order\/|127\.0\.0\.1/i);
  }

  const { body } = await ownerApi(OWNER, "/sms-messages");
  expect(body.items).toHaveLength(1);
  expect(Object.keys(body.items[0]).sort()).toEqual(["at", "id", "kind", "orderId", "orderNumber", "reason", "resellerId", "resellerName", "state"]);
  for (const told of ["9171234567", "917 123 4567", "Texted Foods", KEY]) expect(JSON.stringify(body)).not.toContain(told);

  await row.getByRole("link", { name: "#1" }).click();
  await expect(page.getByRole("heading", { name: "Order #1", level: 1 })).toBeVisible();
  await page.context().close();
});

test("another business has no text and no account, and is 404 to the first one's reseller", async ({ browser }) => {
  await createBusinessApi(OTHER, "Untexted Foods");
  const page = await signedIn(browser, OTHER);
  await page.goto("/settings/texts");
  await expect(page.getByRole("heading", { name: "No texts yet" })).toBeVisible();
  await page.context().close();
  expect((await ownerApi(OTHER, "/sms-messages")).body).toEqual({ items: [], nextCursor: null });
  expect((await ownerApi(OTHER, "/settings/sms")).body).toEqual({ available: true, connected: false, senderName: null, connectedAt: null });
  for (const action of ["start", "stop"]) expect((await ownerApi(OTHER, `/resellers/${resellerId}/sms/${action}`, { method: "POST" })).status, action).toBe(404);
  const [reseller] = (await ownerApi(OWNER, "/resellers")).body.items as { sms: boolean }[];
  expect(reseller.sms).toBe(true);
});
