import { describe, expect, it } from "vitest";
import type { BranchView } from "../api-types";
import { ApiError } from "./api";
import { CEBU, CLOSED, MAIN } from "./branches.fixtures";
import {
  branchChoices,
  branchesAfter,
  branchFilters,
  branchLabel,
  branchShown,
  businessAfter,
  calendarAt,
  calendarOf,
  chosenBranch,
  isClosed,
  keepBranch,
  pickBranch,
  readBranches,
  showBranches,
  startingBranch,
} from "./branches";

// Plan PI15 B: the one place that says when a screen names branches, and which.

const answering = (answer: unknown) => async <T>(path: string) => {
  expect(path).toBe("/branches");
  if (answer instanceof Error) throw answer;
  return answer as T;
};

// B-W1
describe("the branches of the business", () => {
  it("are what the API lists", async () => {
    expect(await readBranches(answering([MAIN, CLOSED]))).toEqual([MAIN, CLOSED]);
  });

  it("are none to name on an API release before branches, whose business has one", async () => {
    const before = await readBranches(answering(new ApiError({ status: 404 })));
    expect(before).toEqual([]);
    expect(showBranches(before)).toBe(false);
  });

  it("are not guessed when they cannot be read", async () => {
    const failed = new ApiError({ status: 503 });
    await expect(readBranches(answering(failed))).rejects.toBe(failed);
  });
});

// B-W1
describe("a screen", () => {
  it("names branches once there are two, a closed one too", () => {
    expect(showBranches([MAIN])).toBe(false);
    expect(showBranches([MAIN, CEBU])).toBe(true);
    expect(showBranches([MAIN, CLOSED])).toBe(true);
  });

  it("goes by the branch in its address, and by none for an id that is not the business's", () => {
    const all = [MAIN, CEBU, CLOSED];
    expect(chosenBranch(all, "4")).toBe(CEBU);
    expect(chosenBranch(all, "5")).toBe(CLOSED);
    for (const other of ["99", "0", "-4", "4.0", "x", "", null]) expect(chosenBranch(all, other)).toBeNull();
    expect(chosenBranch([MAIN], "3")).toBeNull();
  });

  it("says of a record which branch it is at, and nothing while there is one", () => {
    expect(branchLabel([MAIN, CEBU], { branchId: 4 })).toBe("Cebu");
    expect(branchLabel([MAIN, CLOSED], { branchId: 5 })).toBe("Davao");
    expect(branchLabel([MAIN], { branchId: 3 })).toBeNull();
    expect(branchLabel([], {})).toBeNull();
    // Of an API release that does not say it, and of an entry of the audit log that names none.
    for (const none of [{}, { branchId: null }, { branchId: 99 }]) expect(branchLabel([MAIN, CEBU], none)).toBeNull();
  });

  // B-W4: the name is the owner's text, and the screens put it in as text.
  it("says a name as it is written, whatever it looks like", () => {
    const name = "<img src=x onerror=alert(1)>";
    expect(branchLabel([MAIN, { ...CEBU, name }], { branchId: 4 })).toBe(name);
    expect(branchFilters([MAIN, { ...CEBU, name, active: false }]).at(-1)).toEqual({ id: 4, label: `${name} (closed)` });
  });

  it("filters by every branch, and says which are closed", () => {
    expect(branchFilters([MAIN, CEBU, CLOSED])).toEqual([
      { id: 3, label: "Main" },
      { id: 4, label: "Cebu" },
      { id: 5, label: "Davao (closed)" },
    ]);
    expect(branchFilters([MAIN])).toEqual([]);
  });
});

// B-W3
describe("where something new is put", () => {
  const picked = (branches: BranchView[], text?: string | null) => pickBranch(branches, text);

  it("is the one branch, with nothing to choose", () => {
    expect(branchChoices([MAIN])).toEqual([]);
    expect(startingBranch([MAIN])).toBe("3");
    expect(picked([MAIN], null)).toEqual({ branchId: 3 });
  });

  it("is not said to an API release before branches", () => {
    expect(branchChoices([])).toEqual([]);
    expect(startingBranch([])).toBe("");
    expect(picked([], null)).toEqual({});
  });

  it("is chosen among the open ones once there are two", () => {
    expect(branchChoices([MAIN, CEBU, CLOSED])).toEqual([
      { id: 3, label: "Main" },
      { id: 4, label: "Cebu" },
    ]);
    expect(startingBranch([MAIN, CEBU, CLOSED])).toBe("");
    expect(picked([MAIN, CEBU, CLOSED], "4")).toEqual({ branchId: 4 });
    for (const none of ["", null, undefined, "5", "99", "x"]) expect(picked([MAIN, CEBU, CLOSED], none)).toBeNull();
  });

  it("starts as the branch the screen is on, unless that is closed, or as the only open one", () => {
    expect(startingBranch([MAIN, CEBU, CLOSED], CEBU)).toBe("4");
    expect(startingBranch([MAIN, CEBU, CLOSED], CLOSED)).toBe("");
    expect(startingBranch([MAIN, CLOSED])).toBe("3");
    expect(startingBranch([MAIN, CLOSED], CLOSED)).toBe("3");
  });
});

// B-W5: the shell keeps the branches and the business, whose cut-off and days are its first branch's.
describe("what the screens hold once something is saved", () => {
  const business = { id: 1, name: "Nena's", cutoff: "16:00:00", deliveryDays: [1, 2, 3, 4, 5] };

  it("has the branch as it was saved, in its place, or as a new one at the end", () => {
    const later = { ...MAIN, cutoff: "14:00:00" };
    expect(keepBranch([MAIN, CEBU], later)).toEqual([later, CEBU]);
    expect(keepBranch([MAIN], CEBU)).toEqual([MAIN, CEBU]);
  });

  it("has the first branch's cut-off and days as the business's, and no other's", () => {
    expect(businessAfter(business, { ...MAIN, name: "Makati", cutoff: "14:00:00", deliveryDays: [1] })).toEqual({ ...business, cutoff: "14:00:00", deliveryDays: [1] });
    expect(businessAfter(business, CEBU)).toEqual(business);
  });

  it("has the business's cut-off and days as the first branch's", () => {
    expect(branchesAfter([MAIN, CEBU], { cutoff: "15:00:00", deliveryDays: [2] })).toEqual([{ ...MAIN, cutoff: "15:00:00", deliveryDays: [2] }, CEBU]);
    expect(branchesAfter([], business)).toEqual([]);
  });
});

// B-W6
describe("the calendar a screen goes by", () => {
  const business = { cutoff: "16:30:00", deliveryDays: [1, 3] };

  it("is the business's while it has one branch", () => {
    for (const one of [[], [MAIN]]) expect(calendarOf(one, null, business)).toEqual(business);
  });

  it("is the chosen branch's", () => {
    expect(calendarOf([MAIN, CEBU], CEBU, business)).toEqual({ cutoff: "10:00:00", deliveryDays: [6, 7] });
  });

  it("is every day some open branch delivers with none chosen, and has no one cut-off", () => {
    const all = [{ ...MAIN, deliveryDays: [5, 1] }, { ...CEBU, deliveryDays: [6, 5] }, { ...CLOSED, deliveryDays: [7] }];
    expect(calendarOf(all, null, business)).toEqual({ cutoff: null, deliveryDays: [1, 5, 6] });
  });

  it("is that of the branch a record is at", () => {
    expect(calendarAt([MAIN, CEBU], { branchId: 4 }, business)).toEqual({ cutoff: "10:00:00", deliveryDays: [6, 7] });
    expect(calendarAt([MAIN], { branchId: 3 }, business)).toEqual(business);
  });
});

// B-W7: a page of one variant is of one place.
describe("the branch of a page of one place", () => {
  it("is the one its address names, a closed one too", () => {
    expect(branchShown([MAIN, CEBU, CLOSED], "4")).toEqual(CEBU);
    expect(branchShown([MAIN, CEBU, CLOSED], "5")).toEqual(CLOSED);
  });

  it("is the first when the address names none, or none of the business", () => {
    for (const text of [null, "", "9", "x"]) expect(branchShown([MAIN, CEBU], text)).toEqual(MAIN);
  });

  it("is not told while there is one", () => {
    for (const one of [[], [MAIN]]) expect(branchShown(one, "3")).toBeNull();
  });
});

describe("a closed branch", () => {
  it("is known by its record, and none is while the branches are not read", () => {
    expect(isClosed([MAIN, CLOSED], { branchId: 5 })).toBe(true);
    expect(isClosed([MAIN, CLOSED], { branchId: 3 })).toBe(false);
    expect(isClosed([], { branchId: 5 })).toBe(false);
    expect(isClosed([MAIN, CLOSED], {})).toBe(false);
  });
});
