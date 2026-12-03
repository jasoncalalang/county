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
