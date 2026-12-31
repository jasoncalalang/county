import { describe, expect, it } from "vitest";
import { ApiError, type Verbs } from "./api";
import { addBranch, changeBranch, closeBranch, readBranchForm, readNewBranchForm } from "./branch-form";
import { CEBU, CLOSED } from "./branches.fixtures";

// Plan PI15, B-W2: the dialogs that add, change and close a branch.

function form(entries: [string, string][]): FormData {
  const data = new FormData();
  for (const [name, value] of entries) data.append(name, value);
  return data;
}
const typed = (name: string, cutoff = "10:00", ...days: number[]) => form([["name", name], ["cutoff", cutoff], ...days.map((day): [string, string] => ["deliveryDays", String(day)])]);
const refusal = (status: number, detail?: string, errors?: Record<string, string>) => new ApiError({ status, detail, errors });

/** An API that answers each call in turn, and what was sent to it. */
function answering(...answers: unknown[]) {
  const calls: unknown[][] = [];
  const verb = (name: string) => async (...call: unknown[]) => {
    calls.push([name, ...call]);
    const next = answers.shift();
    if (next instanceof Error) throw next;
    return next;
  };
  return { api: { post: verb("POST"), put: verb("PUT") } as unknown as Pick<Verbs, "post" | "put">, calls };
}

describe("the form of a new branch", () => {
  it("is a name, trimmed", () => {
    expect(readNewBranchForm(form([["name", "  Cebu "]]))).toEqual({ ok: true, input: { name: "Cebu" } });
    expect(readNewBranchForm(form([["name", "x".repeat(40)]])).ok).toBe(true);
  });

  it("needs one of 1 to 40 characters", () => {
    for (const none of ["", "   "]) expect(readNewBranchForm(form([["name", none]]))).toEqual({ ok: false, errors: { name: "Enter a name." } });
    expect(readNewBranchForm(form([]))).toEqual({ ok: false, errors: { name: "Enter a name." } });
    expect(readNewBranchForm(form([["name", "x".repeat(41)]]))).toEqual({ ok: false, errors: { name: "Use 40 characters or fewer." } });
  });
});

describe("the form of a branch", () => {
  it("is its name, its cut-off and its days", () => {
    expect(readBranchForm(typed(" Cebu ", "10:00:00", 7, 6))).toEqual({ ok: true, input: { name: "Cebu", cutoff: "10:00", deliveryDays: [7, 6] } });
  });

  it("names every field that does not check", () => {
    expect(readBranchForm(typed("", ""))).toEqual({
      ok: false,
      errors: { name: "Enter a name.", cutoff: "Enter a cut-off time.", deliveryDays: "Choose at least one delivery day." },
    });
    expect(readBranchForm(typed("x".repeat(41), "4pm", 6))).toEqual({ ok: false, errors: { name: "Use 40 characters or fewer.", cutoff: "Enter a cut-off time." } });
    expect(readBranchForm(typed("Cebu", "10:00", 0, 8))).toEqual({ ok: false, errors: { deliveryDays: "Choose at least one delivery day." } });
  });
});

describe("a branch that is saved", () => {
  const input = { name: "Cebu", cutoff: "10:00", deliveryDays: [6, 7] };

  it("is what the API says of it", async () => {
    const { api, calls } = answering(CEBU, CEBU, CLOSED);
    expect(await addBranch(api, { name: "Cebu" })).toEqual({ ok: true, branch: CEBU });
    expect(await changeBranch(api, 4, input)).toEqual({ ok: true, branch: CEBU });
    expect(await closeBranch(api, 5)).toEqual({ ok: true, branch: CLOSED });
    expect(calls).toEqual([
      ["POST", "/branches", { name: "Cebu" }],
      ["PUT", "/branches/4", input],
      ["POST", "/branches/5/close"],
    ]);
  });

  it("keeps its dialog open after a conflict, which says why in the API's own sentence", async () => {
    const taken = "An open branch already has this name";
    const stock = "This branch still has stock: bring every count and every lot to 0 first";
    const { api } = answering(refusal(409, taken), refusal(409, taken), refusal(409, stock));
    expect(await addBranch(api, { name: "Cebu" })).toEqual({ ok: false, errors: { form: taken } });
    expect(await changeBranch(api, 4, input)).toEqual({ ok: false, errors: { form: taken } });
    expect(await closeBranch(api, 4)).toEqual({ ok: false, errors: { form: stock } });
  });

  it("says under its field what the API refuses, and on the form what else went wrong", async () => {
    const { api } = answering(refusal(422, "x", { name: "Use at most 40 characters", cutoff: "Enter a time" }), refusal(422, "x", { "deliveryDays[0]": "Use 1 to 7" }));
    expect(await changeBranch(api, 4, input)).toEqual({ ok: false, errors: { name: "Use at most 40 characters", cutoff: "Enter a time" } });
    expect(await changeBranch(api, 4, input)).toEqual({ ok: false, errors: { form: "Use 1 to 7" } });
    const said = async (error: Error) => (await closeBranch(answering(error).api, 4)) as { errors: object };
    expect((await said(refusal(404))).errors).toEqual({ form: "This branch no longer exists." });
    expect((await said(refusal(403))).errors).toEqual({ form: "Only the owner can do this" });
    expect((await said(refusal(502))).errors).toEqual({ form: "Could not save, try again" });
    expect((await said(new TypeError("Failed to fetch"))).errors).toEqual({ form: "Could not save, try again" });
    expect((await said(refusal(401))).errors).toEqual({});
  });

  it("is not taken for saved when the answer was cut off", async () => {
    expect(await addBranch(answering({}).api, { name: "Cebu" })).toEqual({ ok: false, errors: { form: "Could not save, try again" } });
  });
});
