import { describe, expect, test } from "vitest";
import type { ResellerView } from "../api-types";
import { branchLabel } from "./branches";
import { CEBU, MAIN } from "./branches.fixtures";
import type { Get } from "./paging";
import { afterAction, findReseller, linkStatus, resellerById } from "./resellers";

// 17:30 in Manila on 26 Feb 2027.
const EXPIRES = "2027-02-26T09:30:00Z";
const link = { linkExpiresAt: EXPIRES };

describe("linkStatus", () => {
  test("a link works up to the moment it expires", () => {
    expect(linkStatus(link, new Date("2027-02-26T09:29:59.999Z"))).toEqual({
      expired: false,
      label: "Link expires 26 Feb 2027",
    });
    expect(linkStatus(link, new Date("2026-11-28T00:00:00Z")).expired).toBe(false);
  });

  test("a link is expired at its expiry, as the API treats it, and after", () => {
    expect(linkStatus(link, new Date(EXPIRES))).toEqual({ expired: true, label: "Link expired 26 Feb 2027" });
    expect(linkStatus(link, new Date("2027-03-30T00:00:00Z"))).toEqual({
      expired: true,
      label: "Link expired 26 Feb 2027",
    });
  });

  test("the date is the day in Manila, not in UTC", () => {
    // 00:30 on 26 Feb in Manila is still 25 Feb in UTC.
    const early = { linkExpiresAt: "2027-02-25T16:30:00Z" };
    expect(linkStatus(early, new Date("2027-02-01T00:00:00Z")).label).toBe("Link expires 26 Feb 2027");
    // 23:30 on 26 Feb in Manila is 15:30 in UTC the same day.
    const late = { linkExpiresAt: "2027-02-26T15:30:00Z" };
    expect(linkStatus(late, new Date("2027-02-01T00:00:00Z")).label).toBe("Link expires 26 Feb 2027");
  });
});

// Plan PI15, B-W7.
test("a reseller's row names their branch, and none while there is one", () => {
  const rosa = { id: 4, name: "Rosa", branchId: 4 } as ResellerView;
  expect(branchLabel([MAIN, CEBU], rosa)).toBe("Cebu");
  expect(branchLabel([CEBU], rosa)).toBeNull();
});

describe("findReseller", () => {
  const person = (id: number, name: string) => ({ id, name, mobile: "+639171234567" }) as ResellerView;

  /** A `get` that answers every request with `answer`, or fails, and records the paths it was asked for. */
  function fakeGet(answer: unknown | Error) {
    const asked: string[] = [];
    const get: Get = async <T,>(path: string) => {
      asked.push(path);
      if (answer instanceof Error) throw answer;
      return answer as T;
    };
    return { get, asked };
  }

  test("searches /resellers for the name the order carries and returns the row with that id", async () => {
    const { get, asked } = fakeGet({ items: [person(4, "Aling Rosa"), person(9, "Aling Rosa")], nextCursor: null });
    expect(await findReseller(get, 9, "Aling Rosa")).toEqual(person(9, "Aling Rosa"));
    expect(asked).toHaveLength(1);
    const query = new URL(`http://x${asked[0]}`).searchParams;
    expect(asked[0].startsWith("/resellers?")).toBe(true);
    expect(query.get("q")).toBe("Aling Rosa");
  });

  test("sends a name of 80 characters that ends in an emoji whole, so the API finds it", async () => {
    const name = `${"a".repeat(79)}\u{1F600}`;
    const { get, asked } = fakeGet({ items: [person(3, name)], nextCursor: null });
    expect(await findReseller(get, 3, name)).toMatchObject({ id: 3 });
    expect(new URL(`http://x${asked[0]}`).searchParams.get("q")).toBe(name);
  });

  test("keeps a name with & and # as one q", async () => {
    const { get, asked } = fakeGet({ items: [person(3, "Tita & Co #1")], nextCursor: null });
    expect(await findReseller(get, 3, "Tita & Co #1")).toMatchObject({ id: 3 });
    const query = new URL(`http://x${asked[0]}`).searchParams;
    expect(query.getAll("q")).toEqual(["Tita & Co #1"]);
    expect([...query.keys()].sort()).toEqual(["limit", "q"]);
  });

  test("finds the row in a bare array, which an older API answers whatever q says", async () => {
    const { get } = fakeGet([person(1, "Mila"), person(2, "Aling Rosa")]);
    expect(await findReseller(get, 2, "Aling Rosa")).toEqual(person(2, "Aling Rosa"));
  });

  test("gives null when no match has the id", async () => {
    const { get } = fakeGet({ items: [person(4, "Aling Rosa")], nextCursor: null });
    expect(await findReseller(get, 9, "Aling Rosa")).toBeNull();
    expect(await findReseller(fakeGet([]).get, 9, "Aling Rosa")).toBeNull();
  });

  test("gives null, not a throw, when the request fails or the answer is not a list", async () => {
    expect(await findReseller(fakeGet(new Error("network")).get, 1, "Mila")).toBeNull();
    expect(await findReseller(fakeGet({ detail: "boom" }).get, 1, "Mila")).toBeNull();
  });
});

// Plan PI16: the payments of a reseller are opened by an id, and its answers carry no name.
describe("resellerById", () => {
  const person = (id: number, name: string) => ({ id, name }) as ResellerView;
  const pages: Record<string, unknown> = {
    "": { items: [person(4, "Aling Rosa")], nextCursor: "next" },
    next: { items: [person(9, "Ka Bert")], nextCursor: null },
  };
  const get: Get = async <T,>(path: string) => pages[new URL(`http://x${path}`).searchParams.get("after") ?? ""] as T;

  test("is the reseller of the id an address says, wherever it is in the list", async () => {
    expect(await resellerById(get, "4")).toEqual(person(4, "Aling Rosa"));
    expect(await resellerById(get, "9")).toEqual(person(9, "Ka Bert"));
  });

  test("is nobody when no one has it, or the list does not load: the page shows without a name", async () => {
    expect(await resellerById(get, "7")).toBeNull();
    expect(await resellerById(get, "x")).toBeNull();
    const broken: Get = async () => {
      throw new Error("no answer");
    };
    expect(await resellerById(broken, "4")).toBeNull();
  });
});

// Only the list says when a reseller last ordered and what they owe: every other answer has null for each.
describe("afterAction", () => {
  const older = { id: 4, name: "Aling Rosa", status: "active", orderLink: "old", lastOrderAt: "2026-11-15T02:00:00Z" } as ResellerView;
  const row = { ...older, owed: 1840, credit: 200 };

  test("is what the API answered, with the figures only the row has", () => {
    const answer = { ...row, status: "blocked", orderLink: "new", lastOrderAt: null, owed: null, credit: null } as ResellerView;
    expect(afterAction(row, answer)).toEqual({ ...row, status: "blocked", orderLink: "new" });
  });

  test("has no money when the row has none, as from an API of before payments", () => {
    expect(afterAction(older, { ...older, status: "blocked" })).toEqual({ ...older, status: "blocked" });
  });
});
