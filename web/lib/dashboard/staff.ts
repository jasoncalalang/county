import type { InvitationInput, StaffInvitationView } from "../api-types";

export type InviteErrors = { email?: string; form?: string };

export const INVITE_ADDRESS_MESSAGE = "";
export const removeWarning = "";

export function readInviteForm(_data: FormData): { ok: true; input: InvitationInput } | { ok: false; errors: InviteErrors } {
  throw new Error("not built");
}

export type InvitationState = "pending" | "expired";

export function invitationState(_invitation: Pick<StaffInvitationView, "expiresAt">, _now: Date): InvitationState {
  throw new Error("not built");
}

export function inviteHint(_origin: string, _email: string): string {
  throw new Error("not built");
}

export function inviteFailure(_error: unknown): InviteErrors {
  throw new Error("not built");
}
