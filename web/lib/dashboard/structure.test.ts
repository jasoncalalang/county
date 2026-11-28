import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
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
  name: relative(WEB, path),
  text: readFileSync(path, "utf8"),
}));
const pages = files.filter((file) => file.name.endsWith("page.tsx"));

describe("dashboard structure", () => {
  it("finds the dashboard pages", () => {
    expect(pages.length).toBeGreaterThanOrEqual(9);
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
