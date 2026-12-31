import { describe, expect, it, vi } from "vitest";
import { ApiError } from "./api";
import { blackoutPath, blackoutWarning, cutoffMessages, cutoffsPath, cutoffToday, loadCalendar, readBlackoutForm, readCutoffsForm } from "./delivery-calendar";

// The Settings screen's delivery calendar (plan PI7, W1 to W5): the cut-off by day form, the
// add-a-day form, the warning for a day that still has orders, the calendar's load, and the
// cut-off that applies today. The messages and keys are the API's.

const TIME = "Enter a time such as 16:00";
const NO_DATE = "Enter a date such as 2026-11-05";
const PAST = "Choose today or a later day";
const TOO_FAR = "Choose a day within the next two years";
const LONG = "Use 80 characters or fewer.";

function form(values: Record<string, string>): FormData {
  const data = new FormData();
  for (const [key, value] of Object.entries(values)) data.set(key, value);
  return data;
}

/** Monday 16 November 2026 at this Manila time. */
const manila = (iso: string) => new Date(`${iso}+08:00`);

describe("readCutoffsForm", () => {
  it("leaves out the weekdays left empty and sends the others by weekday", () => {
    expect(readCutoffsForm(form({ "cutoff-1": "", "cutoff-5": "12:00", "cutoff-6": "10:30", "cutoff-7": "" }))).toEqual({
      input: { cutoffs: [{ day: 5, cutoff: "12:00" }, { day: 6, cutoff: "10:30" }] },
      errors: {},
    });
  });

  it("sends nothing when every weekday is empty, which clears them", () => {
    expect(readCutoffsForm(form({}))).toEqual({ input: { cutoffs: [] }, errors: {} });
  });

  it("sends a time without its seconds", () => {
    expect(readCutoffsForm(form({ "cutoff-6": "12:00:00" })).input).toEqual({ cutoffs: [{ day: 6, cutoff: "12:00" }] });
  });

  it("names a time that is not one under the API's key for that row", () => {
    const read = readCutoffsForm(form({ "cutoff-2": "09:00", "cutoff-6": "25:00" }));
    expect(read.errors).toEqual({ "cutoffs[1].cutoff": TIME });
    expect(readCutoffsForm(form({ "cutoff-3": "noon" })).errors).toEqual({ "cutoffs[0].cutoff": TIME });
  });

  it("reads each key back to the weekday of the row that was sent", () => {
    const read = readCutoffsForm(form({ "cutoff-2": "09:00", "cutoff-6": "25:00" }));
    expect(cutoffMessages(read.input, read.errors)).toEqual({ 6: TIME });
    expect(cutoffMessages(read.input, { cutoffs: "Give each day one cut-off", "cutoffs[9].cutoff": TIME })).toEqual({});
  });
});

describe("readBlackoutForm", () => {
  const now = manila("2026-11-16T10:00:00");

  it("reads a date from today on and the note trimmed", () => {
    expect(readBlackoutForm(form({ date: "2026-11-16", label: "  Christmas Day  " }), now)).toEqual({
      date: "2026-11-16",
      input: { label: "Christmas Day" },
      errors: {},
    });
    expect(readBlackoutForm(form({ date: "2026-12-25" }), now).input).toEqual({ label: "" });
  });

  it("asks for a date when there is none or it is not one", () => {
    expect(readBlackoutForm(form({ date: "" }), now).errors).toEqual({ date: NO_DATE });
    expect(readBlackoutForm(form({ date: "2026-02-30" }), now).errors).toEqual({ date: NO_DATE });
    expect(readBlackoutForm(form({ date: "25/12/2026" }), now).errors).toEqual({ date: NO_DATE });
  });

  it("refuses yesterday in Manila", () => {
    expect(readBlackoutForm(form({ date: "2026-11-15" }), now).errors).toEqual({ date: PAST });
  });

  it("takes today until midnight in Manila and not after", () => {
    expect(readBlackoutForm(form({ date: "2026-11-16" }), manila("2026-11-16T23:59:00")).errors).toEqual({});
    expect(readBlackoutForm(form({ date: "2026-11-16" }), manila("2026-11-17T00:00:00")).errors).toEqual({ date: PAST });
  });

  it("takes two years ahead and not a day more", () => {
    expect(readBlackoutForm(form({ date: "2028-11-16" }), now).errors).toEqual({});
    expect(readBlackoutForm(form({ date: "2028-11-17" }), now).errors).toEqual({ date: TOO_FAR });
  });

  it("counts two years from 29 February as the API does, to 28 February", () => {
    const leap = manila("2028-02-29T10:00:00");
    expect(readBlackoutForm(form({ date: "2030-02-28" }), leap).errors).toEqual({});
    expect(readBlackoutForm(form({ date: "2030-03-01" }), leap).errors).toEqual({ date: TOO_FAR });
  });

  it("takes a note of 80 characters once trimmed and not 81", () => {
    expect(readBlackoutForm(form({ date: "2026-12-25", label: ` ${"n".repeat(80)} ` }), now).errors).toEqual({});
    expect(readBlackoutForm(form({ date: "2026-12-25", label: "n".repeat(81) }), now).errors).toEqual({ label: LONG });
  });

  it("reports the date and the note together", () => {
    expect(readBlackoutForm(form({ date: "", label: "n".repeat(81) }), now).errors).toEqual({ date: NO_DATE, label: LONG });
  });
});

describe("blackoutWarning", () => {
  it("says nothing for a day with no open orders", () => {
    expect(blackoutWarning({ openOrders: 0 })).toBeNull();
  });

  it("says one order keeps its date", () => {
    expect(blackoutWarning({ openOrders: 1 })).toBe("1 order is still due on this date. It keeps its date: deliver or cancel it.");
  });

  it("says several orders keep their date", () => {
    expect(blackoutWarning({ openOrders: 3 })).toBe(
      "3 orders are still due on this date. They keep their date: deliver or cancel them.",
    );
  });
});

describe("loadCalendar", () => {
  const calendar = { cutoffs: [{ day: 6, cutoff: "12:00:00" }], blackouts: [] };

  it("asks for the calendar and returns it", async () => {
    const get = vi.fn().mockResolvedValue(calendar);
    expect(await loadCalendar(get)).toEqual(calendar);
    expect(get).toHaveBeenCalledWith("/settings/delivery-calendar");
  });

  // Plan PI15 B: each branch has a calendar of its own, and none named is the first one's.
  it("asks for a branch's, and saves to it", async () => {
    const get = vi.fn().mockResolvedValue(calendar);
    await loadCalendar(get, 4);
    expect(get).toHaveBeenCalledWith("/settings/delivery-calendar?branchId=4");
    expect(cutoffsPath(4)).toBe("/settings/delivery-calendar/cutoffs?branchId=4");
    expect(blackoutPath("2026-12-25", 4)).toBe("/settings/delivery-calendar/blackouts/2026-12-25?branchId=4");
    expect(cutoffsPath()).toBe("/settings/delivery-calendar/cutoffs");
    expect(blackoutPath("2026-12-25")).toBe("/settings/delivery-calendar/blackouts/2026-12-25");
  });

  it("a 404 is an API before the calendar: null, no section", async () => {
    expect(await loadCalendar(vi.fn().mockRejectedValue(new ApiError({ status: 404 })))).toBeNull();
  });

  it("any other failure is thrown", async () => {
    await expect(loadCalendar(vi.fn().mockRejectedValue(new ApiError({ status: 403 })))).rejects.toBeInstanceOf(ApiError);
    await expect(loadCalendar(vi.fn().mockRejectedValue(new TypeError("network")))).rejects.toThrow("network");
  });
});

describe("cutoffToday", () => {
  it("is the preview's cut-off, which knows the weekday's own", () => {
    expect(cutoffToday({ cutoff: "16:00:00" }, { cutoff: "12:00:00" })).toBe("12:00:00");
  });

  it("is the business's when the preview has none or failed", () => {
    expect(cutoffToday({ cutoff: "16:00:00" }, {})).toBe("16:00:00");
    expect(cutoffToday({ cutoff: "16:00:00" }, null)).toBe("16:00:00");
  });

  // Plan PI15, B-W6
  it("is none while the branches have each their own and none is chosen", () => {
    expect(cutoffToday({ cutoff: null }, null)).toBeNull();
    expect(cutoffToday({ cutoff: null }, { cutoff: "12:00:00" })).toBeNull();
  });
});
