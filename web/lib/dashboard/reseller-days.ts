import type { BusinessView, ResellerView } from "../api-types";
import { WEEKDAYS } from "./business-form";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";

// A reseller's own delivery days (plan PI7): the line under their name, the owner's dialog, and
// what the list keeps from the API's answer.

/** `Tue`, `Tue and Fri`, `Mon, Wed and Fri`. */
function dayNames(days: number[]): string {
  const names = WEEKDAYS.filter(({ day }) => days.includes(day)).map(({ label }) => label);
  return names.length > 1 ? `${names.slice(0, -1).join(", ")} and ${names.at(-1)}` : names.join("");
}

/** The line under the reseller's name, or null when they follow the business's days. */
export function resellerDaysLabel(
  reseller: Pick<ResellerView, "deliveryDays">,
  business: Pick<BusinessView, "deliveryDays">,
): string | null {
  const own = reseller.deliveryDays ?? [];
  if (own.length === 0) return null;
  const common = own.filter((day) => business.deliveryDays.includes(day));
  return common.length ? `Delivered ${dayNames(common)}` : "Follows your delivery days";
}

/** The ticked days among those the business delivers on, ascending; none ticked clears them. */
export function readDaysChoice(data: FormData, business: Pick<BusinessView, "deliveryDays">): { deliveryDays: number[] } {
  const ticked = new Set(data.getAll("deliveryDays").map(String));
  return { deliveryDays: WEEKDAYS.map(({ day }) => day).filter((day) => ticked.has(String(day)) && business.deliveryDays.includes(day)) };
}

/** The reseller as the list holds it, with only the days taken from the API's answer. */
export function withDeliveryDays(reseller: ResellerView, answer: Pick<ResellerView, "deliveryDays">): ResellerView {
  return { ...reseller, deliveryDays: answer.deliveryDays ?? [] };
}

/** A refused save: a message for the days, or a toast, or nothing (a 401 is already on its way to sign-in). */
export function saveDaysFailure(error: unknown): { field?: string; toast?: string } {
  const field = hasStatus(error, 422) ? fieldErrors(error)?.deliveryDays : undefined;
  if (field) return { field };
  if (hasStatus(error, 404)) return { toast: "This reseller no longer exists." };
  const message = unexpectedFailure(error);
  return message ? { toast: message } : {};
}

/** The toast after the days are saved. */
export function daysSavedMessage(reseller: Pick<ResellerView, "name">, days: number[]): string {
  return days.length ? `${reseller.name} is now delivered ${dayNames(days)}` : `${reseller.name} now follows your delivery days`;
}
