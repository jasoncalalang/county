import { describe, expect, it } from "vitest";
import type { ProductionRecordRowView, ProductView, RecipeLineView, RecipeView } from "../api-types";
import { ApiError, type Verbs } from "./api";
import { CEBU, MAIN } from "./branches.fixtures";
import {
  beforeRuns,
  canBeMade,
  leftToMake,
  LOT_HINT,
  madeChoices,
  madeDraft,
  madeLine,
  madeLot,
  madeText,
  namesALot,
  neededFor,
  printedDay,
  readMade,
  saveRun,
  shortage,
  startOf,
  stockChanges,
  usedText,
  withProduced,
  withUsed,
  type MadeDraft,
} from "./production";
import { withChange, withoutRow, withRow, type Ingredient } from "./recipes";
import { saveKey } from "./stock-forms";

// Plan PI13 B: what the screens say of what was made, and the form that records it.

const refused = (status: number, detail?: string, errors?: Record<string, string>) => new ApiError({ status, detail, errors });

// B38
describe("a row of the day", () => {
  const row = (made?: number | null, left?: number | null) => ({ quantity: 96, made, left, variantId: 11 });

  it("says how much of it was made, and starts the form with the rest", () => {
    expect(madeText(row(60, 36))).toBe("made 60 of 96");
    expect(leftToMake(row(60, 36))).toBe("36");
    expect(leftToMake(row(0, 1.125))).toBe("1.125");
  });

  it("starts the form with nothing when nothing is left", () => {
    expect(madeText(row(96, 0))).toBe("made 96 of 96");
    expect(madeText(row(100, 0))).toBe("made 100 of 96");
    expect(leftToMake(row(96, 0))).toBe("");
  });

  it("reads as before when nothing was made, in an old unit and from an API before runs", () => {
    expect(madeText(row(0, 96))).toBeNull();
    for (const old of [row(null, null), row()]) {
      expect(madeText(old)).toBeNull();
      expect(leftToMake(old)).toBe("");
      expect(canBeMade(old)).toBe(false);
    }
    expect(canBeMade(row(0, 96))).toBe(true);
    expect(canBeMade(row(96, 0))).toBe(true);
  });
});

// Threat T12, over two dialogs or two phones: the page behind the form may have read the day before a run that is kept.
describe("what the form starts with", () => {
  const row = (variantId: number, made: number | null, left: number | null) => ({ productId: 1, productName: "Tocino", variantId, unit: "Pack", quantity: 96, orderCount: 1, made, left });
  const day = (...lines: ReturnType<typeof row>[]) => {
    const asked: string[] = [];
    const get = async <T>(path: string) => {
      asked.push(path);
      return { date: "2027-02-15", lines, unconfirmedCount: 0 } as T;
    };
    return { asked, get };
  };

  it("is what is left by now of its own row, beside what was made", async () => {
    const { asked, get } = day(row(12, 0, 4), row(11, 60, 36));
    expect(await startOf(get, 11, "2027-02-15")).toEqual({ produced: "36", made: "made 60 of 96" });
    expect(asked).toEqual(["/production-run?date=2027-02-15"]);
    expect(await startOf(get, 12, "2027-02-15")).toEqual({ produced: "4", made: null });
  });

  it("is nothing once all of it is made, and for a row the day no longer has", async () => {
    expect(await startOf(day(row(11, 96, 0)).get, 11, "2027-02-15")).toEqual({ produced: "", made: "made 96 of 96" });
    expect(await startOf(day(row(12, 0, 4)).get, 11, "2027-02-15")).toEqual({ produced: "", made: null });
  });

  it("is of the row in the unit of now when an older order is in another", async () => {
    expect(await startOf(day(row(11, null, null), row(11, 60, 36)).get, 11, "2027-02-15")).toEqual({ produced: "36", made: "made 60 of 96" });
  });

  it("is nothing for no day, and reads none", async () => {
    const { asked, get } = day(row(11, 0, 96));
    expect(await startOf(get, 11)).toEqual({ produced: "", made: null });
    expect(asked).toEqual([]);
  });

  // Plan PI15, B-W3: a batch made at one branch leaves the other's to make.
  it("is what is left at the branch it is made at", async () => {
    const { asked, get } = day(row(11, 60, 36));
    await startOf(get, 11, "2027-02-15", 4);
    expect(asked).toEqual(["/production-run?date=2027-02-15&branchId=4"]);
  });

  it("is not guessed when the day cannot be read", async () => {
    const failed = refused(503);
    await expect(startOf(() => Promise.reject(failed), 11, "2027-02-15")).rejects.toBe(failed);
  });
});

// B38
describe("what the ingredients are for", () => {
  const line = { productId: 1, productName: "Tocino", unit: "Pack", quantity: 96, orderCount: 1 };

  it("is what is left to make, or everything for an API before runs, which counts it all", () => {
    expect(neededFor({ lines: [{ ...line, made: 0, left: 96 }] })).toBe("Ingredients for what is left to make");
    expect(neededFor({ lines: [{ ...line, made: null, left: null }] })).toBe("Ingredients for what is left to make");
    expect(neededFor({ lines: [line] })).toBe("Ingredients for everything above");
  });
});

// B32
describe("an API before runs", () => {
  it("has no list of them, and any other failure is not that", () => {
    expect(beforeRuns(refused(404))).toBe(true);
    for (const other of [refused(500), refused(401), new Error("offline"), null]) expect(beforeRuns(other)).toBe(false);
  });
});

// B31
describe("a line of what was made", () => {
  const run: ProductionRecordRowView = {
    id: 7,
    at: "2027-02-13T23:00:00Z",
    forDate: "2027-02-14",
    variantId: 11,
    productName: "Tocino",
    variantLabel: "250 g",
    unitName: "Pack",
    produced: 96,
    actorName: "Ana",
    actorRole: "staff",
  };

  it("says what, for which day and who with the role", () => {
    expect(madeLine(run)).toEqual({ what: "96 Pack Tocino · 250 g", forDay: "for Sun, 14 Feb", who: "Ana (staff)" });
    expect(madeLine({ ...run, forDate: null, variantLabel: "", actorName: null, actorRole: "owner" })).toEqual({ what: "96 Pack Tocino", forDay: null, who: "Owner" });
  });

  // Plan PI15, B-W7.
  it("says at which branch once there are two", () => {
    expect(madeLine({ ...run, branchId: 4 }, [MAIN, CEBU]).what).toBe("96 Pack Tocino · 250 g at Cebu");
    expect(madeLine({ ...run, branchId: 3 }, [MAIN]).what).toBe("96 Pack Tocino · 250 g");
  });

  it("lets no name turn the role around after it", () => {
    expect(madeLine({ ...run, actorName: "\u202eAna" }).who).toBe("Ana (staff)");
  });
});

// B33: a run by its address.
describe("a run", () => {
  const pork = { ingredientVariantId: 31, productName: "Pork", variantLabel: "", unitName: "kg", planned: 20, used: 18 };

  it("has what was planned of an ingredient beside what was used", () => {
    expect(usedText(pork, { yield: 48 })).toBe("planned 20 kg, used 18 kg");
    expect(usedText({ ...pork, planned: 0 }, { yield: 48 })).toBe("planned 0 kg, used 18 kg");
    // With no recipe nothing was planned.
    expect(usedText({ ...pork, planned: 0 }, { yield: null })).toBe("used 18 kg");
  });

  it("names the lot it entered, if any", () => {
    expect(madeLot({ lotCode: "B7", expiresOn: "2027-03-20" })).toBe("B7, expires 20 Mar 2027");
    expect(madeLot({ lotCode: "B7", expiresOn: null })).toBe("B7, no expiry date");
    expect(madeLot({ lotCode: "", expiresOn: "2027-03-20" })).toBe("Expires 20 Mar 2027");
    expect(madeLot({ lotCode: "", expiresOn: null })).toBeNull();
  });
});

// B33: "Make something else" offers what is in use, with a recipe or without.
describe("what can be made", () => {
  it("is every variant in use of the products in use", () => {
    const variant = (id: number, label: string, active = true) => ({ id, label, active });
    const products = [
      { id: 1, name: "Tocino", active: true, variants: [variant(11, "250 g"), variant(12, "500 g", false)] },
      { id: 2, name: "Sauce", active: true, variants: [variant(21, "")] },
      { id: 3, name: "Longganisa", active: false, variants: [variant(31, "")] },
      { id: 4, name: "Of an API before variants", active: true },
    ] as unknown as ProductView[];
    expect(madeChoices(products)).toEqual([
      { productId: 1, variantId: 11, name: "Tocino · 250 g" },
      { productId: 2, variantId: 21, name: "Sauce" },
    ]);
  });
});

const line = (ingredientVariantId: number, productName: string, unitName: string, quantity: number, more: Partial<RecipeLineView> = {}): RecipeLineView => ({
  ingredientVariantId,
  productId: 3,
  productName,
  variantLabel: "",
  unitName,
  fractional: unitName === "kg",
  quantity,
  active: true,
  tracked: true,
  onHand: 1000,
  expired: 0,
  ...more,
});
const recipe = (more: Partial<RecipeView> = {}): RecipeView => ({
  productId: 1,
  variantId: 11,
  productName: "Tocino",
  variantLabel: "250 g",
  unitName: "Pack",
  fractional: false,
  yield: 48,
  tracked: true,
  lotsTracked: false,
  lines: [line(31, "Pork", "kg", 10), line(32, "Sugar", "kg", 1.5), line(33, "Casing", "pc", 50, { tracked: false, onHand: null, expired: null })],
  ...more,
});
const vinegar: Ingredient = { variantId: 34, name: "Vinegar", unit: "kg", fractional: true, active: true };
const used = (draft: MadeDraft) => draft.rows.map(({ ingredient, quantity }) => `${ingredient?.name} ${quantity}`);

// B29
describe("the form of what was made", () => {
  it("starts with everything the recipe takes, for what is left to make", () => {
    const draft = madeDraft(recipe(), "36");
    expect(draft.produced).toBe("36");
    expect(used(draft)).toEqual(["Pork 7.5", "Sugar 1.125", "Casing 38"]);
    expect(used(madeDraft(recipe(), ""))).toEqual(["Pork ", "Sugar ", "Casing "]);
    expect(madeDraft(recipe({ yield: null, lines: [] }), "5")).toEqual({ produced: "5", rows: [] });
  });

  it("fills what was used again for each quantity typed, and nothing for one that does not read", () => {
    const draft = madeDraft(recipe(), "36");
    const more = withProduced(draft, recipe(), "96");
    expect(more.produced).toBe("96");
    expect(used(more)).toEqual(["Pork 20", "Sugar 3", "Casing 100"]);
    for (const typed of ["", "0", "-3", "1.5", "ten", "99999999"]) {
      expect(withProduced(more, recipe(), typed).produced).toBe(typed);
      expect(used(withProduced(more, recipe(), typed))).toEqual(["Pork ", "Sugar ", "Casing "]);
    }
  });

  it("keeps what somebody typed as used, and a line somebody dropped stays away", () => {
    const typed = withUsed(madeDraft(recipe(), "36"), 0, "8");
    expect(used(typed)).toEqual(["Pork 8", "Sugar 1.125", "Casing 38"]);
    expect(used(withProduced(typed, recipe(), "96"))).toEqual(["Pork 8", "Sugar 3", "Casing 100"]);
    expect(used(withProduced(withoutRow(typed, 1), recipe(), "96"))).toEqual(["Pork 8", "Casing 100"]);
  });

  it("takes an ingredient the recipe lacks, which follows nothing", () => {
    const added = withChange(withRow(madeDraft(recipe(), "36")), 3, { ingredient: vinegar });
    const typed = withUsed(added, 3, "0.5");
    expect(used(withProduced(typed, recipe(), "96"))).toEqual(["Pork 20", "Sugar 3", "Casing 100", "Vinegar 0.5"]);
  });

  const read = (draft: MadeDraft, of?: Parameters<typeof readMade>[2], shown = recipe()) => readMade(draft, shown, of);
  const lines = [
    { ingredientVariantId: 31, used: 7.5 },
    { ingredientVariantId: 32, used: 1.125 },
    { ingredientVariantId: 33, used: 38 },
  ];

  it("is sent with the day it is for, or with none", () => {
    expect(read(madeDraft(recipe(), " 36 "), { forDate: "2027-02-14" })).toEqual({ ok: true, input: { variantId: 11, produced: 36, forDate: "2027-02-14", lines } });
    const none = read(madeDraft(recipe(), "36"));
    expect(none.ok && JSON.stringify(none.input)).toBe(JSON.stringify({ variantId: 11, produced: 36, lines }));
  });

  // Plan PI15, B-W3
  it("is sent with the branch it is made at", () => {
    expect(read(madeDraft(recipe(), "36"), { branchId: 4 })).toMatchObject({ ok: true, input: { branchId: 4, produced: 36 } });
  });

  it("sends 0 for a line at 0 and nothing of a line that was dropped", () => {
    const draft = withoutRow(withUsed(madeDraft(recipe(), "36"), 0, "0"), 1);
    expect(read(draft)).toMatchObject({ ok: true, input: { lines: [{ ingredientVariantId: 31, used: 0 }, { ingredientVariantId: 33, used: 38 }] } });
    expect(read(madeDraft(recipe({ yield: null, lines: [] }), "5"))).toMatchObject({ ok: true, input: { produced: 5, lines: [] } });
  });

  it("sends the code of its lot as lotCode, and what names none as nothing", () => {
    expect(read(madeDraft(recipe(), "36"), { lot: { ok: true, input: { code: "A1", expiresOn: "2027-03-14" } } })).toMatchObject({ ok: true, input: { lotCode: "A1", expiresOn: "2027-03-14" } });
    const dated = read(madeDraft(recipe(), "36"), { lot: { ok: true, input: { code: undefined, expiresOn: "2027-03-14" } } });
    expect(dated.ok && JSON.stringify(dated.input)).toBe(JSON.stringify({ variantId: 11, produced: 36, expiresOn: "2027-03-14", lines }));
  });

  it("says under which field what does not read is", () => {
    const whole = "Enter a whole number from 1 to 9999999.";
    for (const produced of ["", "0", "1.5", "-1", "99999999"]) expect(read(madeDraft(recipe(), produced))).toEqual({ ok: false, errors: { produced: whole } });
    expect(read(madeDraft(recipe({ fractional: true }), "0"), {}, recipe({ fractional: true }))).toEqual({
      ok: false,
      errors: { produced: "Enter a number from 0.001 to 9999999.999, with up to 3 decimals." },
    });
    const wrong = withRow(withUsed(withUsed(madeDraft(recipe(), "36"), 0, "7.1234"), 2, "3.5"));
    expect(read(wrong, { lot: { ok: false, errors: { code: "Give a lot code or an expiry date." } } })).toEqual({
      ok: false,
      errors: {
        code: "Give a lot code or an expiry date.",
        rows: {
          0: { used: "Enter a number from 0 to 9999999.999, with up to 3 decimals." },
          2: { used: "Enter a whole number from 0 to 9999999." },
          3: { ingredient: "Choose an ingredient." },
        },
      },
    });
    // One that was typed empty is not one that waits for what was made.
    expect(read(withUsed(madeDraft(recipe(), "36"), 1, ""))).toMatchObject({ ok: false, errors: { rows: { 1: {} } } });
  });

  it("asks for a lot only where goods have one", () => {
    expect(namesALot({ tracked: true, lotsTracked: true })).toBe(true);
    for (const other of [{ tracked: true, lotsTracked: false }, { tracked: false, lotsTracked: true }, {}]) expect(namesALot(other)).toBe(false);
    expect(LOT_HINT).toBe("A lot this product already has is found by its code and date.");
  });
});

// B29
describe("what the form says of the stock", () => {
  const short = (onHand: number | null, expired: number | null, quantity = "20", fractional = true) => {
    const shown = recipe({ lines: [line(31, "Pork", fractional ? "kg" : "pc", 10, { tracked: onHand !== null, onHand, expired })] });
    return shortage(withUsed(madeDraft(shown, "96"), 0, quantity).rows[0], shown);
  };

  it("is how much an ingredient is short of what can be used of it", () => {
    expect(short(15, 0)).toBe("Pork: 15 on hand, this takes 20: 5 short");
    expect(short(19, 4)).toBe("Pork: 15 on hand (4 more are expired and are not taken), this takes 20: 5 short");
    expect(short(16, 1)).toBe("Pork: 15 on hand (1 more is expired and is not taken), this takes 20: 5 short");
    expect(short(-2, 0)).toBe("Pork: -2 on hand, this takes 20: 22 short");
    // 0.3 less 0.1 is not 0.2 in binary.
    expect(short(0.3, 0.1, "0.5")).toBe("Pork: 0.2 on hand (0.1 more are expired and are not taken), this takes 0.5: 0.3 short");
  });

  it("is nothing of what there is enough of, of what is not tracked and of what does not read", () => {
    expect(short(20, 0)).toBeNull();
    expect(short(24, 4)).toBeNull();
    expect(short(null, null)).toBeNull();
    for (const typed of ["", "0", "ten"]) expect(short(-5, 0, typed)).toBeNull();
    const shown = recipe();
    const added = withUsed(withChange(withRow(madeDraft(shown, "96")), 3, { ingredient: vinegar }), 3, "7");
    expect(shortage(added.rows[3], shown)).toBeNull();
  });

  const products = [{ stockTracked: true, variants: [{ id: 34 }] }] as unknown as ProductView[];

  it("is what a save adds and takes, of what is tracked", () => {
    const shown = recipe();
    expect(stockChanges(madeDraft(shown, "96"), shown, [])).toEqual(["+96 Pack Tocino · 250 g", "-20 kg Pork", "-3 kg Sugar"]);
    const none = withUsed(madeDraft(shown, "96"), 0, "0");
    expect(stockChanges(none, shown, [])).toEqual(["+96 Pack Tocino · 250 g", "-3 kg Sugar"]);
    expect(stockChanges(madeDraft(recipe({ tracked: false }), "96"), recipe({ tracked: false }), [])).toEqual(["-20 kg Pork", "-3 kg Sugar"]);
    expect(stockChanges(madeDraft(shown, ""), shown, [])).toEqual([]);
  });

  it("says it of an ingredient the recipe lacks by its product", () => {
    const shown = recipe({ lines: [] });
    const added = withUsed(withChange(withRow(madeDraft(shown, "96")), 0, { ingredient: vinegar }), 0, "0.5");
    expect(stockChanges(added, shown, products)).toEqual(["+96 Pack Tocino · 250 g", "-0.5 kg Vinegar"]);
    expect(stockChanges(added, shown, [])).toEqual(["+96 Pack Tocino · 250 g"]);
  });
});

// B30
describe("the save of what was made", () => {
  const TRY_AGAIN = "Could not save, try again";
  const FULL = "This variant already has 50 lots with stock";
  const SPENT = "Idempotency key already used";
  const refusal = (status: number, detail?: string, errors?: Record<string, string>) => new ApiError({ status, detail, errors });
  const saved = { id: 5, lines: [] };
  const lots = recipe({ lotsTracked: true });
  const pork = (onHand: number | null, expired: number | null) => recipe({ lotsTracked: true, lines: [{ ...lots.lines[0], onHand, expired }, ...lots.lines.slice(1)] });
  const draft = madeDraft(lots, "96");

  const fakeApi = (answers: unknown[], now: unknown = lots) => {
    const sent: { path: string; body: { idempotencyKey: string } }[] = [];
    const reads: string[] = [];
    const answer = async (value: unknown) => {
      if (value instanceof Error) throw value;
      return value as never;
    };
    const api: Pick<Verbs, "get" | "post"> = {
      post: (path, body) => {
        sent.push({ path, body: body as never });
        return answer(answers.shift());
      },
      get: (path) => {
        reads.push(path);
        return answer(now);
      },
    };
    return { api, sent, reads };
  };
  const keys = () => {
    let made = 0;
    return saveKey(() => `k${(made += 1)}`);
  };
  const press = (api: ReturnType<typeof fakeApi>["api"], key = keys(), shown = lots, form = draft) => {
    const read = readMade(form, shown, { forDate: "2027-02-14" });
    if (!read.ok) throw new Error("The form does not read");
    return saveRun(api, key, shown, form, read.input);
  };

  it("goes under one key until it is known what it saved, then under a new one", async () => {
    const { api, sent, reads } = fakeApi([new TypeError("Failed to fetch"), refusal(502), {}, refusal(422, "x", { produced: "No" }), saved, refusal(409), saved]);
    const key = keys();
    // An answer that was cut off reads as {}, and does not say that anything was saved.
    for (let i = 0; i < 3; i += 1) expect(await press(api, key)).toEqual({ kind: "refused", errors: { form: TRY_AGAIN } });
    expect(await press(api, key)).toEqual({ kind: "refused", errors: { produced: "No" } });
    expect(await press(api, key)).toEqual({ kind: "saved", run: saved });
    expect(await press(api, key)).toEqual({ kind: "changed", recipe: lots, message: TRY_AGAIN });
    await press(api, key);
    expect(sent.map(({ body }) => body.idempotencyKey)).toEqual(["k1", "k1", "k1", "k1", "k1", "k2", "k3"]);
    expect(new Set(sent.map(({ path }) => path))).toEqual(new Set(["/production-runs"]));
    expect(sent[0].body).toMatchObject({ variantId: 11, produced: 96, forDate: "2027-02-14", lines: [{ ingredientVariantId: 31, used: 20 }, { used: 3 }, { used: 100 }] });
    expect(reads).toEqual(["/products/1/variants/11/recipe"]);
  });

  // Plan PI15, B-W3
  it("is at one branch, by whose stock the form goes after a conflict too", async () => {
    const { api, sent, reads } = fakeApi([refusal(409, FULL)]);
    const read = readMade(draft, lots, { branchId: 4 });
    if (!read.ok) throw new Error("The form does not read");
    await saveRun(api, keys(), lots, draft, read.input);
    expect(sent[0].body).toMatchObject({ branchId: 4 });
    expect(reads).toEqual(["/products/1/variants/11/recipe?branchId=4"]);
  });

  it.each([FULL, SPENT])("shows a conflict's own sentence when nothing moved: %s", async (detail) => {
    expect(await press(fakeApi([refusal(409, detail)]).api)).toEqual({ kind: "changed", recipe: lots, message: detail });
  });

  it.each([FULL, SPENT])("shows what moved instead of the conflict's sentence: %s", async (detail) => {
    const since = "It changed since you opened this, or an earlier save went through: check before saving again.";
    const shows = async (now: RecipeView, figure: string) =>
      expect(await press(fakeApi([refusal(409, detail)], now).api)).toEqual({ kind: "changed", recipe: now, message: `On hand is now ${figure}. ${since}` });
    await shows(pork(12, 0), "Pork 12");
    await shows(pork(1000, 4), "Pork 1000 (4 expired)");
    await shows(pork(null, null), "Pork not tracked");
    const both = recipe({ lotsTracked: true, lines: lots.lines.map((each) => ({ ...each, onHand: 7, expired: 0 })) });
    await shows(both, "Pork 7, Sugar 7, Casing 7");
  });

  describe("after an answer that was lost", () => {
    const MAY_BE_KEPT = "An earlier save may have gone through: close this and see what was made before saving again.";
    const lost = [new TypeError("Failed to fetch"), refusal(502), {}];

    it.each(lost)("says that a run may be kept when a conflict follows and nothing moved: %s", async (answer) => {
      const key = keys();
      const { api } = fakeApi([answer, refusal(409, SPENT), refusal(409, FULL)]);
      await press(api, key);
      expect(await press(api, key)).toEqual({ kind: "changed", recipe: lots, message: `${SPENT}. ${MAY_BE_KEPT}` });
      // It was said once, and the key is another now: nothing was kept under that one.
      expect(await press(api, key)).toEqual({ kind: "changed", recipe: lots, message: FULL });
    });

    it("still says so once the recipe can be read again", async () => {
      const key = keys();
      await press(fakeApi([lost[0]]).api, key);
      await press(fakeApi([refusal(409, SPENT)], new TypeError("Failed to fetch")).api, key);
      expect(await press(fakeApi([refusal(409, SPENT)]).api, key)).toMatchObject({ message: `${SPENT}. ${MAY_BE_KEPT}` });
    });

    it("leaves it to the figure that moved, which says it", async () => {
      const key = keys();
      const { api } = fakeApi([lost[0], refusal(409, SPENT)], pork(12, 0));
      await press(api, key);
      expect(await press(api, key)).toMatchObject({ message: expect.stringMatching(/^On hand is now Pork 12\. .* check before saving again\.$/) });
    });

    it("is not said of a save that was refused", async () => {
      const key = keys();
      const { api } = fakeApi([refusal(422, "x", { produced: "No" }), refusal(409, FULL)]);
      await press(api, key);
      expect(await press(api, key)).toMatchObject({ message: FULL });
    });
  });

  it("keeps its key after a conflict until the figures now are read", async () => {
    const key = keys();
    const unread = fakeApi([refusal(409, SPENT)], new TypeError("Failed to fetch"));
    expect(await press(unread.api, key)).toEqual({ kind: "refused", errors: { form: TRY_AGAIN } });
    const read = fakeApi([refusal(409, SPENT)]);
    await press(read.api, key);
    expect([...unread.sent, ...read.sent].map(({ body }) => body.idempotencyKey)).toEqual(["k1", "k1"]);
  });

  it("shows a refusal under the field it is of", async () => {
    const without = withoutRow(draft, 0);
    const refused = async (errors: Record<string, string>, shown = lots, form = without) => {
      const save = await press(fakeApi([refusal(422, "x", errors)]).api, keys(), shown, form);
      return save.kind === "refused" ? save.errors : save;
    };
    expect(await refused({ lotCode: "Give a lot code", expiresOn: "Check the year" })).toEqual({ code: "Give a lot code", expiresOn: "Check the year" });
    expect(await refused({ "lines[1].used": "Too much", "lines[0].ingredientVariantId": "Not this" })).toEqual({ rows: { 1: { ingredient: "Not this" }, 2: { used: "Too much" } } });
    expect(await refused({ lines: "Name each ingredient once" })).toEqual({ form: "Name each ingredient once" });
    // The form of goods without lots has no field for it.
    expect(await refused({ lotCode: "Give a lot code" }, recipe())).toEqual({ form: "Give a lot code" });
  });

  it("says what else a refusal is", async () => {
    const refused = (status: number) => press(fakeApi([refusal(status)]).api);
    expect(await refused(404)).toEqual({ kind: "refused", errors: { form: "This product or an ingredient no longer exists." } });
    expect(await refused(403)).toEqual({ kind: "refused", errors: { form: "Only the owner can do this" } });
    expect(await refused(401)).toEqual({ kind: "refused", errors: {} });
  });
});

// Plan PI15, B-W7.
describe("the day on paper", () => {
  it("names the branch it is of, and none when it is of every one", () => {
    expect(printedDay("Lola's Kitchen", "Sunday, 3 January 2027", CEBU)).toBe("Lola's Kitchen · Cebu · Production run · Sunday, 3 January 2027");
    expect(printedDay("Lola's Kitchen", "Sunday, 3 January 2027", null)).toBe("Lola's Kitchen · Production run · Sunday, 3 January 2027");
    expect(printedDay("Lola's Kitchen", null, null)).toBe("Lola's Kitchen · Production run");
  });
});
