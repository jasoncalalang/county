import { describe, expect, it } from "vitest";
import type { BranchView } from "../api-types";
import { ApiError } from "./api";
import { CEBU, CLOSED, MAIN } from "./branches.fixtures";
import { branchChoices, branchFilters, branchLabel, chosenBranch, pickBranch, readBranches, showBranches, startingBranch } from "./branches";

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
