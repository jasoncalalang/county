import { readdirSync, readFileSync } from "node:fs";
import { join, relative, sep } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";

// CLAUDE.md: pages and route files only wire and render; logic that can be tested lives in
// web/lib with unit tests. This scan keeps the dashboard pages thin and free of input parsing.

const WEB = fileURLToPath(new URL("../..", import.meta.url));
const DASHBOARD = join(WEB, "app", "(dashboard)");

/** The longest a dashboard page may be. Set just above the largest page. */
const PAGE_LINE_LIMIT = 340;

function sourceFiles(dir: string): string[] {
  return readdirSync(dir, { withFileTypes: true }).flatMap((entry) => {
    const path = join(dir, entry.name);
    if (entry.isDirectory()) return sourceFiles(path);
    return /\.tsx?$/.test(entry.name) && !/\.test\.tsx?$/.test(entry.name) ? [path] : [];
  });
}

const files = sourceFiles(DASHBOARD).map((path) => ({
  // Forward slashes on every platform: the prefixes below are compared as POSIX paths, and
  // path.relative answers with backslashes on Windows.
  name: relative(WEB, path).split(sep).join("/"),
  text: readFileSync(path, "utf8"),
}));
const pages = files.filter((file) => file.name.endsWith("page.tsx"));

// proxy.ts lists the dashboard paths by hand, in DASHBOARD and in the matcher. A folder with a
// page that is missing from either would open the dashboard frame to a signed-out visitor.
const PROXY = readFileSync(join(WEB, "proxy.ts"), "utf8");
const quoted = (list: string | undefined) => [...(list ?? "").matchAll(/"([^"]+)"/g)].map((match) => match[1]);
const guarded = quoted(/const DASHBOARD = \[([^\]]*)\]/.exec(PROXY)?.[1]);
const matched = quoted(/matcher: \[([^\]]*)\]/.exec(PROXY)?.[1]);
const folders = readdirSync(DASHBOARD, { withFileTypes: true })
  .filter((entry) => entry.isDirectory() && pages.some((page) => page.name.startsWith(`app/(dashboard)/${entry.name}/`)))
  .map((entry) => ({
    path: `/${entry.name}`,
    nested: pages.some((page) => page.name.startsWith(`app/(dashboard)/${entry.name}/`) && !page.name.endsWith(`/${entry.name}/page.tsx`)),
  }));

describe("dashboard structure", () => {
  it("reads the paths proxy.ts guards", () => {
    expect(guarded.length).toBeGreaterThan(0);
    expect(matched.length).toBeGreaterThan(0);
    expect(folders.length).toBeGreaterThanOrEqual(8);
  });

  it.each(folders.map((folder) => [folder.path, folder] as const))("proxy.ts guards %s", (_path, folder) => {
    expect(guarded).toContain(folder.path);
    expect(matched).toContain(folder.nested ? `${folder.path}/:path*` : folder.path);
  });

  it("guards the Staff screen's path, whatever pages exist yet", () => {
    expect(guarded).toContain("/staff");
    expect(matched).toContain("/staff");
  });

  it("guards the Audit log screen's path, whatever pages exist yet", () => {
    expect(guarded).toContain("/audit-log");
    expect(matched).toContain("/audit-log");
  });

  it("guards the Reports screen's path, whatever pages exist yet", () => {
    expect(guarded).toContain("/reports");
    expect(matched).toContain("/reports");
  });

  it("guards the Notifications screen's path, and shows it to every member", () => {
    expect(guarded).toContain("/notifications");
    expect(matched).toContain("/notifications");
    const page = pages.find(({ name }) => name === "app/(dashboard)/notifications/page.tsx");
    expect(page?.text).toBeDefined();
    expect(page?.text).not.toContain("OwnerOnly");
  });

  it("guards the Import screen's path, whatever pages exist yet", () => {
    expect(guarded).toContain("/import");
    expect(matched).toContain("/import");
  });

  it("guards the Stock screens' paths, whatever pages exist yet", () => {
    expect(guarded).toContain("/stock");
    expect(matched).toContain("/stock/:path*");
  });

  it("guards every page under Products, such as the Units screen", () => {
    expect(guarded).toContain("/products");
    expect(matched).toContain("/products/:path*");
  });

  it("guards every page under Resellers, such as a reseller's statement", () => {
    expect(guarded).toContain("/resellers");
    expect(matched).toContain("/resellers/:path*");
  });

  // Plan PI19, E-W4: the list of texts is a page under Settings, and staff are told why it is not theirs.
  it("guards every page under Settings, such as the list of texts", () => {
    expect(guarded).toContain("/settings");
    expect(matched).toContain("/settings/:path*");
  });

  it("shows settings/texts/page.tsx to the owner only", () => {
    expect(pages.find((page) => page.name === "app/(dashboard)/settings/texts/page.tsx")?.text).toContain("<OwnerOnly>");
  });

  it("finds the dashboard pages", () => {
    expect(pages.length).toBeGreaterThanOrEqual(12);
  });

  // Plan PI14, S-W0: they are among the pages read below, and staff are told why not.
  it.each(["purchase-orders/page.tsx", "purchase-orders/new/page.tsx", "purchase-orders/[id]/page.tsx", "suppliers/page.tsx"])("shows stock/%s to the owner only", (name) => {
    expect(pages.find((page) => page.name === `app/(dashboard)/stock/${name}`)?.text).toContain("<OwnerOnly>");
  });

  it.each(pages.map((page) => [page.name, page] as const))("%s stays under the page line limit", (_name, page) => {
    expect(page.text.trimEnd().split("\n").length).toBeLessThanOrEqual(PAGE_LINE_LIMIT);
  });

  it.each(pages.map((page) => [page.name, page] as const))("%s does not parse input", (_name, page) => {
    expect(page.text).not.toMatch(/\bNumber\(|\bparseFloat\(|\bparseInt\(/);
  });

  it.each(pages.map((page) => [page.name, page] as const))("%s does not read an API error by hand", (_name, page) => {
    expect(page.text).not.toContain("instanceof ApiError");
  });

  it.each(files.map((file) => [file.name, file] as const))("%s never sets inner HTML", (_name, file) => {
    expect(file.text).not.toContain("dangerouslySetInnerHTML");
  });
});

// Plan PI9, W14: an order by the Case and by the Pack has two lines of one product, so its id is no
// key for a line. React would only warn, and only in development; lineKey is the key.
describe("the rows of an order, a quote and a report", () => {
  it.each(files.map((file) => [file.name, file] as const))("%s keys no line by its product", (_name, file) => {
    expect(file.text).not.toMatch(/key=\{line\.productId\}/);
  });
});

// Plan PI16: what is paid is recorded as a payment. The mark of before has no amount and no day, so nothing asks for one.
describe("the money of an order", () => {
  // The page itself is among the pages read above.
  it("has a page of a reseller's payments, under Resellers", () => {
    expect(pages.map((page) => page.name)).toContain("app/(dashboard)/resellers/[id]/payments/page.tsx");
  });

  it.each(["credit-button.tsx", "online-payment.tsx", "online-payments-section.tsx", "payment-dialog.tsx", "payment-rows.tsx", "reseller-balance.tsx", "void-dialog.tsx"])("%s is short and parses no input", (name) => {
    const text = files.find((file) => file.name === `app/(dashboard)/_components/${name}`)?.text ?? "";
    expect(text).not.toBe("");
    expect(text.trimEnd().split("\n").length).toBeLessThanOrEqual(PAGE_LINE_LIMIT);
    expect(text).not.toMatch(/\bNumber\(|\bparseFloat\(|\bparseInt\(/);
  });

  it.each(files.map((file) => [file.name, file] as const))("%s marks none paid", (_name, file) => {
    expect(file.text).not.toMatch(/mark-paid|paid: true/);
  });
});

// A removed staff member must lose access at the next request, so nothing about membership may be
// kept in the sign-in session: the Auth.js files know a Google token and nothing of a role or a
// business (ADR 0022, decision 3).
describe("the sign-in session", () => {
  const session = ["auth.ts", "types/next-auth.d.ts", ...readdirSync(join(WEB, "lib", "auth")).filter((name) => !/\.test\.ts$/.test(name)).map((name) => `lib/auth/${name}`)];

  it("finds the session files", () => {
    expect(session.length).toBeGreaterThanOrEqual(3);
  });

  it.each(session.map((name) => [name] as const))("%s names no role and no tenant", (name) => {
    expect(readFileSync(join(WEB, name), "utf8")).not.toMatch(/\brole\b|\btenant|\bstaff\b/i);
  });
});

// Plan PI19: what members are told of.
describe("the notifications, and the texts to resellers", () => {
  // The pages themselves are among the pages read above.
  it.each(["email-switch.tsx", "notification-rows.tsx", "text-messages-section.tsx", "reseller-texts.tsx", "sms-rows.tsx"])("%s is short and parses no input", (name) => {
    const text = files.find((file) => file.name === `app/(dashboard)/_components/${name}`)?.text ?? "";
    expect(text).not.toBe("");
    expect(text.trimEnd().split("\n").length).toBeLessThanOrEqual(PAGE_LINE_LIMIT);
    expect(text).not.toMatch(/\bNumber\(|\bparseFloat\(|\bparseInt\(/);
  });
});
