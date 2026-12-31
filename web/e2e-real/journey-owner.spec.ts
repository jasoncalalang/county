// The owner's whole journey on one tenant, from the sign-in screen to a delivered and paid order and
// a delivery report, and out again. Each step is named and leaves a picture of its screen in
// web/journey-screens/owner/. The feature specs prove the details; this one proves the screens
// hand state to each other: a renamed business on the reseller's page, a switched-off product
// missing from it, a cancelled order missing from the production run.
import { expect, test, type Page } from "@playwright/test";
import { API_URL } from "./env";
import { addProduct, addResellerDialog, createBusiness, createBusinessApi, ownerApi, readLink, signedIn, type TokenClaims } from "./support";
import { createJourney, orderLinkText } from "./journey";

test.describe.configure({ mode: "serial" });

const OWNER = "journey-owner";
const OTHER_OWNER = "journey-other-owner";
const STAFF = "journey-staff";
const STAFF_NAME = "Ramon Cruz";
const STAFF_ADDRESS = "journey.staff@gmail.com";
const STAFF_CLAIMS: TokenClaims = { name: STAFF_NAME, email: STAFF_ADDRESS, email_verified: true };
const journey = createJourney("owner");

let owner: Page;
let link = "";
let orderUrl = "";
let quoteUrl = "";

const nav = (page: Page) => page.getByRole("navigation", { name: "Dashboard" });
const chip = (page: Page, name: RegExp) =>
  page.getByRole("group", { name: "Filter by status" }).getByRole("button", { name });
const paymentForm = (page: Page) => page.getByRole("dialog", { name: "Record payment for order #1" });

test("J1.1 signs in and sets up", async ({ browser }) => {
  const visitor = await (await browser.newContext({ viewport: { width: 1280, height: 900 } })).newPage();
  await journey.step("Signed out, the dashboard asks for sign-in", visitor, async () => {
    await visitor.goto("/orders");
    await expect(visitor).toHaveURL(/\/$/);
    await expect(visitor.getByRole("button", { name: "Continue with Google" })).toBeVisible();
  });
  await visitor.context().close();

  owner = await signedIn(browser, OWNER);
  await journey.step("Signed in with no business, the first screen is set-up", owner, async () => {
    await owner.goto("/");
    await expect(owner).toHaveURL(/\/setup$/);
    await expect(owner.getByRole("heading", { name: "Set up your business" })).toBeVisible();
  });

  await journey.step("Business created, no orders yet", owner, async () => {
    await owner.goto("/");
    await createBusiness(owner, "Nena's Longganisa");
    await expect(owner.getByRole("heading", { name: "No orders yet" })).toBeVisible();
  });
});

test("J1.2 builds the price list", async () => {
  await journey.step("Products start empty", owner, async () => {
    await nav(owner).getByRole("link", { name: "Products" }).click();
    await expect(owner.getByRole("heading", { name: "No products yet" })).toBeVisible();
  });

  await journey.step("The add product dialog filled in", owner, async () => {
    await owner.getByRole("button", { name: "Add product" }).first().click();
    const dialog = owner.getByRole("dialog", { name: "Add product" });
    await dialog.getByLabel("Name").fill("Longganisa Hamonado");
    await dialog.getByLabel("Unit").selectOption("pack");
    await dialog.getByLabel("Price").fill("120");
  });

  await journey.step("Four products on the price list", owner, async () => {
    await owner.getByRole("dialog", { name: "Add product" }).getByRole("button", { name: "Add", exact: true }).click();
    await expect(owner.getByRole("cell", { name: "Longganisa Hamonado" })).toBeVisible();
    await addProduct(owner, "Longganisa Recado", "pack", "110");
    await addProduct(owner, "Tocino", "kg", "320");
    await addProduct(owner, "Chicharon", "pack", "85");
  });

  await journey.step("Tocino's price edited in its row", owner, async () => {
    const row = owner.getByRole("row", { name: /Tocino/ });
    await row.getByRole("button", { name: "₱320.00" }).click();
    await row.getByLabel("Price of Tocino").fill("340");
    await row.getByLabel("Price of Tocino").press("Enter");
    await expect(row.getByRole("button", { name: "₱340.00" })).toBeVisible();
  });

  await journey.step("Longganisa Recado renamed in its row", owner, async () => {
    const row = owner.getByRole("row", { name: /Longganisa Recado/ });
    await row.getByRole("button", { name: "Longganisa Recado", exact: true }).click();
    await row.getByLabel("Name of Longganisa Recado").fill("Longganisa Recado Spicy");
    await row.getByLabel("Name of Longganisa Recado").press("Enter");
    await expect(owner.getByRole("cell", { name: "Longganisa Recado Spicy" })).toBeVisible();
  });

  await journey.step("Chicharon switched off", owner, async () => {
    const row = owner.getByRole("row", { name: /Chicharon/ });
    await row.getByRole("switch").click();
    await expect(row.getByText("Inactive")).toBeVisible();
  });
});

test("J1.3 invites a reseller", async () => {
  await journey.step("Resellers start empty", owner, async () => {
    await nav(owner).getByRole("link", { name: "Resellers" }).click();
    await expect(owner.getByRole("heading", { name: "No resellers yet" })).toBeVisible();
  });

  let reveal!: Awaited<ReturnType<typeof addResellerDialog>>;
  await journey.step("The link to send to Aling Rosa, order link masked", owner, async () => {
    reveal = await addResellerDialog(owner, "Aling Rosa", "0917 123 4567");
    await expect(reveal.getByText("Anyone with the link can order as Aling Rosa.")).toBeVisible();
    // The mask must have a target on this screen, or the picture would show the link.
    await expect(orderLinkText(owner)).toBeVisible();
    link = await readLink(reveal);
    expect(link).toMatch(/\/order\/[A-Za-z0-9_-]{22}$/);
  });

  await journey.step("Aling Rosa invited, with a link expiry", owner, async () => {
    await reveal.getByRole("button", { name: "Done" }).click();
    const row = owner.getByRole("row", { name: /Aling Rosa/ });
    await expect(row.getByText("Invited")).toBeVisible();
    await expect(row.getByText(/^Link expires \d{1,2} \w{3} \d{4}$/)).toBeVisible();
  });
});

test("J1.4 renames the business", async () => {
  await journey.step("Settings show when an order placed now is delivered", owner, async () => {
    await nav(owner).getByRole("link", { name: "Settings" }).click();
    // By role: the router keeps the set-up page, out of sight, with a field of the same name.
    await expect(owner.getByRole("textbox", { name: "Business name" })).toHaveValue("Nena's Longganisa");
    await expect(owner.getByText(/^An order placed now would be delivered on \w{3}, \d{1,2} \w{3}\.$/)).toBeVisible();
  });

  await journey.step("Business renamed and saved", owner, async () => {
    await owner.getByRole("textbox", { name: "Business name" }).fill("Nena's Longganisa House");
    // Settings also has a Save hours button.
    await owner.getByRole("button", { name: "Save", exact: true }).click();
    await expect(owner.getByText("Saved", { exact: true })).toBeVisible();
    await expect(owner.getByRole("banner").getByText("Nena's Longganisa House")).toBeVisible();
  });
});

test("J1.5 the reseller orders twice", async ({ browser }) => {
  const context = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const reseller = await context.newPage();

  await journey.step("The reseller opens her link on a phone", reseller, async () => {
    await reseller.goto(link);
    await expect(reseller.getByRole("heading", { name: "Nena's Longganisa House" })).toBeVisible();
    await expect(reseller.getByText("Ordering as Aling Rosa")).toBeVisible();
    await expect(reseller.getByRole("spinbutton")).toHaveCount(3);
    await expect(reseller.getByText("Longganisa Recado Spicy")).toBeVisible();
    await expect(reseller.getByText("Tocino")).toBeVisible();
    await expect(reseller.getByText("Chicharon")).toHaveCount(0);
  });

  await journey.step("Order 10 Hamonado and 2 Tocino, with the total", reseller, async () => {
    await reseller.getByLabel("Quantity of Longganisa Hamonado").fill("10");
    await reseller.getByLabel("Quantity of Tocino").fill("2");
    await expect(reseller.getByText("Total ₱1,880.00")).toBeVisible();
  });

  await journey.step("Order 1 placed", reseller, async () => {
    await reseller.getByRole("button", { name: "Place order" }).click();
    await expect(reseller.getByRole("heading", { name: "Order #1 placed" })).toBeVisible();
    await expect(reseller.getByRole("cell", { name: "₱1,880.00" }).last()).toBeVisible();
  });

  await journey.step("Order 2 placed: 5 Recado Spicy", reseller, async () => {
    await reseller.goto(link);
    await reseller.getByLabel("Quantity of Longganisa Recado Spicy").fill("5");
    await reseller.getByRole("button", { name: "Place order" }).click();
    await expect(reseller.getByRole("heading", { name: "Order #2 placed" })).toBeVisible();
    await expect(reseller.getByRole("cell", { name: "₱550.00" }).last()).toBeVisible();
  });
  await context.close();
});

test("J1.6 checks what to make", async () => {
  await journey.step("Two orders wait to be confirmed", owner, async () => {
    // The owner opens the app again: the count in the app bar is only polled every 30 seconds.
    await owner.goto("/orders");
    await expect(nav(owner).getByRole("link", { name: "Orders, 2 to confirm" })).toBeVisible();
    await expect(owner.getByRole("row", { name: /#1 / })).toHaveCount(1);
    await expect(owner.getByRole("row", { name: /#2 / })).toHaveCount(1);
  });

  await journey.step("Filtered to the placed orders", owner, async () => {
    await chip(owner, /^Placed/).click();
    await expect(chip(owner, /^Placed/)).toHaveAttribute("aria-pressed", "true");
    await expect(owner).toHaveURL(/status=placed/);
  });

  await journey.step("The production run has nothing to make yet", owner, async () => {
    await nav(owner).getByRole("link", { name: "Production run" }).click();
    await expect(owner.getByRole("heading", { name: /^Nothing to make/ })).toBeVisible();
    await expect(owner.getByText("2 orders are not yet confirmed and are not included.")).toBeVisible();
  });

  await journey.step("The notice leads to the placed orders", owner, async () => {
    await owner.getByRole("link", { name: "2 orders are not yet confirmed and are not included." }).click();
    await expect(owner).toHaveURL(/\/orders\?.*status=placed/);
    await expect(chip(owner, /^Placed/)).toHaveAttribute("aria-pressed", "true");
    await expect(owner.getByRole("row", { name: /#1 / })).toBeVisible();
  });

  await journey.step("Order 1 confirmed", owner, async () => {
    await owner.getByRole("row", { name: /#1 / }).getByRole("button", { name: "Confirm" }).click();
    await expect(chip(owner, /^Confirmed/)).toHaveText("Confirmed 1");
    await expect(owner.getByRole("row", { name: /#1 / })).toHaveCount(0);
    await expect(nav(owner).getByRole("link", { name: "Orders, 1 to confirm" })).toBeVisible();
  });

  await journey.step("The production run lists what to make", owner, async () => {
    await nav(owner).getByRole("link", { name: "Production run" }).click();
    await expect(owner.getByRole("row", { name: /Longganisa Hamonado pack 10 1/ })).toBeVisible();
    await expect(owner.getByRole("row", { name: /Tocino kg 2 1/ })).toBeVisible();
    await expect(owner.getByText("1 order is not yet confirmed and is not included.")).toBeVisible();
    await expect(owner.getByText("1 confirmed order · ₱1,880.00")).toBeVisible();
  });
});

test("J1.7 cancels one order and delivers the other", async () => {
  const row = (n: number) => owner.getByRole("row", { name: new RegExp(`#${n} `) });
  const cancelDialog = () => owner.getByRole("dialog", { name: "Cancel order #2?" });

  await journey.step("The cancel question for order 2", owner, async () => {
    await nav(owner).getByRole("link", { name: "Orders" }).click();
    await row(2).getByRole("button", { name: "Cancel" }).click();
    await expect(cancelDialog()).toBeVisible();
  });

  await journey.step("Keep leaves order 2 placed", owner, async () => {
    await cancelDialog().getByRole("button", { name: "Keep" }).click();
    await expect(cancelDialog()).toBeHidden();
    await expect(row(2).getByText("Placed")).toBeVisible();
  });

  await journey.step("Order 2 cancelled", owner, async () => {
    await row(2).getByRole("button", { name: "Cancel" }).click();
    await cancelDialog().getByRole("button", { name: "Cancel order" }).click();
    await expect(row(2).getByText("Cancelled")).toBeVisible();
  });

  await journey.step("The production run no longer mentions order 2", owner, async () => {
    await nav(owner).getByRole("link", { name: "Production run" }).click();
    await expect(owner.getByRole("row", { name: /Longganisa Hamonado pack 10 1/ })).toBeVisible();
    await expect(owner.getByText("not yet confirmed")).toHaveCount(0);
  });

  await journey.step("Deliver order 1", owner, async () => {
    await nav(owner).getByRole("link", { name: "Orders" }).click();
    await row(1).getByRole("button", { name: "Deliver" }).click();
    await expect(owner.getByRole("dialog", { name: "Deliver order #1?" })).toBeVisible();
  });

  await journey.step("Order 1 delivered, and the form of its payment", owner, async () => {
    await owner.getByRole("dialog", { name: "Deliver order #1?" }).getByRole("button", { name: "Deliver and record payment" }).click();
    await expect(paymentForm(owner).getByLabel("Amount")).toHaveValue("1880.00");
    await paymentForm(owner).getByLabel("Paid by").selectOption("Cash");
  });

  await journey.step("Order 1 paid", owner, async () => {
    await paymentForm(owner).getByRole("button", { name: "Record payment" }).click();
    await expect(row(1).getByText("Paid", { exact: true })).toBeVisible();
  });

  await journey.step("Order 1 in full", owner, async () => {
    await owner.getByRole("link", { name: "#1" }).first().click();
    await expect(owner.getByRole("heading", { name: "Order #1" })).toBeVisible();
    orderUrl = owner.url();
    expect(orderUrl).toMatch(/\/orders\/\d+$/);
    await expect(owner.getByRole("complementary").locator("strong", { hasText: "Aling Rosa" })).toBeVisible();
    await expect(owner.getByRole("cell", { name: "Longganisa Hamonado" })).toBeVisible();
    await expect(owner.getByRole("cell", { name: "Tocino" })).toBeVisible();
    await expect(owner.getByRole("row", { name: "Total ₱1,880.00" })).toBeVisible();
    await expect(owner.getByRole("blockquote")).toHaveCount(0);
  });
});

test("J1.8 offers quotes", async () => {
  const dialogOf = (name: string) => owner.getByRole("dialog", { name });

  await journey.step("Quotes start empty", owner, async () => {
    await nav(owner).getByRole("link", { name: "Quotes" }).click();
    await expect(owner.getByRole("heading", { name: "No quotes yet" })).toBeVisible();
  });

  await journey.step("The new quote form for Aling Rosa", owner, async () => {
    await owner.getByRole("link", { name: "New quote" }).first().click();
    await owner.getByLabel("Reseller", { exact: true }).selectOption({ label: "Aling Rosa" });
    await owner.getByLabel("Quantity of Tocino").fill("1");
  });

  await journey.step("Quote Q1 saved as a draft at the new price", owner, async () => {
    await owner.getByRole("button", { name: "Save draft" }).click();
    await expect(owner.getByRole("heading", { name: "Quote #Q1" })).toBeVisible();
    await expect(owner.getByText("Draft", { exact: true })).toBeVisible();
    await expect(owner.getByRole("row", { name: "Tocino 1 kg ₱340.00 ₱340.00" })).toBeVisible();
    await expect(owner.getByRole("row", { name: "Total ₱340.00" })).toBeVisible();
    quoteUrl = owner.url();
    expect(quoteUrl).toMatch(/\/quotes\/\d+$/);
  });

  await journey.step("Quote Q1 sent, its link masked", owner, async () => {
    await owner.getByRole("button", { name: "Send" }).click();
    await expect(dialogOf("Send quote #Q1 to Aling Rosa")).toBeVisible();
    await expect(orderLinkText(owner)).toBeVisible();
  });

  await journey.step("Quote Q1 is sent", owner, async () => {
    await dialogOf("Send quote #Q1 to Aling Rosa").getByRole("button", { name: "Done" }).click();
    await expect(owner.getByText("Sent", { exact: true })).toBeVisible();
  });

  await journey.step("The cancel quote question for Q2", owner, async () => {
    await owner.goto("/quotes/new");
    await owner.getByLabel("Reseller", { exact: true }).selectOption({ label: "Aling Rosa" });
    await owner.getByLabel("Quantity of Tocino").fill("1");
    await owner.getByRole("button", { name: "Save draft" }).click();
    await expect(owner.getByRole("heading", { name: "Quote #Q2" })).toBeVisible();
    await owner.getByRole("button", { name: "Cancel quote" }).click();
    await expect(dialogOf("Cancel quote #Q2?")).toBeVisible();
  });

  await journey.step("Quote Q2 cancelled", owner, async () => {
    await dialogOf("Cancel quote #Q2?").getByRole("button", { name: "Cancel quote" }).click();
    await expect(owner.getByText("Cancelled", { exact: true })).toBeVisible();
  });

  await journey.step("Only Q1 under Sent", owner, async () => {
    await nav(owner).getByRole("link", { name: "Quotes" }).click();
    await chip(owner, /^Sent/).click();
    await expect(chip(owner, /^Sent/)).toHaveAttribute("aria-pressed", "true");
    await expect(owner.getByRole("row", { name: /#Q1/ })).toBeVisible();
    await expect(owner.getByRole("row", { name: /#Q2/ })).toHaveCount(0);
  });

  await journey.step("Only Q2 under Cancelled", owner, async () => {
    await chip(owner, /^Cancelled/).click();
    await expect(chip(owner, /^Cancelled/)).toHaveAttribute("aria-pressed", "true");
    await expect(owner.getByRole("row", { name: /#Q2/ })).toBeVisible();
    await expect(owner.getByRole("row", { name: /#Q1/ })).toHaveCount(0);
  });
});

test("J1.9 files a delivery report", async () => {
  await journey.step("No open delivery reports", owner, async () => {
    await nav(owner).getByRole("link", { name: "Delivery reports" }).click();
    await expect(owner.getByRole("heading", { name: "No open reports" })).toBeVisible();
  });

  await journey.step("Report 9 of 10 Hamonado received", owner, async () => {
    await owner.goto(orderUrl);
    await owner.getByRole("button", { name: "Report a short delivery" }).click();
    const dialog = owner.getByRole("dialog", { name: "Report a short delivery" });
    await dialog.getByLabel("Received quantity of Longganisa Hamonado").fill("9");
  });

  await journey.step("The report is filed on order 1", owner, async () => {
    await owner.getByRole("dialog", { name: "Report a short delivery" }).getByRole("button", { name: "File report" }).click();
    const report = owner.getByRole("region", { name: "Delivery report" });
    await expect(report.getByText("Open", { exact: true })).toBeVisible();
    await expect(report.getByRole("cell", { name: "9 of 10 pack" })).toBeVisible();
  });

  await journey.step("The report is listed under Delivery reports", owner, async () => {
    await nav(owner).getByRole("link", { name: "Delivery reports" }).click();
    const row = owner.getByRole("row", { name: /#1/ });
    await expect(row.getByText("Aling Rosa")).toBeVisible();
    await expect(row.getByText("₱120.00 short")).toBeVisible();
  });
});

test("J1.10 gives a reseller her own prices", async () => {
  await journey.step("Price tiers start empty", owner, async () => {
    await nav(owner).getByRole("link", { name: "Products", exact: true }).click();
    await owner.getByRole("link", { name: "Price tiers", exact: true }).click();
    await expect(owner.getByRole("heading", { name: "No price tiers yet" })).toBeVisible();
  });

  await journey.step("The tier editor with Tocino priced for Suki", owner, async () => {
    await owner.getByRole("button", { name: "Add price tier" }).first().click();
    const dialog = owner.getByRole("dialog", { name: "Add price tier" });
    await dialog.getByLabel("Name").fill("Suki");
    await dialog.getByRole("button", { name: "Add", exact: true }).click();
    const table = owner.getByRole("table");
    await table.getByRole("row", { name: /Suki/ }).getByRole("link", { name: "Prices" }).click();
    await expect(owner.getByRole("heading", { name: "Suki", level: 1 })).toBeVisible();
    await table.getByRole("row", { name: /Tocino/ }).getByRole("button", { name: "Base price" }).click();
    await table.getByLabel("Tier price of Tocino").fill("300");
    await table.getByRole("button", { name: "Save" }).click();
    await expect(table.getByRole("button", { name: "₱300.00" })).toBeVisible();
    await expect(table.getByRole("row", { name: /Tocino/ }).getByRole("cell", { name: "₱340.00" })).toBeVisible();
  });

  await journey.step("Aling Rosa is on Suki", owner, async () => {
    await nav(owner).getByRole("link", { name: "Resellers" }).click();
    const row = owner.getByRole("row", { name: /Aling Rosa/ });
    await expect(row.getByRole("cell", { name: "Base prices" })).toBeVisible();
    await expect(row.getByText(/^\w{3}, \d{1,2} \w{3}$/)).toBeVisible();
    await row.getByRole("button", { name: "Price tier", exact: true }).click();
    const dialog = owner.getByRole("dialog", { name: "Price tier for Aling Rosa" });
    await dialog.getByLabel("Price tier", { exact: true }).selectOption({ label: "Suki" });
    await dialog.getByRole("button", { name: "Save" }).click();
    await expect(row.getByRole("cell", { name: "Suki" })).toBeVisible();
    // The API's answer to the assignment carries no last order; the row must keep the one it had.
    await expect(row.getByText("No orders yet")).toHaveCount(0);
    await expect(row.getByText(/^\w{3}, \d{1,2} \w{3}$/)).toBeVisible();
  });
});

test("J1.11 invites a staff member, who joins and is removed", async ({ browser }) => {
  await journey.step("Staff starts with nobody", owner, async () => {
    await nav(owner).getByRole("link", { name: "Staff", exact: true }).click();
    await expect(owner.getByRole("heading", { name: "Staff", level: 1 })).toBeVisible();
    await expect(owner.getByText("No staff yet.")).toBeVisible();
    await expect(owner.getByText("No open invitations.")).toBeVisible();
  });

  await journey.step("An address invited, with the line to send", owner, async () => {
    await owner.getByLabel("Email address").fill(STAFF_ADDRESS);
    await owner.getByRole("button", { name: "Invite", exact: true }).click();
    await expect(owner.getByText(`sign in with Google as ${STAFF_ADDRESS}. The invitation lasts 7 days.`)).toBeVisible();
    await expect(owner.getByRole("row", { name: STAFF_ADDRESS })).toBeVisible();
  });

  const staff = await signedIn(browser, STAFF, 1280, STAFF_CLAIMS);
  await journey.step("The invited person's set-up screen offers the invitation", staff, async () => {
    await staff.goto("/");
    await expect(staff).toHaveURL(/\/setup$/);
    await expect(staff.getByText(`Signed in as ${STAFF_ADDRESS}`)).toBeVisible();
    await expect(staff.getByText("Nena's Longganisa House invited you to join as staff")).toBeVisible();
  });

  await journey.step("Joined: Orders, with no Price tiers, Settings or Staff", staff, async () => {
    await staff.getByRole("button", { name: "Join", exact: true }).click();
    await expect(staff).toHaveURL(/\/orders/);
    for (const name of ["Price tiers", "Settings", "Staff"]) await expect(nav(staff).getByRole("link", { name })).toHaveCount(0);
    await nav(staff).getByRole("link", { name: "Products", exact: true }).click();
    await expect(staff.getByRole("heading", { name: "Products", level: 1 })).toBeVisible();
    await expect(staff.getByRole("link", { name: "Price tiers" })).toHaveCount(0);
    await nav(staff).getByRole("link", { name: "Orders" }).click();
    await expect(staff).toHaveURL(/\/orders/);
  });

  await journey.step("The owner's Staff screen lists the member", owner, async () => {
    await owner.reload();
    await expect(owner.getByRole("row", { name: new RegExp(STAFF_NAME) })).toBeVisible();
    await expect(owner.getByText("No open invitations.")).toBeVisible();
  });

  await journey.step("Removing asks first, and says what the member keeps", owner, async () => {
    await owner.getByRole("row", { name: new RegExp(STAFF_NAME) }).getByRole("button", { name: "Remove" }).click();
    await expect(owner.getByRole("dialog", { name: `Remove ${STAFF_NAME}?` }).getByText("Links they saw still work until you reissue them.")).toBeVisible();
  });

  await journey.step("Removed: nobody on the Staff screen, and the member is back at set-up", owner, async () => {
    await owner.getByRole("dialog", { name: `Remove ${STAFF_NAME}?` }).getByRole("button", { name: "Remove" }).click();
    await expect(owner.getByText("No staff yet.")).toBeVisible();
    await staff.goto("/orders");
    await expect(staff).toHaveURL(/\/setup$/);
    expect((await ownerApi(STAFF, "/orders", { claims: STAFF_CLAIMS })).status).toBe(404);
  });
  await staff.context().close();
});

test("J1.12 reads who changed what in the audit log", async () => {
  await journey.step("The audit log, newest first, names who made each change", owner, async () => {
    await nav(owner).getByRole("link", { name: "Audit log" }).click();
    await expect(owner.getByRole("heading", { name: "Audit log", level: 1 })).toBeVisible();
    const rows = owner.getByRole("table").locator("tbody tr");
    await expect(rows.first()).toContainText(`Removed staff member ${STAFF_NAME}`);
    await expect(owner.getByRole("row", { name: /Joined as staff/ })).toContainText(STAFF_NAME);
  });

  await journey.step("Under Products and prices, Tocino's Suki price", owner, async () => {
    await owner.getByRole("group", { name: "Filter by area" }).getByRole("button", { name: "Products and prices" }).click();
    await expect(owner).toHaveURL(/\/audit-log\?area=catalog$/);
    const set = owner.getByRole("row", { name: /Set the kg price of product Tocino for price tier Suki/ });
    await expect(set).toContainText("Price: none → ₱300.00");
    await expect(owner.getByRole("row", { name: /Joined as staff/ })).toHaveCount(0);
  });
});

test("J1.13 keeps a delivery calendar", async () => {
  await journey.step("The delivery calendar on Settings", owner, async () => {
    await nav(owner).getByRole("link", { name: "Settings" }).click();
    await expect(owner.getByRole("region", { name: "Delivery calendar" })).toBeVisible();
  });

  const calendar = owner.getByRole("region", { name: "Delivery calendar" });
  await journey.step("Saturday's cut-off moved to noon", owner, async () => {
    await calendar.getByRole("group", { name: "Cut-off by day" }).getByLabel("Sat").fill("12:00");
    await calendar.getByRole("button", { name: "Save cut-offs" }).click();
    await expect(calendar.getByRole("status").filter({ hasText: "Saved" })).toBeVisible();
  });

  await journey.step("The reseller's next delivery day closed, with a note", owner, async () => {
    const catalog = await fetch(`${API_URL}/order/${link.split("/order/")[1]}`);
    const { deliveryDate } = (await catalog.json()) as { deliveryDate: string };
    await calendar.getByLabel("Date").fill(deliveryDate);
    await calendar.getByLabel("Note (optional)").fill("Supplier strike");
    await calendar.getByRole("button", { name: "Add day" }).click();
    await expect(calendar.getByRole("listitem").filter({ hasText: "Supplier strike" })).toBeVisible();
  });

  await journey.step("Aling Rosa delivered on Tue and Fri only", owner, async () => {
    await nav(owner).getByRole("link", { name: "Resellers" }).click();
    const row = owner.getByRole("row", { name: /Aling Rosa/ });
    await row.getByRole("button", { name: "Delivery days" }).click();
    const dialog = owner.getByRole("dialog", { name: "Delivery days for Aling Rosa" });
    for (const day of ["Tue", "Fri"]) await dialog.getByRole("group", { name: "Delivery days" }).getByLabel(day).check();
    await dialog.getByRole("button", { name: "Save" }).click();
    await expect(row.getByText("Delivered Tue and Fri")).toBeVisible();
    await expect(row.getByText(/^\w{3}, \d{1,2} \w{3}$/)).toBeVisible();
  });
});

test("J1.14 downloads the files and prints a statement", async () => {
  const orderId = orderUrl.split("/").pop()!;
  const { deliveryDate } = (await ownerApi(OWNER, `/orders/${orderId}`)).body as { deliveryDate: string };

  await journey.step("Reports, with the line on names and numbers", owner, async () => {
    await nav(owner).getByRole("link", { name: "Reports", exact: true }).click();
    await expect(owner.getByText("These files hold your resellers' names and mobile numbers. Keep them safe.")).toBeVisible();
  });

  await journey.step("Sales by reseller saved for order 1's delivery date", owner, async () => {
    await owner.getByLabel("From").fill(deliveryDate);
    await owner.getByLabel("To", { exact: true }).fill(deliveryDate);
    const saved = owner.waitForEvent("download");
    await owner.getByRole("button", { name: "Sales by reseller", exact: true }).click();
    expect((await saved).suggestedFilename()).toBe(`county-sales-by-reseller-${deliveryDate}-to-${deliveryDate}.csv`);
  });

  await journey.step("Aling Rosa's statement of account for the same day", owner, async () => {
    await nav(owner).getByRole("link", { name: "Resellers" }).click();
    await owner.getByRole("table").getByRole("row", { name: /Aling Rosa/ }).getByRole("link", { name: "Statement" }).click();
    // Reports stays in the page, hidden, with its own two dates.
    await owner.getByLabel("From").filter({ visible: true }).fill(deliveryDate);
    await owner.getByLabel("To", { exact: true }).filter({ visible: true }).fill(deliveryDate);
    await owner.getByRole("button", { name: "Show", exact: true }).click();
    const rows = owner.getByRole("main").getByRole("table").locator("tbody tr");
    await expect(rows).toHaveCount(1);
    await expect(rows.first()).toContainText("#1");
    await expect(rows.first()).toContainText("₱1,880.00");
    await expect(owner.getByText("THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX")).toBeVisible();
  });
});

test("J1.15 imports products and a reseller from files", async () => {
  const file = (text: string) => ({ name: "list.csv", mimeType: "text/csv", buffer: Buffer.from(text) });
  const products = owner.getByRole("region", { name: "Import products" });
  const resellers = owner.getByRole("region", { name: "Import resellers" });

  await journey.step("Import, opened from Products", owner, async () => {
    await nav(owner).getByRole("link", { name: "Products", exact: true }).click();
    await owner.getByRole("link", { name: "Import", exact: true }).filter({ visible: true }).click();
    await expect(owner.getByRole("heading", { name: "Import", exact: true, level: 1 })).toBeVisible();
    await expect(products.getByRole("button", { name: "Import", exact: true })).toBeDisabled();
  });

  await journey.step("A file with a wrong price names its line", owner, async () => {
    await expect(products.getByLabel("Choose a CSV file")).toBeEnabled();
    await products.getByLabel("Choose a CSV file").setInputFiles(file("name,unit,price\r\nEmbutido,pack,150\r\nSkinless,pack,free\r\n"));
    await expect(products.getByText("Line 3, Price")).toBeVisible();
    await expect(products.getByRole("button", { name: "Import", exact: true })).toBeDisabled();
  });

  await journey.step("The corrected file is imported, and a reseller from another", owner, async () => {
    await products.getByLabel("Choose a CSV file").setInputFiles(file("name,unit,price\r\nEmbutido,pack,150\r\nSkinless,pack,85\r\n"));
    await expect(products.getByText("2 rows", { exact: true })).toBeVisible();
    await products.getByRole("button", { name: "Import", exact: true }).click();
    await expect(products.getByText("Imported 2 products", { exact: true })).toBeVisible();
    await resellers.getByLabel("Choose a CSV file").setInputFiles(file("name,mobile\r\nMang Tomas,0919 123 4567\r\n"));
    await resellers.getByRole("button", { name: "Import", exact: true }).click();
    await expect(resellers.getByText("Imported 1 reseller", { exact: true })).toBeVisible();
  });

  await journey.step("The imported products are on Products", owner, async () => {
    await nav(owner).getByRole("link", { name: "Products", exact: true }).click();
    await expect(owner.getByRole("row", { name: /Embutido/ })).toContainText("₱150.00");
    await expect(owner.getByRole("row", { name: /Skinless/ })).toContainText("₱85.00");
  });
});

test("J1.16 signs out, and nobody else gets in", async ({ browser }) => {
  await journey.step("Signed out, back at the sign-in screen", owner, async () => {
    await owner.getByRole("button", { name: "Sign out" }).click();
    await expect(owner).toHaveURL(/\/$/);
    await expect(owner.getByRole("button", { name: "Continue with Google" })).toBeVisible();
  });

  await journey.step("After sign-out the dashboard and the API stay closed", owner, async () => {
    await owner.goto("/orders");
    await expect(owner).toHaveURL(/\/$/);
    await expect(owner.getByRole("button", { name: "Continue with Google" })).toBeVisible();
    expect((await fetch(`${API_URL}/orders`)).status).toBe(401);
  });

  const orderId = orderUrl.split("/").pop()!;
  const quoteId = quoteUrl.split("/").pop()!;
  expect((await ownerApi(OWNER, `/orders/${orderId}`)).status).toBe(200);
  expect((await ownerApi(OWNER, `/quotes/${quoteId}`)).status).toBe(200);
  await createBusinessApi(OTHER_OWNER, "Other Foods");

  const other = await signedIn(browser, OTHER_OWNER);
  await journey.step("Another owner's guess at order 1 finds nothing", other, async () => {
    await other.goto(orderUrl);
    await expect(other.getByRole("heading", { name: "Order not found" })).toBeVisible();
    expect((await ownerApi(OTHER_OWNER, `/orders/${orderId}`)).status).toBe(404);
    expect((await ownerApi(OTHER_OWNER, `/orders/${orderId}/confirm`, { method: "POST" })).status).toBe(404);
  });

  await journey.step("Another owner's guess at quote Q1 finds nothing", other, async () => {
    await other.goto(quoteUrl);
    await expect(other.getByRole("heading", { name: "Quote not found" })).toBeVisible();
    expect((await ownerApi(OTHER_OWNER, `/quotes/${quoteId}`)).status).toBe(404);
  });

  expect((await ownerApi(OWNER, `/orders/${orderId}`)).status).toBe(200);
  expect((await ownerApi(OWNER, `/quotes/${quoteId}`)).status).toBe(200);
  journey.expectScreens();
});
