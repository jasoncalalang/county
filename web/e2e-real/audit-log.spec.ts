// The audit log through the real stack (PI6, E4): the owner changes a price, blocks a reseller and
// saves the settings, a staff member reissues a link, and the owner's Audit log names each person
// and each change, newest first. The staff member's own read of the log is 403, and a second
// owner's log is empty.
import { expect, test } from "@playwright/test";
import { addProductApi, addResellerApi, createBusinessApi, ownerApi, signedIn, type TokenClaims } from "./support";

test.describe.configure({ mode: "serial" });

const OWNER = "audit-story-owner";
const MEMBER = "audit-story-member";
const OTHER = "audit-story-other";
const BUSINESS = "Audit Story Foods";
const ADDRESS = "audit.story@gmail.com";
const MEMBER_CLAIMS: TokenClaims = { name: "Luz Santos", email: ADDRESS, email_verified: true };

test("the owner's Audit log names who changed what, newest first", async ({ browser }) => {
  await createBusinessApi(OWNER, BUSINESS);
  const tocino = await addProductApi(OWNER, "Tocino", "kg", 320);
  const rosa = await addResellerApi(OWNER, "Aling Rosa", "0917 123 4567");
  const bert = await addResellerApi(OWNER, "Ka Bert", "0918 765 4321");

  // A staff member joins.
  expect((await ownerApi(OWNER, "/staff/invitations", { method: "POST", body: { email: ADDRESS } })).status).toBe(201);
  const [invitation] = (await ownerApi(MEMBER, "/invitations", { claims: MEMBER_CLAIMS })).body as { id: number }[];
  expect((await ownerApi(MEMBER, `/invitations/${invitation.id}/accept`, { method: "POST", claims: MEMBER_CLAIMS })).status).toBe(204);

  // The owner changes a price, blocks a reseller and moves the cut-off; the staff member reissues a link.
  const product = (await ownerApi(OWNER, "/products")).body.items.find((p: { id: number }) => p.id === tocino);
  // A save names the unit once: by its id, not by the name the view also gives.
  const repriced = { name: product.name, unitId: product.unitId, price: 300, active: product.active, minOrderQuantity: product.minOrderQuantity };
  expect((await ownerApi(OWNER, `/products/${tocino}`, { method: "PUT", body: repriced })).status).toBe(200);
  expect((await ownerApi(OWNER, `/resellers/${rosa.id}/block`, { method: "POST" })).status).toBe(200);
  const settings = { name: BUSINESS, cutoff: "15:00", deliveryDays: [1, 2, 3, 4, 5, 6, 7] };
  expect((await ownerApi(OWNER, "/settings", { method: "PUT", body: settings })).status).toBe(200);
  expect((await ownerApi(MEMBER, `/resellers/${bert.id}/reissue-link`, { method: "POST", claims: MEMBER_CLAIMS })).status).toBe(200);

  // Only the owner reads it.
  const refused = await ownerApi(MEMBER, "/audit-log", { claims: MEMBER_CLAIMS });
  expect(refused.status).toBe(403);
  expect(refused.body.detail).toBe("Only the owner can do this");

  const owner = await signedIn(browser, OWNER);
  await owner.goto("/orders");
  await owner.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Audit log" }).click();
  await expect(owner.getByRole("heading", { name: "Audit log", level: 1 })).toBeVisible();
  const rows = owner.getByRole("table").locator("tbody tr");
  const expected: [string, string, string?][] = [
    ["Luz Santos (staff)", "Reissued the order link of reseller Ka Bert"],
    ["E2E Owner (owner)", "Changed the business settings", "Cut-off time: 4:00 PM → 3:00 PM"],
    ["E2E Owner (owner)", "Blocked reseller Aling Rosa"],
    ["E2E Owner (owner)", "Changed product Tocino", "Price: ₱320.00 → ₱300.00"],
    ["Luz Santos (staff)", "Joined as staff"],
    ["E2E Owner (owner)", "Invited a staff member"],
    ["E2E Owner (owner)", "Added reseller Ka Bert"],
    ["E2E Owner (owner)", "Added reseller Aling Rosa"],
    ["E2E Owner (owner)", "Added product Tocino", "Price: none → ₱320.00"],
  ];
  const who = (row: number) => rows.nth(row).locator("td").nth(1);
  await expect(rows).toHaveCount(expected.length);
  for (const [i, [name, what, change]] of expected.entries()) {
    await expect(who(i)).toHaveText(name);
    await expect(rows.nth(i)).toContainText(what);
    if (change) await expect(rows.nth(i)).toContainText(change);
  }
  // A changed product price is the only line of its entry: nothing else of the product moved.
  await expect(rows.nth(3).locator("div")).toHaveText(["Price: ₱320.00 → ₱300.00"]);
  // The log names people; it shows no address, mobile number or link.
  const text = await owner.locator("main").innerText();
  for (const secret of [ADDRESS, "0917", "0918", "/order/"]) expect(text).not.toContain(secret);

  await owner.getByRole("group", { name: "Filter by area" }).getByRole("button", { name: "Staff", exact: true }).click();
  await expect(rows).toHaveCount(2);
  await expect(rows.nth(0)).toContainText("Joined as staff");
  await owner.context().close();

  // The staff member has no link and no page.
  const member = await signedIn(browser, MEMBER, 1280, MEMBER_CLAIMS);
  await member.goto("/orders");
  await expect(member.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Orders", exact: true })).toBeVisible();
  await expect(member.getByRole("navigation", { name: "Dashboard" }).getByRole("link", { name: "Audit log" })).toHaveCount(0);
  await member.goto("/audit-log");
  await expect(member.getByText("Only the owner can open this page")).toBeVisible();
  await member.context().close();

  // The staff member takes the owner's name in her Google account and signs in once: the name is
  // read when the log is, so every entry she made now carries it, but never the owner's role.
  const renamed = { ...MEMBER_CLAIMS, name: "E2E Owner" };
  expect((await ownerApi(MEMBER, "/me", { claims: renamed })).body.user.displayName).toBe("E2E Owner");
  const again = await signedIn(browser, OWNER);
  await again.goto("/audit-log");
  const after = again.getByRole("table").locator("tbody tr");
  await expect(after).toHaveCount(expected.length);
  await expect(after.nth(0).locator("td").nth(1)).toHaveText("E2E Owner (staff)");
  await expect(after.nth(1).locator("td").nth(1)).toHaveText("E2E Owner (owner)");
  await expect(after.nth(4).locator("td").nth(1)).toHaveText("E2E Owner (staff)");
  await again.context().close();
});

test("a second owner's Audit log is empty", async ({ browser }) => {
  await createBusinessApi(OTHER, "Other Audit Foods");
  expect((await ownerApi(OTHER, "/audit-log")).body).toEqual({ items: [], nextCursor: null });
  const other = await signedIn(browser, OTHER);
  await other.goto("/audit-log");
  await expect(other.getByText("No changes recorded yet.")).toBeVisible();
  await expect(other.getByRole("table")).toHaveCount(0);
  await other.context().close();
});
