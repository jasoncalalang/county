import type { NotificationSettingView } from "../api-types";
import type { Verbs } from "./api";
import type { Get } from "./paging";

// The member's own email about notifications (plan PI19, ADR 0028). The address is the one they sign in with: it is
// shown to them and goes nowhere else, so nothing here but emailSwitch takes it.

/** Throws when the answer was cut off: a switch is never drawn from a guess. */
export async function readEmailSetting(get: Get): Promise<NotificationSettingView> {
  throw new Error(`not implemented: ${typeof get}`);
}

/** How the switch stands, and the lines under it. */
export function emailSwitch({ email }: NotificationSettingView, address: string | null): { checked: boolean; disabled: boolean; notes: string[] } {
  throw new Error(`not implemented: ${email} ${typeof address}`);
}

export type EmailSaved = { kind: "saved"; setting: NotificationSettingView } | { kind: "refused"; message: string | null; readAgain: boolean };

/** Turns it on or off. A refusal has no message when it is on its way to sign-in. */
export async function saveEmail(api: Pick<Verbs, "put">, email: boolean): Promise<EmailSaved> {
  throw new Error(`not implemented: ${typeof api} ${email}`);
}

/** What stands in the place of the switch when its read fails, or null for a 401, which is on its way to sign-in. */
export function emailFailure(error: unknown): string | null {
  throw new Error(`not implemented: ${error}`);
}
