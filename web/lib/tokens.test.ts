import { readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "vitest";
import { contrast } from "./contrast.fixtures";
import { ORDER_PAGE_CSS } from "./order-page/styles";

/** The colours a stylesheet declares, by their names. */
const declared = (css: string) => Object.fromEntries([...css.matchAll(/--([a-z-]+):\s*(#[0-9a-f]{6})/gi)].map((m) => [m[1], m[2].toLowerCase()]));
const TOKENS = declared(readFileSync(join(__dirname, "..", "app", "tokens.css"), "utf8"));
const GROUNDS = ["surface", "surface-page"];

// The order page cannot import the dashboard's stylesheet (UI design, section 11), so it repeats
// the colour tokens. This keeps the copies equal.
test("order page colours match app/tokens.css", () => {
  for (const [name, value] of Object.entries(declared(ORDER_PAGE_CSS))) expect(TOKENS[name], name).toBe(value);
});

test("the edge of a control is 3:1 or more on both grounds", () => {
  expect(TOKENS).toHaveProperty("border-control");
  for (const ground of GROUNDS) expect(contrast(TOKENS["border-control"], TOKENS[ground]), ground).toBeGreaterThanOrEqual(3);
});

test.each([
  ...["ink", "ink-muted", "accent", "accent-strong", "danger"].flatMap((ink) => GROUNDS.map((ground) => [ink, ground])),
  ...["placed", "confirmed", "delivered", "cancelled"].map((status) => [`${status}-ink`, `${status}-ground`]),
  ["danger", "danger-ground"],
  ...["accent", "accent-strong", "danger", "ink"].map((ground) => ["surface", ground]),
])("%s on %s is text: 4.5:1 or more", (ink, ground) => {
  expect(contrast(TOKENS[ink], TOKENS[ground])).toBeGreaterThanOrEqual(4.5);
});
