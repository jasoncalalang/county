import { describe, expect, test } from "vitest";
import { listPath, loadRows, readPage, searchText, type Get } from "./paging";
import { stockRowKey } from "./stock";

// The dashboard reads a list as pages of `{items, nextCursor}`, and reads an older API's bare
// array as the whole list (plan PI4, version skew).

/** A `get` that answers each request from `answers` in turn and records the paths it was asked for. */
function fakeGet(answers: unknown[]) {
  const asked: string[] = [];
  const get: Get = async <T,>(path: string) => {
    asked.push(path);
    if (answers.length === 0) throw new Error(`unexpected request ${path}`);
    return answers.shift() as T;
  };
  return { get, asked };
}

const rows = (from: number, to: number) => Array.from({ length: to - from + 1 }, (_, i) => ({ id: from + i }));

describe("readPage", () => {
  test("an object with items and a cursor is a page", () => {
    expect(readPage({ items: [{ id: 1 }], nextCursor: "abc" })).toEqual({ items: [{ id: 1 }], nextCursor: "abc", paged: true });
    expect(readPage({ items: [], nextCursor: null })).toEqual({ items: [], nextCursor: null, paged: true });
  });

  test("a bare array is the whole list: no cursor, and not paged", () => {
    expect(readPage([{ id: 1 }, { id: 2 }])).toEqual({ items: [{ id: 1 }, { id: 2 }], nextCursor: null, paged: false });
    expect(readPage([])).toEqual({ items: [], nextCursor: null, paged: false });
  });

  test("anything else throws: no items, items that are not an array, a cursor that is not text or null", () => {
    // The refusals below are only meaningful beside a body that is read.
    expect(readPage({ items: [], nextCursor: null }).paged).toBe(true);
    for (const body of [
      null,
      undefined,
      "text",
      42,
      {},
      { nextCursor: null },
      { items: "x", nextCursor: null },
      { items: { 0: 1 }, nextCursor: null },
      { items: [], nextCursor: 5 },
      { items: [], nextCursor: {} },
      { items: [], nextCursor: ["a"] },
      { items: [] },
    ]) {
      expect(() => readPage(body), JSON.stringify(body)).toThrow();
    }
  });
});

describe("listPath", () => {
  test("keeps search text with & # % and spaces as one q, so it adds no other parameter", () => {
    const text = "rosa&status=cancelled #1 %";
    const path = listPath("/orders", { q: text, limit: 50 });
    const query = new URL(`http://x${path}`).searchParams;
    expect(query.getAll("q")).toEqual([text]);
    expect(query.get("limit")).toBe("50");
    expect(query.has("status")).toBe(false);
    expect([...query.keys()].sort()).toEqual(["limit", "q"]);
  });

  test("leaves out empty and undefined values, and the question mark when nothing is left", () => {
    expect(listPath("/products", { q: undefined, after: "", limit: null })).toBe("/products");
    expect(listPath("/products", {})).toBe("/products");
    expect(listPath("/products", { limit: 50, q: undefined })).toBe("/products?limit=50");
  });
});

describe("loadRows", () => {
  test("asks for the rows still wanted, at most 200, and sends the last cursor as after", async () => {
    const { get, asked } = fakeGet([
      { items: rows(1, 200), nextCursor: "c1" },
      { items: rows(201, 400), nextCursor: "c2" },
      { items: rows(401, 450), nextCursor: "c3" },
    ]);
    const result = await loadRows<{ id: number }>(get, "/products", {}, 450);
    expect(asked).toEqual(["/products?limit=200", "/products?limit=200&after=c1", "/products?limit=50&after=c2"]);
    expect(result.items).toHaveLength(450);
    expect(result.items.map((r) => r.id)).toEqual(rows(1, 450).map((r) => r.id));
    expect(result).toMatchObject({ more: true, paged: true });
  });

  test("stops at the wanted rows, or at a null cursor, and says whether there is more", async () => {
    const full = fakeGet([{ items: rows(1, 50), nextCursor: "c1" }]);
    expect(await loadRows(full.get, "/products", {}, 50)).toMatchObject({ more: true, paged: true });
    expect(full.asked).toEqual(["/products?limit=50"]);

    const exact = fakeGet([{ items: rows(1, 50), nextCursor: null }]);
    expect(await loadRows(exact.get, "/products", {}, 50)).toMatchObject({ more: false, paged: true });

    const short = fakeGet([
      { items: rows(1, 2), nextCursor: "c1" },
      { items: rows(3, 3), nextCursor: null },
    ]);
    const result = await loadRows<{ id: number }>(short.get, "/products", {}, 5);
    expect(short.asked).toEqual(["/products?limit=5", "/products?limit=3&after=c1"]);
    expect(result.items.map((r) => r.id)).toEqual([1, 2, 3]);
    expect(result).toMatchObject({ more: false, paged: true });
  });

  test("keeps the other query values on every request, and an infinite want reads whole pages until the end", async () => {
    const { get, asked } = fakeGet([
      { items: rows(1, 200), nextCursor: "c1" },
      { items: rows(201, 205), nextCursor: null },
    ]);
    const result = await loadRows<{ id: number }>(get, "/orders", { date: "2026-12-03", q: "rosa", status: undefined }, Infinity);
    expect(asked).toEqual(["/orders?date=2026-12-03&q=rosa&limit=200", "/orders?date=2026-12-03&q=rosa&limit=200&after=c1"]);
    expect(result.items).toHaveLength(205);
    expect(result).toMatchObject({ more: false, paged: true });
  });

  test("a bare array is one request, every row, no more and not paged, whatever was wanted", async () => {
    const { get, asked } = fakeGet([rows(1, 70)]);
    const result = await loadRows<{ id: number }>(get, "/products", { q: "toc" }, 50);
    expect(asked).toEqual(["/products?q=toc&limit=50"]);
    expect(result.items).toHaveLength(70);
    expect(result).toMatchObject({ more: false, paged: false });
  });

  test("a page and then a bare array in one walk (old and new API behind one address) shows the bare array's rows once", async () => {
    const { get, asked } = fakeGet([{ items: rows(1, 200), nextCursor: "c1" }, rows(1, 250)]);
    const result = await loadRows<{ id: number }>(get, "/products", {}, Infinity);
    expect(asked).toHaveLength(2);
    expect(result.items.map((r) => r.id)).toEqual(rows(1, 250).map((r) => r.id));
    expect(result).toMatchObject({ more: false, paged: false });
  });

  test("a row that comes back on a later page of one walk is held once, as the later, fresher read", async () => {
    // Order 2 was placed on the first page and confirmed before the second was read: it is listed again, further on.
    const { get } = fakeGet([
      { items: [{ id: 1, status: "placed" }, { id: 2, status: "placed" }, { id: 3, status: "placed" }], nextCursor: "c1" },
      { items: [{ id: 2, status: "confirmed" }, { id: 4, status: "placed" }], nextCursor: null },
    ]);
    const result = await loadRows<{ id: number; status: string }>(get, "/orders", {}, Infinity);
    expect(result.items).toEqual([
      { id: 1, status: "placed" },
      { id: 3, status: "placed" },
      { id: 2, status: "confirmed" },
      { id: 4, status: "placed" },
    ]);
  });

  test("rows held once are what is counted against the wanted rows, so a walk asks for what is still missing", async () => {
    const { get, asked } = fakeGet([
      { items: rows(1, 2), nextCursor: "c1" },
      { items: rows(2, 3), nextCursor: "c2" },
      { items: rows(4, 4), nextCursor: null },
    ]);
    const result = await loadRows<{ id: number }>(get, "/orders", {}, 4);
    expect(asked).toEqual(["/orders?limit=4", "/orders?limit=2&after=c1", "/orders?limit=1&after=c2"]);
    expect(result.items.map((r) => r.id)).toEqual([1, 2, 3, 4]);
  });

  test("stops at a page with no rows, even one that has a cursor", async () => {
    const { get, asked } = fakeGet([
      { items: rows(1, 2), nextCursor: "c1" },
      { items: [], nextCursor: "c2" },
    ]);
    const result = await loadRows<{ id: number }>(get, "/products", {}, 10);
    expect(asked).toHaveLength(2);
    expect(result.items).toHaveLength(2);
    expect(result).toMatchObject({ more: false, paged: true });
  });
});

describe("searchText", () => {
  test("trims, cuts at 80 characters and reads empty as no search", () => {
    expect(searchText("  toc  ")).toBe("toc");
    expect(searchText("a".repeat(80))).toBe("a".repeat(80));
    expect(searchText("a".repeat(100))).toBe("a".repeat(80));
    expect(searchText("")).toBeNull();
    expect(searchText("   \t ")).toBeNull();
  });

  test("trims again after cutting, so the text never ends in a space", () => {
    expect(searchText(`${"a".repeat(79)} bcd`)).toBe("a".repeat(79));
  });

  test("counts characters as the API does, never cutting a character in two", () => {
    // 80 characters, the last one an emoji of two UTF-16 units: the API accepts it whole.
    const eighty = `${"a".repeat(79)}\u{1F600}`;
    expect(searchText(eighty)).toBe(eighty);
    // Past 80 the cut falls between characters, not inside one.
    expect(searchText("\u{1F600}".repeat(100))).toBe("\u{1F600}".repeat(80));
    expect(searchText(`${"a".repeat(79)}\u{1F600}\u{1F600}`)).toBe(eighty);
  });
});

// Plan PI11, W10: the stock list comes by product, then by variant, so a product's variants can
// fall on two pages. The API calls a row by its variant's id, which is what tells the two apart.
describe("the rows of the stock list", () => {
  test("two variants of one product on two pages are two rows, each held once", async () => {
    const row = (id: number, productId: number) => ({ id, productId });
    const { get } = fakeGet([
      { items: [row(1, 7), row(2, 7)], nextCursor: "a" },
      { items: [row(3, 7), row(4, 8)], nextCursor: null },
    ]);
    const { items } = await loadRows<{ id: number; productId: number }>(get, "/stock", {}, Infinity);
    expect(items).toEqual([row(1, 7), row(2, 7), row(3, 7), row(4, 8)]);
  });

  // Plan PI15, A-W1: a variant has a row for each branch it is at.
  test("a variant at two branches is two rows, and one that moved to a later page is held once", async () => {
    const row = (id: number, branchId: number, onHand = 5) => ({ id, branchId, onHand });
    const { get } = fakeGet([
      { items: [row(1, 1), row(1, 2)], nextCursor: "a" },
      { items: [row(1, 2, 7), row(2, 1)], nextCursor: null },
    ]);
    const { items } = await loadRows<{ id: number; branchId: number; onHand: number }>(get, "/stock", {}, Infinity, stockRowKey);
    expect(items).toEqual([row(1, 1), row(1, 2, 7), row(2, 1)]);
  });
});
