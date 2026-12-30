import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "vitest";

const APP = join(__dirname, "..", "app");

/** Every SVG the web serves from its own origin, where a script in it would run with the owner's session. */
const SHIPPED_SVGS = [join("_brand", "county-logo.svg"), "icon.svg"];

/** The bytes of a file of app/, once it is there. */
function bytesOf(name: string): Buffer {
  const file = join(APP, name);
  expect(existsSync(file), `app/${name} exists`).toBe(true);
  return readFileSync(file);
}

const tokens = readFileSync(join(APP, "tokens.css"), "utf8");
const token = (name: string) => tokens.match(new RegExp(`--${name}:\\s*(#[0-9a-f]{6})`, "i"))?.[1].toLowerCase();

test.each(SHIPPED_SVGS)("%s is a small drawing in county's colours, and nothing else", (name) => {
  const svg = bytesOf(name).toString("utf8");

  expect(Buffer.byteLength(svg)).toBeLessThan(4 * 1024);
  expect(svg).toContain("<title>county</title>");
  // Nothing that runs, calls out or says who made it, and no white ground of its own.
  expect(svg).not.toMatch(/<script|<metadata|c2pa|foreignObject|<image|<use|<rect|\son\w+\s*=|href|url\(/i);
  expect(svg.replace('xmlns="http://www.w3.org/2000/svg"', "")).not.toMatch(/http/i);

  // Every tag opened: a <style> can call out by an @import, with none of the words above in it.
  const opened = [...svg.matchAll(/<([^\s/>]+)/g)].map(([, name]) => name);
  expect(["svg", "title", "g", "path"]).toEqual(expect.arrayContaining(opened));

  const fills = [...svg.matchAll(/fill="([^"]*)"/g)].map(([, fill]) => fill.toLowerCase());
  expect(fills).not.toEqual([]);
  expect(["#176b3a", "#ffffff", "#d98e04", "#1c1917"]).toEqual(expect.arrayContaining(fills));
});

test("the green and the ink of the logo are those of app/tokens.css", () => {
  expect([token("accent"), token("ink")]).toEqual(["#176b3a", "#1c1917"]);
});

test("favicon.ico holds the symbol at 16 and at 32 px", () => {
  const ico = bytesOf("favicon.ico");

  expect([...ico.subarray(0, 4)]).toEqual([0, 0, 1, 0]);
  const images = Array.from({ length: ico.readUInt16LE(4) }, (_, i) => ico.subarray(6 + 16 * i, 22 + 16 * i));
  expect(images.map((image) => [image[0], image[1]])).toEqual([[16, 16], [32, 32]]);
});

test("apple-icon.png is 180 px square and has no transparency", () => {
  const png = bytesOf("apple-icon.png");

  expect(png.subarray(1, 4).toString("latin1")).toBe("PNG");
  expect([png.readUInt32BE(16), png.readUInt32BE(20)]).toEqual([180, 180]);
  // The colour type of the IHDR block: 2 is red, green and blue, without alpha.
  expect(png[25]).toBe(2);
});
