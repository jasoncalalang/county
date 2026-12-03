import { describe, expect, test } from "vitest";
import { hold, rowsUnder, searchable, searchKept } from "./rows-held";

// A list screen holds the rows of its last answer and the query they were read under. It shows
// them only for that query, so a new search never describes old rows in its own words, and
// "No products yet" is only ever said of a list that is empty (UI design 6.6 and 6.7).

const rows = (ids: number[], extra = {}) => ({ items: ids.map((id) => ({ id })), more: false, paged: true, ...extra });
const ALL = JSON.stringify({ q: null });
const TOC = JSON.stringify({ q: "toc" });

describe("hold", () => {
  test("keeps the rows with the query they were read under", () => {
    const held = hold(rows([1, 2]), { q: "toc" });
    expect(held).toEqual({ ...rows([1, 2]), key: TOC, searching: true });
  });

  test("a query with nothing to search for is not a search", () => {
    for (const query of [{ q: null }, { q: undefined }, { q: "" }, {}]) {
      expect(hold(rows([1]), query).searching).toBe(false);
    }
  });
});

describe("hold with other query values", () => {
  test("a date or a status chip is not a search: an empty answer under one is not 'no match'", () => {
    expect(hold(rows([]), { date: "2026-11-27", status: "placed", q: null }).searching).toBe(false);
    expect(hold(rows([]), { date: "2026-11-27" }).searching).toBe(false);
    expect(hold(rows([]), { status: "placed" }).searching).toBe(false);
  });

  test("q is the search, whatever else the query carries", () => {
    expect(hold(rows([]), { date: "2026-11-27", status: "placed", q: "rosa" }).searching).toBe(true);
    expect(hold(rows([]), { status: "placed", q: "rosa" }).key).toBe(JSON.stringify({ status: "placed", q: "rosa" }));
  });
});

describe("rowsUnder", () => {
  test("nothing is held before the first answer", () => {
    expect(rowsUnder(null, ALL)).toBeNull();
  });

  test("rows read under this query are shown, and a reload under it keeps them (same object)", () => {
    const held = hold(rows([1, 2]), { q: null });
    expect(rowsUnder(held, ALL)).toBe(held);
  });

  test("rows read under another query are not shown, whether the search was added or taken away", () => {
    const all = hold(rows([1, 2]), { q: null });
    const none = hold(rows([]), { q: "zzz" });
    expect(rowsUnder(all, TOC)).toBeNull();
    expect(rowsUnder(none, ALL)).toBeNull();
    expect(rowsUnder(none, TOC)).toBeNull();
  });
});

describe("searchable", () => {
  test("nothing is held, so no search box yet", () => {
    expect(searchable(null)).toBe(false);
  });

  test("a list with rows has a search box, under whatever query is being read now", () => {
    expect(searchable(hold(rows([1]), { q: null }))).toBe(true);
  });

  test("a list with no rows and no search has none: there is nothing to search", () => {
    expect(searchable(hold(rows([]), { q: null }))).toBe(false);
  });

  test("a search with no match keeps its box, so it can be cleared or changed", () => {
    expect(searchable(hold(rows([]), { q: "zzz" }))).toBe(true);
  });

  test("an older API's bare array has no box, with rows or without", () => {
    expect(searchable(hold(rows([1], { paged: false }), { q: null }))).toBe(false);
    expect(searchable(hold(rows([], { paged: false }), { q: "zzz" }))).toBe(false);
  });
});

// An older API ignores q and answers a bare array, and the page then hides its search box. The text
// must not stay behind: the box would come back empty over rows still filtered by it.
describe("searchKept", () => {
  test("a search stays while the API pages, and before the first answer", () => {
    expect(searchKept(hold(rows([1]), { q: "toc" }), "toc")).toBe("toc");
    expect(searchKept(null, "toc")).toBe("toc");
  });

  test("no search stays when there is none", () => {
    expect(searchKept(hold(rows([1]), { q: null }), null)).toBeNull();
    expect(searchKept(null, null)).toBeNull();
  });

  test("a bare array drops the search, so its text is not kept while the box is hidden", () => {
    expect(searchKept(hold(rows([1, 2], { paged: false }), { q: "toc" }), "toc")).toBeNull();
    expect(searchKept(hold(rows([], { paged: false }), { q: null }), null)).toBeNull();
  });
});
