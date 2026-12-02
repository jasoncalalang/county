import type { BusinessView, OrderWindowInput } from "../api-types";

export type OrderWindowErrors = Partial<Record<"start" | "end" | "restrictedDays", string>>;

/** Reads the ordering-hours form into a request, or the API's messages for the fields that do not check. */
export function readOrderWindowForm(data: FormData): { input: OrderWindowInput; errors: OrderWindowErrors } {
  void data;
  throw new Error("Not built yet");
}

/** The saved window in one line, for the Settings screen. */
export function orderWindowSummary(
  business: Pick<BusinessView, "orderWindowStart" | "orderWindowEnd" | "restrictedDays">,
): string {
  void business;
  throw new Error("Not built yet");
}
