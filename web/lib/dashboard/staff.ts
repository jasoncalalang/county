import type { InvitationInput, StaffInvitationView, StaffMemberView } from "../api-types";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";

export type InviteErrors = { email?: string; form?: string };

/** Said for every address that does not check, and never repeats what was typed. */
export const INVITE_ADDRESS_MESSAGE = "Enter an email address such as maria@gmail.com";

/** What the owner is told before removing someone: their links are bearer credentials, and an invitation to another address of theirs stays open (ADR 0022). */
export const removeWarning =
  "Their access ends now. Links they saw still work until you reissue them. Cancel any invitation still open for them.";

// The API's own form: plain ASCII, 1 to 64 characters before one @, a dotted domain, 254 in all.
const ADDRESS = /^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$/;
const ADDRESS_MAX = 254;

/** Whether the API takes this as a person's address. */
export const isAddress = (text: string): boolean => text.length <= ADDRESS_MAX && ADDRESS.test(text);

/** Reads the invite form into a request, or the message for the address. The API folds the case. */
export function readInviteForm(data: FormData): { ok: true; input: InvitationInput } | { ok: false; errors: InviteErrors } {
  const email = String(data.get("email") ?? "").trim();
  if (!isAddress(email)) return { ok: false, errors: { email: INVITE_ADDRESS_MESSAGE } };
  return { ok: true, input: { email } };
}

export type InvitationState = "pending" | "expired";

/** An invitation is expired at its instant, as the API counts it. */
export function invitationState(invitation: Pick<StaffInvitationView, "expiresAt">, now: Date): InvitationState {
  return Date.parse(invitation.expiresAt) <= now.getTime() ? "expired" : "pending";
}

/** The line the owner sends to the person they invited. */
export function inviteHint(origin: string, email: string): string {
  return `Ask them to open ${origin} and sign in with Google as ${email}. The invitation lasts 7 days.`;
}

/** The messages for a refused invitation: under the address if the API named it, else for the form. */
export function inviteFailure(error: unknown): InviteErrors {
  const fields = fieldErrors(error);
  if (fields) return { email: fields.email, form: fields.body };
  // The limit of 50 is a 409 whose message says so.
  if (hasStatus(error, 409)) return { form: error.message };
  return { form: unexpectedFailure(error) ?? undefined };
}

/** What to call a member on the screen: their display name, else their address, else a plain word. */
export function memberName(member: Pick<StaffMemberView, "displayName" | "email">): string {
  return member.displayName?.trim() || member.email?.trim() || "Staff member";
}
