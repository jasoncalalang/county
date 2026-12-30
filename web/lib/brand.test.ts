import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "vitest";

const APP = join(__dirname, "..", "app");

/** Every SVG the web serves from its own origin, where a script in it would run with the owner's session. */
const SHIPPED_SVGS = [join("_brand", "county-logo.svg")];

const tokens = readFileSync(join(APP, "tokens.css"), "utf8");
const token = (name: string) => tokens.match(new RegExp(`--${name}:\\s*(#[0-9a-f]{6})`, "i"))?.[1].toLowerCase();

test.each(SHIPPED_SVGS)("%s is a small drawing in county's colours, and nothing else", (name) => {
  const file = join(APP, name);
  expect(existsSync(file), `app/${name} exists`).toBe(true);
  const svg = readFileSync(file, "utf8");

  expect(Buffer.byteLength(svg)).toBeLessThan(4 * 1024);
  expect(svg).toContain("<title>county</title>");
  // Nothing that runs, calls out or says who made it, and no white ground of its own.
  expect(svg).not.toMatch(/<script|<metadata|c2pa|foreignObject|<image|<use|<rect|\son\w+\s*=|href|url\(/i);
  expect(svg.replace('xmlns="http://www.w3.org/2000/svg"', "")).not.toMatch(/http/i);

  const fills = [...svg.matchAll(/fill="([^"]*)"/g)].map(([, fill]) => fill.toLowerCase());
  expect(fills).not.toEqual([]);
  expect(["#176b3a", "#ffffff", "#d98e04", "#1c1917"]).toEqual(expect.arrayContaining(fills));
});

test("the green and the ink of the logo are those of app/tokens.css", () => {
  expect([token("accent"), token("ink")]).toEqual(["#176b3a", "#1c1917"]);
});
