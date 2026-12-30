import { ApiError } from "./api";

/** Whether the API refused with one of these statuses. Anything else thrown is not a refusal. */
export function hasStatus(error: unknown, ...statuses: number[]): error is ApiError {
  return error instanceof ApiError && statuses.includes(error.status);
}

/** Whether it is not known what a request did: no answer came, not all of it, or the server failed. */
export function isUnanswered(error: unknown): boolean {
  return !(error instanceof ApiError) || error.status >= 500;
}

export const TRY_AGAIN = "Could not save, try again";
export const OWNER_ONLY = "Only the owner can do this";

/**
 * What to say about a refusal the screen has no words for: nothing for a 401 (already on its way
 * to sign-in), that only the owner may for a 403, else try again.
 */
export function unexpectedFailure(error: unknown): string | null {
  if (hasStatus(error, 401)) return null;
  return hasStatus(error, 403) ? OWNER_ONLY : TRY_AGAIN;
}

/** The API's field messages, when it named at least one field. */
export function fieldErrors(error: unknown): Record<string, string> | null {
  return error instanceof ApiError && Object.keys(error.fields).length ? error.fields : null;
}
