import { describe, expect, it } from "vitest";
import { closedDays, orderWindowSummary, readOrderWindowForm } from "./order-window";

// The Settings screen's ordering hours: what the owner typed into a request, and the saved window
// in words. The messages and keys are the API's, so a refusal from the server reads the same.

const PAIR = "Enter both a start and an end time, or neither";
const ORDER = "Use an end time after the start time";
const TIME = "Enter a time such as 08:00";
const OPEN_DAY = "Leave at least one day open";

function form(times: Record<string, string>, days: string[] = []): FormData {
  const data = new FormData();
  for (const [key, value] of Object.entries(times)) data.set(key, value);
  for (const day of days) data.append("restrictedDays", day);
  return data;
}

describe("readOrderWindowForm", () => {
  it("reads two empty times and no days as always open", () => {
    expect(readOrderWindowForm(form({ start: "", end: "" }))).toEqual({
      input: { start: null, end: null, restrictedDays: [] },
      errors: {},
    });
  });

  it("reads the two times and the days as a sorted set", () => {
    expect(readOrderWindowForm(form({ start: "08:00", end: "17:30" }, ["7", "1", "7"]))).toEqual({
      input: { start: "08:00", end: "17:30", restrictedDays: [1, 7] },
      errors: {},
    });
  });

  it("sends a time without its seconds and ignores a day outside 1 to 7", () => {
    expect(readOrderWindowForm(form({ start: "08:00:00", end: "17:00:00" }, ["0", "8", "x", "3"])).input).toEqual({
      start: "08:00",
      end: "17:00",
      restrictedDays: [3],
    });
  });

  it("allows closed days with no hours", () => {
    expect(readOrderWindowForm(form({ start: "", end: "" }, ["6", "7"]))).toEqual({
      input: { start: null, end: null, restrictedDays: [6, 7] },
      errors: {},
    });
  });

  it("asks for the missing time when only one is given", () => {
    expect(readOrderWindowForm(form({ start: "08:00", end: "" })).errors).toEqual({ end: PAIR });
    expect(readOrderWindowForm(form({ start: "", end: "17:00" })).errors).toEqual({ start: PAIR });
  });

  it("wants the end after the start, with no window across midnight", () => {
    expect(readOrderWindowForm(form({ start: "08:00", end: "08:00" })).errors).toEqual({ end: ORDER });
    expect(readOrderWindowForm(form({ start: "17:00", end: "08:00" })).errors).toEqual({ end: ORDER });
    expect(readOrderWindowForm(form({ start: "22:00", end: "04:00" })).errors).toEqual({ end: ORDER });
    expect(readOrderWindowForm(form({ start: "08:00", end: "08:01" })).errors).toEqual({});
  });

  it("names a time that is not one", () => {
    expect(readOrderWindowForm(form({ start: "8am", end: "17:00" })).errors).toEqual({ start: TIME });
    expect(readOrderWindowForm(form({ start: "08:00", end: "25:00" })).errors).toEqual({ end: TIME });
  });

  it("will not close all seven days", () => {
    expect(readOrderWindowForm(form({ start: "", end: "" }, ["1", "2", "3", "4", "5", "6", "7"])).errors).toEqual({
      restrictedDays: OPEN_DAY,
    });
    expect(readOrderWindowForm(form({ start: "", end: "" }, ["1", "2", "3", "4", "5", "6"])).errors).toEqual({});
  });

  it("reports the hours and the days together", () => {
    expect(
      readOrderWindowForm(form({ start: "09:00", end: "09:00" }, ["1", "2", "3", "4", "5", "6", "7"])).errors,
    ).toEqual({ end: ORDER, restrictedDays: OPEN_DAY });
  });
});

describe("orderWindowSummary", () => {
  const saved = (start: string | null, end: string | null, days: number[]) => ({
    orderWindowStart: start,
    orderWindowEnd: end,
    restrictedDays: days,
  });

  it("says open all day, every day, with no hours and no closed days", () => {
    expect(orderWindowSummary(saved(null, null, []))).toBe("Open all day, every day");
  });

  it("gives the hours in Manila clock words", () => {
    expect(orderWindowSummary(saved("08:00:00", "17:00:00", []))).toBe("Open 8:00 AM to 5:00 PM, every day");
    expect(orderWindowSummary(saved("00:00:00", "12:30:00", []))).toBe("Open 12:00 AM to 12:30 PM, every day");
  });

  it("names the closed days in week order", () => {
    expect(orderWindowSummary(saved("08:00:00", "17:00:00", [7, 6]))).toBe("Open 8:00 AM to 5:00 PM, closed Sat, Sun");
    expect(orderWindowSummary(saved(null, null, [3]))).toBe("Open all day, closed Wed");
  });

  // A web release rolls out before the API is migrated: the previous API sends no window fields.
  it("reads a business from an API that sends no window as open all day, every day", () => {
    expect(orderWindowSummary({} as never)).toBe("Open all day, every day");
  });
});

describe("closedDays", () => {
  it("gives the saved closed days, and none when the API sends none", () => {
    expect(closedDays({ restrictedDays: [6, 7] })).toEqual([6, 7]);
    expect(closedDays({ restrictedDays: [] })).toEqual([]);
    expect(closedDays({} as never)).toEqual([]);
  });
});
