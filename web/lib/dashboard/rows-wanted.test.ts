import { describe, expect, test } from "vitest";
import { firstPage, PAGE_SIZE, wantedFor, withMore } from "./rows-wanted";

// Guards: the rule was already in `useRows` and these tests fix it in place.

const Q = JSON.stringify({ q: null });
const SEARCH = JSON.stringify({ q: "toc" });

describe("rows wanted", () => {
  test("a screen opens asking for one page of 50", () => {
    expect(PAGE_SIZE).toBe(50);
    expect(firstPage(Q)).toEqual({ key: Q, want: 50 });
  });

  test("each Load more asks for 50 more under the same query", () => {
    const more = withMore(withMore(firstPage(Q)));
    expect(more).toEqual({ key: Q, want: 150 });
  });

  test("the same query keeps what was asked for, and is the same object", () => {
    const asked = withMore(firstPage(Q));
    expect(wantedFor(asked, Q)).toBe(asked);
  });

  test("a different query starts again from one page, whatever Load more had asked for", () => {
    const asked = withMore(withMore(firstPage(Q)));
    expect(wantedFor(asked, SEARCH)).toEqual({ key: SEARCH, want: 50 });
  });

  test("Clear after a search asks for one page, not the 100 asked for before the search", () => {
    const loaded = withMore(firstPage(Q));
    const searched = wantedFor(loaded, SEARCH);
    expect(wantedFor(searched, Q)).toEqual({ key: Q, want: 50 });
  });

  test("Load more does not change the ask it was made from", () => {
    const asked = firstPage(Q);
    withMore(asked);
    expect(asked).toEqual({ key: Q, want: 50 });
  });
});
