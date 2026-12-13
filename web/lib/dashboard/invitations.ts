// The invitations a signed-in person can accept (GET /invitations). An API release from before
// staff answers 404 for it, and the set-up screen then shows no cards.
import type { OpenInvitationView } from "../api-types";
import { hasStatus } from "./errors";
import type { Get } from "./paging";

/** The open invitations for the caller's verified address, or none on a 404. Any other failure is thrown. */
export async function loadInvitations(get: Get): Promise<OpenInvitationView[]> {
  try {
    return await get<OpenInvitationView[]>("/invitations");
  } catch (error) {
    if (hasStatus(error, 404)) return [];
    throw error;
  }
}

/** What the set-up screen does after a refused Join. */
export interface JoinFailure {
  /** The person already belongs to a business: Orders is where they go. */
  goToOrders: boolean;
  /** What to say, or null for nothing (a 401 is already on its way to sign-in). */
  message: string | null;
  /** The invitation is not open any more: its card goes. */
  gone: boolean;
}

export function joinFailure(error: unknown): JoinFailure {
  if (hasStatus(error, 409)) return { goToOrders: true, message: null, gone: false };
  if (hasStatus(error, 404)) return { goToOrders: false, message: "This invitation is no longer open", gone: true };
  if (hasStatus(error, 401)) return { goToOrders: false, message: null, gone: false };
  return { goToOrders: false, message: "Could not join, try again", gone: false };
}
