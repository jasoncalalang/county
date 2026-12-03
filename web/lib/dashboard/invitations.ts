import type { OpenInvitationView } from "../api-types";
import type { Get } from "./paging";

export async function loadInvitations(_get: Get): Promise<OpenInvitationView[]> {
  throw new Error("not built");
}
