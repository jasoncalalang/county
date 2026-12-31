import { describe, expect, it } from "vitest";
import type { ResellerView } from "../api-types";
import { ApiError } from "./api";
import { calendarAt } from "./branches";
import { CEBU, MAIN } from "./branches.fixtures";
import { daysSavedMessage, readDaysChoice, resellerDaysLabel, saveDaysFailure, withDeliveryDays } from "./reseller-days";

// A reseller's own delivery days (plan PI7, W6 to W8): the line under the name, the days the
// owner ticks, the row the list keeps, and what a refusal says.

const OWNER_ONLY = "Only the owner can do this";
const TRY_AGAIN = "Could not save, try again";
const WEEKDAYS = { deliveryDays: [1, 2, 3, 4, 5] };
const refused = (status: number, errors?: Record<string, string>) => new ApiError({ status, errors });

function ticked(...days: string[]): FormData {
  const data = new FormData();
  for (const day of days) data.append("deliveryDays", day);
  return data;
}

const ROSA: ResellerView = {
  id: 4,
  name: "Aling Rosa",
  mobile: "+639171234567",
  status: "active",
  token: "t",
  orderLink: "https://county.example/order/t",
  linkExpiresAt: "2027-02-14T00:00:00Z",
  lastOrderAt: "2026-11-15T02:00:00Z",
  priceTierId: 7,
  deliveryDays: [],
};

describe("resellerDaysLabel", () => {
  it("is nothing for a reseller with no days of their own, or from an API that sends none", () => {
    expect(resellerDaysLabel({ deliveryDays: [] }, WEEKDAYS)).toBeNull();
    expect(resellerDaysLabel({}, WEEKDAYS)).toBeNull();
  });

  it("names the days the reseller is delivered", () => {
    expect(resellerDaysLabel({ deliveryDays: [2, 5] }, WEEKDAYS)).toBe("Delivered Tue and Fri");
    expect(resellerDaysLabel({ deliveryDays: [1, 3, 5] }, WEEKDAYS)).toBe("Delivered Mon, Wed and Fri");
    expect(resellerDaysLabel({ deliveryDays: [3] }, WEEKDAYS)).toBe("Delivered Wed");
  });

  it("names only the days the business still delivers on", () => {
    expect(resellerDaysLabel({ deliveryDays: [2, 5, 6] }, WEEKDAYS)).toBe("Delivered Tue and Fri");
  });

  it("says the reseller follows the business when no day is in common", () => {
    expect(resellerDaysLabel({ deliveryDays: [6, 7] }, WEEKDAYS)).toBe("Follows your delivery days");
  });
});

describe("readDaysChoice", () => {
  it("reads the ticked days ascending, once each", () => {
    expect(readDaysChoice(ticked("5", "2", "5"), WEEKDAYS)).toEqual({ deliveryDays: [2, 5] });
  });

  it("reads none ticked as none, which clears them", () => {
    expect(readDaysChoice(ticked(), WEEKDAYS)).toEqual({ deliveryDays: [] });
  });

  it("drops a day the business does not deliver on and anything that is not a weekday", () => {
    expect(readDaysChoice(ticked("6", "0", "x", "1.5", "3"), WEEKDAYS)).toEqual({ deliveryDays: [3] });
  });
});

// Plan PI15, B-W6: Main delivers Monday to Friday, and Cebu on Saturday and Sunday.
describe("the days of a reseller of another branch", () => {
  const business = { cutoff: "16:00:00", deliveryDays: MAIN.deliveryDays };
  const atCebu = () => calendarAt([MAIN, CEBU], { ...ROSA, branchId: 4 }, business);

  it("are chosen among those of their branch", () => {
    expect(readDaysChoice(ticked("1", "6"), atCebu())).toEqual({ deliveryDays: [6] });
    expect(readDaysChoice(ticked("1", "6"), calendarAt([MAIN, CEBU], { ...ROSA, branchId: 3 }, business))).toEqual({ deliveryDays: [1] });
  });

  it("are said as their branch delivers them", () => {
    expect(resellerDaysLabel({ deliveryDays: [1, 6] }, atCebu())).toBe("Delivered Sat");
    expect(resellerDaysLabel({ deliveryDays: [1] }, atCebu())).toBe("Follows your delivery days");
  });
});

describe("withDeliveryDays", () => {
  it("keeps the row's last order and tier and takes only the days", () => {
    const answer = { ...ROSA, lastOrderAt: null, priceTierId: null, name: "Other", deliveryDays: [2, 5] };
    expect(withDeliveryDays(ROSA, answer)).toEqual({ ...ROSA, deliveryDays: [2, 5] });
  });

  it("reads an answer with no days as none", () => {
    expect(withDeliveryDays({ ...ROSA, deliveryDays: [2] }, {})).toEqual({ ...ROSA, deliveryDays: [] });
  });
});

describe("saveDaysFailure", () => {
  it("puts the API's message on the days", () => {
    expect(saveDaysFailure(refused(422, { deliveryDays: "Choose from the days you deliver" }))).toEqual({
      field: "Choose from the days you deliver",
    });
  });

  it("says the reseller is gone on a 404", () => {
    expect(saveDaysFailure(refused(404))).toEqual({ toast: "This reseller no longer exists." });
  });

  it("says only the owner may on a 403, try again otherwise, and nothing on a 401", () => {
    expect(saveDaysFailure(refused(403))).toEqual({ toast: OWNER_ONLY });
    expect(saveDaysFailure(refused(500))).toEqual({ toast: TRY_AGAIN });
    expect(saveDaysFailure(refused(422))).toEqual({ toast: TRY_AGAIN });
    expect(saveDaysFailure(new TypeError("network"))).toEqual({ toast: TRY_AGAIN });
    expect(saveDaysFailure(refused(401))).toEqual({});
  });
});

describe("daysSavedMessage", () => {
  it("names the days, or says the reseller follows the business", () => {
    expect(daysSavedMessage(ROSA, [2, 5])).toBe("Aling Rosa is now delivered Tue and Fri");
    expect(daysSavedMessage(ROSA, [])).toBe("Aling Rosa now follows your delivery days");
  });
});
