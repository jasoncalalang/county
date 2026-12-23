import type { BusinessView, ResellerView } from "../api-types";

// A reseller's own delivery days (plan PI7): the line under their name, the owner's dialog, and
// what the list keeps from the API's answer.

/** The line under the reseller's name, or null when they follow the business's days. */
export function resellerDaysLabel(
  reseller: Pick<ResellerView, "deliveryDays">,
  business: Pick<BusinessView, "deliveryDays">,
): string | null {
  throw new Error("not implemented");
}

/** The ticked days among those the business delivers on, ascending; none ticked clears them. */
export function readDaysChoice(data: FormData, business: Pick<BusinessView, "deliveryDays">): { deliveryDays: number[] } {
  throw new Error("not implemented");
}

/** The reseller as the list holds it, with only the days taken from the API's answer. */
export function withDeliveryDays(reseller: ResellerView, answer: Pick<ResellerView, "deliveryDays">): ResellerView {
  throw new Error("not implemented");
}

/** A refused save: a message for the days, or a toast, or nothing (a 401 is already on its way to sign-in). */
export function saveDaysFailure(error: unknown): { field?: string; toast?: string } {
  throw new Error("not implemented");
}

/** The toast after the days are saved. */
export function daysSavedMessage(reseller: Pick<ResellerView, "name">, days: number[]): string {
  throw new Error("not implemented");
}
