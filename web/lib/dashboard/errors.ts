import { ApiError } from "./api";

/** Whether the API refused with one of these statuses. Anything else thrown is not a refusal. */
export function hasStatus(error: unknown, ...statuses: number[]): boolean {
  return error instanceof ApiError && statuses.includes(error.status);
}

/** The API's field messages, when it named at least one field. */
export function fieldErrors(error: unknown): Record<string, string> | null {
  return error instanceof ApiError && Object.keys(error.fields).length ? error.fields : null;
}
