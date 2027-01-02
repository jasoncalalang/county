// Staff through the real stack: the owner invites an address, a second person whose token is verified
// for it joins, works an order and shows by name in its history, is refused what only the owner may do, stops a
// reseller's texts, and is removed, and an invitation sent to them after they joined goes with them. A person whose
// token is not verified for the address sees no invitation.
import { randomUUID } from "node:crypto";
import { expect, test, type Page } from "@playwright/test";
import { addProduct, addReseller, createBusiness, mintIdToken, ownerApi, resellerPage, signedIn, type TokenClaims } from "./support";
import { API_URL } from "./env";

test.describe.configure({ mode: "serial" });

const OWNER = "staff-story-owner";
const MEMBER = "staff-story-member";
const UNVERIFIED = "staff-story-unverified";
const BUSINESS = "Staff Story Foods";
const MEMBER_NAME = "Story Member";
const ADDRESS = "staff.story@gmail.com";
const VERIFIED: TokenClaims = { name: MEMBER_NAME, email: ADDRESS, email_verified: true };
const NOT_VERIFIED: TokenClaims = { name: "Story Unverified", email: ADDRESS, email_verified: false };

let owner: Page;
let member: Page;
let link = "";

const nav = (page: Page) => page.getByRole("navigation", { name: "Dashboard" });

test("the owner sets up a business and invites an address", async ({ browser }) => {
  owner = await signedIn(browser, OWNER);
  await createBusiness(owner, BUSINESS);
  await owner.getByRole("link", { name: "Products" }).click();
  await addProduct(owner, "Longganisa Hamonado", "pack", "120");
  await owner.getByRole("link", { name: "Resellers" }).click();
  link = await addReseller(owner, "Aling Rosa", "0917 123 4567");

  await nav(owner).getByRole("link", { name: "Staff", exact: true }).click();
  await expect(owner.getByRole("heading", { name: "Staff", level: 1 })).toBeVisible();
  await owner.getByLabel("Email address").fill(`  ${ADDRESS.toUpperCase()} `);
  await owner.getByRole("button", { name: "Invite", exact: true }).click();
  await expect(owner.getByText(`sign in with Google as ${ADDRESS}. The invitation lasts 7 days.`)).toBeVisible();
  await expect(owner.getByRole("row", { name: ADDRESS })).toBeVisible();
});

test("a user with the same address, unverified, sees no invitation and cannot accept one", async ({ browser }) => {
  const page = await signedIn(browser, UNVERIFIED, 1280, NOT_VERIFIED);
  await page.goto("/");
  await expect(page).toHaveURL(/\/setup$/);
  await expect(page.getByRole("heading", { name: "Set up your business" })).toBeVisible();
  await expect(page.getByText("invited you to join as staff")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Join", exact: true })).toHaveCount(0);

  expect((await ownerApi(UNVERIFIED, "/invitations", { claims: NOT_VERIFIED })).body).toEqual([]);
  const invitations = (await ownerApi(OWNER, "/staff")).body.invitations as { id: number }[];
  expect(invitations).toHaveLength(1);
  const joined = await ownerApi(UNVERIFIED, `/invitations/${invitations[0].id}/accept`, { method: "POST", claims: NOT_VERIFIED });
  expect(joined.status).toBe(404);
  await page.context().close();
});

test("the verified person joins, confirms an order, and the owner sees their name in the history", async ({ browser }) => {
  const reseller = await resellerPage(browser);
  await reseller.goto(link);
  await reseller.getByLabel("Quantity of Longganisa Hamonado").fill("10");
  await reseller.getByRole("button", { name: "Place order" }).click();
  await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
  await reseller.context().close();

  member = await signedIn(browser, MEMBER, 1280, VERIFIED);
  await member.goto("/");
  await expect(member).toHaveURL(/\/setup$/);
  await expect(member.getByText(`${BUSINESS} invited you to join as staff`)).toBeVisible();
  await member.getByRole("button", { name: "Join", exact: true }).click();
  await expect(member).toHaveURL(/\/orders/);
  for (const name of ["Price tiers", "Settings", "Staff"]) await expect(nav(member).getByRole("link", { name })).toHaveCount(0);
  await nav(member).getByRole("link", { name: "Products", exact: true }).click();
  await expect(member.getByRole("heading", { name: "Products", level: 1 })).toBeVisible();
  await expect(member.getByRole("link", { name: "Price tiers" })).toHaveCount(0);
  await nav(member).getByRole("link", { name: "Orders" }).click();
  const row = member.getByRole("row", { name: /#1/ });
  await row.getByRole("button", { name: "Confirm" }).click();
  await expect(row.getByText("Confirmed")).toBeVisible();

  await owner.goto("/orders");
  await owner.getByRole("link", { name: "#1" }).click();
  await expect(owner.getByRole("heading", { name: "Order #1" })).toBeVisible();
  await expect(owner.getByRole("listitem").filter({ hasText: /^Confirmed / })).toHaveText(new RegExp(`by ${MEMBER_NAME}$`));

  await nav(owner).getByRole("link", { name: "Staff", exact: true }).click();
  const person = owner.getByRole("row", { name: new RegExp(MEMBER_NAME) });
  await expect(person.getByRole("cell", { name: ADDRESS })).toBeVisible();
  await expect(owner.getByText("No open invitations.")).toBeVisible();
});

test("the staff member is refused what only the owner may do, and the owner is not", async () => {
  const settings = { name: "Renamed", cutoff: "16:00", deliveryDays: [1, 2, 3, 4, 5, 6, 7] };
  const refused = await ownerApi(MEMBER, "/settings", { method: "PUT", body: settings, claims: VERIFIED });
  expect(refused.status).toBe(403);
  expect(refused.body.detail).toBe("Only the owner can do this");
  expect((await ownerApi(MEMBER, "/staff", { claims: VERIFIED })).status).toBe(403);
  expect((await ownerApi(OWNER, "/settings")).body.name).toBe(BUSINESS);
  expect((await ownerApi(MEMBER, "/orders", { claims: VERIFIED })).status).toBe(200);
  // A staff member's own token cannot claim anything more: they already belong to a business.
  expect((await ownerApi(MEMBER, "/invitations/1/accept", { method: "POST", claims: VERIFIED })).status).toBe(409);
});

// Plan PI19, E-R1: whoever hears that a reseller wants no texts can stop them, and nothing else of texts is theirs.
test("the staff member stops a reseller's texts, and is refused the account, the list and turning texts on", async () => {
  const [{ id }] = (await ownerApi(OWNER, "/resellers")).body.items as { id: number }[];
  expect((await ownerApi(OWNER, `/resellers/${id}/sms/start`, { method: "POST" })).body.sms).toBe(true);
  await nav(member).getByRole("link", { name: "Resellers", exact: true }).click();
  const row = member.getByRole("row", { name: /Aling Rosa/ });
  await expect(row.getByText("Texts on", { exact: true })).toBeVisible();
  await row.getByRole("button", { name: "Stop texts" }).click();
  await expect(row.getByText("Texts on", { exact: true })).toHaveCount(0);
  await expect(row.getByRole("button", { name: /texts/ })).toHaveCount(0);

  const apiKey = randomUUID().replaceAll("-", "");
  for (const [method, path, body] of [
    ["GET", "/settings/sms"],
    ["PUT", "/settings/sms", { apiKey }],
    ["DELETE", "/settings/sms"],
    ["GET", "/sms-messages"],
    ["POST", `/resellers/${id}/sms/start`],
  ] as const) {
    expect((await ownerApi(MEMBER, path, { method, body, claims: VERIFIED })).status, `${method} ${path}`).toBe(403);
  }
  const [reseller] = (await ownerApi(OWNER, "/resellers")).body.items as { sms: boolean }[];
  expect(reseller.sms).toBe(false);
});

test("the owner invites the same address again after they joined", async () => {
  await owner.reload();
  await owner.getByLabel("Email address").fill(ADDRESS);
  await owner.getByRole("button", { name: "Invite", exact: true }).click();
  await expect(owner.getByText(`sign in with Google as ${ADDRESS}. The invitation lasts 7 days.`)).toBeVisible();
  await expect(owner.getByRole("row", { name: new RegExp(`${ADDRESS}.*Expires`) })).toBeVisible();
  // The member is already on the team, so this is the invitation a removed person could claim.
  expect((await ownerApi(OWNER, "/staff")).body.invitations).toHaveLength(1);
});

test("the owner removes them: their next call is 404 and their tab lands on set-up", async () => {
  const [stale] = (await ownerApi(OWNER, "/staff")).body.invitations as { id: number }[];
  await nav(owner).getByRole("link", { name: "Staff", exact: true }).click();
  await owner.getByRole("row", { name: new RegExp(MEMBER_NAME) }).getByRole("button", { name: "Remove" }).click();
  const dialog = owner.getByRole("dialog", { name: `Remove ${MEMBER_NAME}?` });
  await expect(dialog.getByText("Their access ends now. Links they saw still work until you reissue them. Cancel any invitation still open for them.")).toBeVisible();
  await dialog.getByRole("button", { name: "Remove" }).click();
  await expect(owner.getByText("No staff yet.")).toBeVisible();

  const after = await ownerApi(MEMBER, "/orders", { claims: VERIFIED });
  expect(after.status).toBe(404);
  expect((await ownerApi(MEMBER, "/me", { claims: VERIFIED })).body.tenant).toBeNull();
  await member.goto("/orders");
  await expect(member).toHaveURL(/\/setup$/);
  await expect(member.getByRole("heading", { name: "Set up your business" })).toBeVisible();
  // The invitation sent after they joined went with them: nothing to claim, so they cannot rejoin.
  expect((await ownerApi(OWNER, "/staff")).body.invitations).toEqual([]);
  expect((await ownerApi(MEMBER, "/invitations", { claims: VERIFIED })).body).toEqual([]);
  const rejoin = await ownerApi(MEMBER, `/invitations/${stale.id}/accept`, { method: "POST", claims: VERIFIED });
  expect(rejoin.status).toBe(404);
  expect((await ownerApi(MEMBER, "/me", { claims: VERIFIED })).body.tenant).toBeNull();
  await expect(member.getByText("invited you to join as staff")).toHaveCount(0);
  // The owner's screen shows it gone without a reload.
  await expect(owner.getByText("No open invitations.")).toBeVisible();
  // The removal cost the order nothing: the owner's history still names who confirmed it.
  await owner.goto("/orders");
  await owner.getByRole("link", { name: "#1" }).click();
  await expect(owner.getByRole("listitem").filter({ hasText: /^Confirmed / })).toHaveText(new RegExp(`by ${MEMBER_NAME}$`));
});

test("an address that was never invited cannot claim anything, and nothing says why", async () => {
  const stranger = await mintIdToken("staff-story-stranger", { email: "never.invited@gmail.com", email_verified: true });
  const response = await fetch(`${API_URL}/invitations`, { headers: { authorization: `Bearer ${stranger}` } });
  expect(response.status).toBe(200);
  expect(await response.json()).toEqual([]);
});
