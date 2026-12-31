import { execFileSync } from "node:child_process";
import { expect, type Browser, type Locator, type Page } from "@playwright/test";
import { encode } from "next-auth/jwt";
import { API_URL, AUTH_SECRET, DB, OIDC_URL, SCHEMA, WEB_URL } from "./env";

/**
 * What a token says of its holder beyond the subject. A token with no `email` carries a made-up
 * `@example.test` address, which no invitation can name. `email_verified` and `hd` are Google's
 * claims: an invitation can be claimed only by a verified address Google is authoritative for.
 */
export interface TokenClaims {
  name?: string;
  email?: string;
  email_verified?: boolean | string;
  hd?: string;
}

/** An ID token signed by the local issuer, which the real API verifies like one from Google. */
export async function mintIdToken(sub: string, claims: TokenClaims = {}): Promise<string> {
  const response = await fetch(`${OIDC_URL}/mint`, {
    method: "POST",
    body: JSON.stringify({ name: "E2E Owner", email: `${sub}@example.test`, ...claims, sub }),
  });
  return ((await response.json()) as { idToken: string }).idToken;
}

/**
 * A browser context signed in as the owner with this subject. Only the Google redirect is
 * replaced: the Auth.js cookie carries a token the local issuer signed, so the API's
 * verification and subject-to-tenant resolution run for real.
 */
export async function signedIn(browser: Browser, sub: string, width = 1280, claims: TokenClaims = {}): Promise<Page> {
  const salt = "authjs.session-token";
  const value = await encode({
    salt,
    secret: AUTH_SECRET,
    token: { sub, name: claims.name ?? "E2E Owner", idToken: await mintIdToken(sub, claims), expiresAt: Math.floor(Date.now() / 1000) + 3000 },
  });
  const context = await browser.newContext({ viewport: { width, height: 900 } });
  await context.addCookies([{ name: salt, value, url: WEB_URL, httpOnly: true, sameSite: "Lax" }]);
  return context.newPage();
}

/** A phone with JavaScript off: how the order page must work for any reseller. */
export async function resellerPage(browser: Browser): Promise<Page> {
  const context = await browser.newContext({ javaScriptEnabled: false, viewport: { width: 390, height: 844 } });
  return context.newPage();
}

/** Calls the owner API directly, for set-up a test is not about. */
export async function ownerApi(sub: string, path: string, init: { method?: string; body?: unknown; claims?: TokenClaims } = {}) {
  const response = await fetch(`${API_URL}${path}`, {
    method: init.method ?? "GET",
    headers: { authorization: `Bearer ${await mintIdToken(sub, init.claims)}`, "content-type": "application/json" },
    body: init.body === undefined ? undefined : JSON.stringify(init.body),
  });
  const text = await response.text();
  return { status: response.status, body: text ? JSON.parse(text) : undefined };
}

/** Creates a business through the API, delivering every day, for set-up a test is not about. */
export async function createBusinessApi(sub: string, name: string): Promise<void> {
  const created = await ownerApi(sub, "/tenants", {
    method: "POST",
    body: { name, cutoff: "16:00", deliveryDays: [1, 2, 3, 4, 5, 6, 7] },
  });
  expect(created.status).toBe(201);
}

/** The id of the branch a business started with: what every write of the stock names (plan PI15). */
export async function firstBranchApi(sub: string): Promise<number> {
  const branches = (await ownerApi(sub, "/branches")).body as { id: number; first: boolean }[];
  return branches.find(({ first }) => first)!.id;
}

/** Adds a product, by the name of one of the business's units, through the API and returns its id. */
export async function addProductApi(sub: string, name: string, unit: string, price: number): Promise<number> {
  const units = (await ownerApi(sub, "/units")).body as { id: number; name: string }[];
  const unitId = units.find((each) => each.name === unit)!.id;
  const created = await ownerApi(sub, "/products", { method: "POST", body: { name, unitId, price } });
  expect(created.status).toBe(201);
  return created.body.id;
}

/** The selling unit a product is counted in: what a line orders and where its price is. */
export async function baseSellingUnitApi(sub: string, productId: number): Promise<number> {
  const products = (await ownerApi(sub, "/products")).body.items as { id: number; sellingUnits: { id: number; contains: number }[] }[];
  return products.find((product) => product.id === productId)!.sellingUnits.find((unit) => unit.contains === 1)!.id;
}

/** Adds a reseller through the API and returns its id and order link. */
export async function addResellerApi(sub: string, name: string, mobile: string): Promise<{ id: number; orderLink: string }> {
  const created = await ownerApi(sub, "/resellers", { method: "POST", body: { name, mobile } });
  expect(created.status).toBe(201);
  return { id: created.body.id, orderLink: created.body.orderLink };
}

/** Walks the setup screen for a brand-new owner and lands on Orders. */
export async function createBusiness(page: Page, name: string) {
  await page.goto("/");
  await expect(page).toHaveURL(/\/setup$/);
  await page.getByLabel("Business name").fill(name);
  await page.getByRole("button", { name: "Create business" }).click();
  await expect(page).toHaveURL(/\/orders/);
}

export async function addProduct(page: Page, name: string, unit: string, price: string, minimum?: string) {
  await page.getByRole("button", { name: "Add product" }).first().click();
  const dialog = page.getByRole("dialog", { name: "Add product" });
  await dialog.getByLabel("Name").fill(name);
  await dialog.getByLabel("Unit").selectOption(unit);
  await dialog.getByLabel("Price").fill(price);
  if (minimum !== undefined) await dialog.getByLabel("Minimum per delivery date").fill(minimum);
  await dialog.getByRole("button", { name: "Add", exact: true }).click();
  await expect(page.getByRole("cell", { name })).toBeVisible();
}

/** The dialog that reveals a reseller's order link, after adding the reseller or reissuing the link. */
export function linkDialog(page: Page, name: string): Locator {
  return page.getByRole("dialog", { name: `Send this link to ${name}` });
}

/** The order link a reveal dialog shows. */
export async function readLink(dialog: Locator): Promise<string> {
  return (await dialog.locator("div", { hasText: "/order/" }).last().textContent())!.trim();
}

/** Adds a reseller through the dialog, at a branch once there are two, and returns the dialog that reveals the link, still open. */
export async function addResellerDialog(page: Page, name: string, mobile: string, branch?: string): Promise<Locator> {
  await page.getByRole("button", { name: "Add reseller" }).first().click();
  const add = page.getByRole("dialog", { name: "Add reseller" });
  await add.getByLabel("Name").fill(name);
  await add.getByLabel("Mobile number").fill(mobile);
  if (branch !== undefined) await add.getByLabel("Branch", { exact: true }).selectOption(branch);
  await add.getByRole("button", { name: "Add", exact: true }).click();
  return linkDialog(page, name);
}

/** Adds a reseller through the dialog and returns the order link it reveals. */
export async function addReseller(page: Page, name: string, mobile: string, branch?: string): Promise<string> {
  const reveal = await addResellerDialog(page, name, mobile, branch);
  const link = await readLink(reveal);
  await reveal.getByRole("button", { name: "Done" }).click();
  return link;
}

/** Fixed SQL for the helper below: the schema and the token arrive as psql variables, never in the text. */
const EXPIRE_SQL = `SET search_path TO :"schema";
UPDATE reseller SET token_expires_at = now() - interval '1 minute' WHERE token = :'token' RETURNING 1;
`;

/**
 * Moves one reseller link's expiry into the past, as if 90 days had passed. The API has no clock
 * and no test endpoint, so this writes to the run's own schema with the `psql` client: an argument
 * array and no shell, the password only in the child's environment, the token as a psql variable.
 * It refuses any schema that is not one of this tier's `county_e2e_*` schemas, and fails unless
 * exactly one reseller row changed.
 */
export function expireResellerLink(token: string, schema: string = SCHEMA): void {
  if (!schema.startsWith("county_e2e_")) {
    throw new Error(`Refusing to change schema "${schema}": only county_e2e_* schemas may be touched.`);
  }
  let changed: string;
  try {
    changed = execFileSync(
      "psql",
      [
        "--no-psqlrc",
        "--quiet",
        "--tuples-only",
        "--no-align",
        "--host", DB.host,
        "--port", DB.port,
        "--username", DB.user,
        "--dbname", DB.name,
        "--set", "ON_ERROR_STOP=1",
        "--set", `schema=${schema}`,
        "--set", `token=${token}`,
      ],
      { input: EXPIRE_SQL, env: { ...process.env, PGPASSWORD: DB.password }, encoding: "utf8", stdio: ["pipe", "pipe", "pipe"] },
    );
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") {
      throw new Error("The link-expiry spec needs the psql command-line client on the PATH, and it is not installed.");
    }
    // psql's own output can quote the statement with the token in it, so it is not repeated here.
    throw new Error(`psql could not expire the reseller link (exit status ${(error as { status?: number }).status ?? "unknown"}).`);
  }
  const rows = changed.split("\n").filter((line) => line.trim() !== "").length;
  if (rows !== 1) throw new Error(`Expected exactly one reseller row to change, but ${rows} did.`);
}
