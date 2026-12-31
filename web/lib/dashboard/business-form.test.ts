import { expect, test } from "vitest";
import { keepBranch } from "./branches";
import { CEBU, MAIN } from "./branches.fixtures";
import { readBusinessForm } from "./business-form";
import { shareMessage } from "./share";

function form(entries: [string, string][]) {
  const data = new FormData();
  for (const [k, v] of entries) data.append(k, v);
  return data;
}

test("reads name, cut-off and the checked days", () => {
  const { input, errors } = readBusinessForm(
    form([["name", " Nena's Longganisa "], ["cutoff", "16:00"], ["deliveryDays", "1"], ["deliveryDays", "3"]]),
  );
  expect(errors).toEqual({});
  expect(input).toEqual({ name: "Nena's Longganisa", cutoff: "16:00", deliveryDays: [1, 3] });
});

test("needs a name of 1 to 80 characters and at least one day", () => {
  expect(readBusinessForm(form([["name", " "], ["cutoff", "16:00"]])).errors).toEqual({
    name: "Enter your business name.",
    deliveryDays: "Choose at least one delivery day.",
  });
  expect(readBusinessForm(form([["name", "x".repeat(81)], ["cutoff", "16:00"], ["deliveryDays", "1"]])).errors.name).toBe(
    "Use 80 characters or fewer.",
  );
});

// Plan PI15, B-W5: with two branches the form is the name alone, and each branch has a cut-off and days of its own.
test("sends the first branch's cut-off and days as the list of branches holds them, once there are two", () => {
  const name = form([["name", " Nena's "]]);
  expect(readBusinessForm(name, [MAIN, CEBU])).toEqual({ input: { name: "Nena's", cutoff: "16:00", deliveryDays: [1, 2, 3, 4, 5] }, errors: {} });
  const saved = keepBranch([MAIN, CEBU], { ...MAIN, cutoff: "14:00:00", deliveryDays: [1, 2] });
  expect(readBusinessForm(name, saved).input).toEqual({ name: "Nena's", cutoff: "14:00", deliveryDays: [1, 2] });
  expect(readBusinessForm(form([]), [MAIN, CEBU]).errors).toEqual({ name: "Enter your business name." });
});

test("reads the cut-off and the days off the form while there is one branch", () => {
  const typed = form([["name", "Nena's"], ["cutoff", "15:00"], ["deliveryDays", "6"]]);
  expect(readBusinessForm(typed, [MAIN]).input).toEqual({ name: "Nena's", cutoff: "15:00", deliveryDays: [6] });
});

test("the copy message names the reseller, the business and the link", () => {
  expect(shareMessage({ name: "Aling Rosa", orderLink: "https://county.example.ph/order/abc" }, "Nena's Longganisa")).toBe(
    "Hi Aling Rosa, you can order from Nena's Longganisa here: https://county.example.ph/order/abc",
  );
});
