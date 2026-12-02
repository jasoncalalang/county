import { ApiError } from "./api";

/** Whether the API refused with one of these statuses. Anything else thrown is not a refusal. */
export function hasStatus(error: unknown, ...statuses: number[]): error is ApiError {
  return error instanceof ApiError && statuses.includes(error.status);
}

export const TRY_AGAIN = "Could not save, try again";

/** What to say about a refusal the screen has no words for: nothing for a 401 (already on its way to sign-in), else try again. */
export function unexpectedFailure(error: unknown): string | null {
  return hasStatus(error, 401) ? null : TRY_AGAIN;
}

/** The API's field messages, when it named at least one field. */
export function fieldErrors(error: unknown): Record<string, string> | null {
  return error instanceof ApiError && Object.keys(error.fields).length ? error.fields : null;
}
