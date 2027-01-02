// Notifications through the real stack: an order placed from a link is in the list and the count of the owner and of a
// staff member, each marks their own, and a second business has none of it and cannot mark it. This stack sends no email.
import { expect, test, type Page } from "@playwright/test";
import { addProductApi, addResellerApi, createBusinessApi, ownerApi, resellerPage, signedIn, type TokenClaims } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "notifications-owner";
const MEMBER = "notifications-member";
const OTHER = "notifications-other";
const CLAIMS: TokenClaims = { name: "Told Member", email: "told.member@gmail.com", email_verified: true };

const link = (page: Page, name = "Notifications") => page.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name, exact: true });
const rows = (page: Page) => page.getByRole("table").locator("tbody tr");

async function opened(page: Page) {
  await page.goto("/notifications");
  await expect(page.getByRole("heading", { name: "Notifications", level: 1 })).toBeVisible();
  // The switch is there, and off for good: nothing of this stack could send.
  const email = page.getByRole("region", { name: "Email", exact: true });
  await expect(email.getByRole("switch", { name: "Email me about new notifications" })).toBeDisabled();
  await expect(email.getByText("Email is not set up on this server, so it cannot be turned on.")).toBeVisible();
}

test("an order from a link is in the list and the count of the owner and of a staff member, and each marks their own", async ({ browser }) => {
  await createBusinessApi(OWNER, "Told Foods");
  await addProductApi(OWNER, "Longganisa Hamonado", "pack", 120);
  const { orderLink } = await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567");
  expect((await ownerApi(OWNER, "/staff/invitations", { method: "POST", body: { email: CLAIMS.email } })).status).toBe(201);
  const [invitation] = (await ownerApi(MEMBER, "/invitations", { claims: CLAIMS })).body as { id: number }[];
  expect((await ownerApi(MEMBER, `/invitations/${invitation.id}/accept`, { method: "POST", claims: CLAIMS })).status).toBe(204);

  const owner = await signedIn(browser, OWNER);
  await opened(owner);
  await expect(owner.getByRole("heading", { name: "No notifications yet" })).toBeVisible();
  await expect(link(owner)).toBeVisible();

  const reseller = await resellerPage(browser);
  await reseller.goto(orderLink);
  await reseller.getByLabel("Quantity of Longganisa Hamonado").fill("10");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await reseller.context().close();

  const member = await signedIn(browser, MEMBER, 1280, CLAIMS);
  for (const page of [owner, member]) {
    await opened(page);
    await expect(rows(page)).toHaveCount(1);
    await expect(rows(page)).toContainText("Aling Rosa placed order #1");
    await expect(rows(page)).toContainText("New");
    await expect(link(page, "Notifications, 1 unread")).toBeVisible();
  }

  await owner.getByRole("button", { name: "Mark all as read" }).click();
  await expect(owner.getByText("All marked as read")).toBeVisible();
  await expect(rows(owner)).not.toContainText("New");
  await expect(link(owner)).toBeVisible();
  await owner.reload();
  await expect(rows(owner)).toHaveCount(1);
  await expect(rows(owner)).not.toContainText("New");
  await expect(owner.getByRole("button", { name: "Mark all as read" })).toHaveCount(0);
  await member.reload();
  await expect(rows(member)).toContainText("New");
  await expect(link(member, "Notifications, 1 unread")).toBeVisible();

  await rows(member).getByRole("link", { name: "order #1" }).click();
  await expect(member.getByRole("heading", { name: "Order #1", level: 1 })).toBeVisible();
});

test("a second business has no row and no number, and marking with the first one's id marks nothing of the first", async ({ browser }) => {
  await createBusinessApi(OTHER, "Untold Foods");
  const [{ id }] = (await ownerApi(MEMBER, "/notifications", { claims: CLAIMS })).body.items as { id: number }[];
  expect((await ownerApi(OTHER, "/notifications/read", { method: "POST", body: { upTo: id } })).status).toBe(204);

  const other = await signedIn(browser, OTHER);
  await opened(other);
  await expect(other.getByRole("heading", { name: "No notifications yet" })).toBeVisible();
  await expect(rows(other)).toHaveCount(0);
  await expect(link(other)).toBeVisible();
  await expect(other.getByText("Aling Rosa")).toHaveCount(0);

  expect((await ownerApi(MEMBER, "/notifications/count", { claims: CLAIMS })).body).toEqual({ unread: 1 });
});
