import type { NotificationSettingView } from "../api-types";
import type { Verbs } from "./api";
import { hasStatus, TRY_AGAIN } from "./errors";
import type { Get } from "./paging";

// The member's own email about notifications (plan PI19, ADR 0028). The address is the one they sign in with: it is
// put in no web address, title, toast or log, so nothing here but emailSwitch takes it.

const SETTINGS = "/notifications/settings";

/** Throws when the answer was cut off: a switch is never drawn from a guess. */
function settingOf(body: Partial<NotificationSettingView> | undefined): NotificationSettingView {
  const { email, emailAvailable } = body ?? {};
  if (typeof email !== "boolean" || typeof emailAvailable !== "boolean") throw new Error("The email setting was cut off");
  return { email, emailAvailable };
}

export async function readEmailSetting(get: Get): Promise<NotificationSettingView> {
  return settingOf(await get(SETTINGS));
}

const NO_ADDRESS = "county has no email address for you, so no email can reach you. It takes the address from Google when you sign in.";
/** The limit of a business, which is the only one a member is told of (decision SF8). */
const LIMIT = "At most 100 emails a day go out for the whole business. Everything always shows in this list.";

/** How the switch stands, and the lines under it. */
export function emailSwitch({ email, emailAvailable }: NotificationSettingView, address: string | null): { checked: boolean; disabled: boolean; notes: string[] } {
  if (!emailAvailable) return { checked: email, disabled: !email, notes: [`Email is not set up on this server, so ${email ? "nothing is sent" : "it cannot be turned on"}.`] };
  return { checked: email, disabled: false, notes: [address ? `Emails go to ${address}, the Google account you sign in with.` : NO_ADDRESS, LIMIT] };
}

export type EmailSaved = { kind: "saved"; setting: NotificationSettingView } | { kind: "refused"; message: string | null; readAgain: boolean };

/** Turns it on or off. A refusal has no message when it is on its way to sign-in. */
export async function saveEmail(api: Pick<Verbs, "put">, email: boolean): Promise<EmailSaved> {
  try {
    return { kind: "saved", setting: settingOf(await api.put(SETTINGS, { email })) };
  } catch (error) {
    if (hasStatus(error, 401)) return { kind: "refused", message: null, readAgain: false };
    // The API says that the server sends none; a gateway's 503 has no words.
    if (hasStatus(error, 503)) return { kind: "refused", message: error.problem.detail ?? TRY_AGAIN, readAgain: true };
    return { kind: "refused", message: TRY_AGAIN, readAgain: false };
  }
}

/** What stands in the place of the switch when its read fails, or null for a 401, which is on its way to sign-in. */
export function emailFailure(error: unknown): string | null {
  if (hasStatus(error, 401)) return null;
  return hasStatus(error, 404) ? "Email is not available yet. Reload and try again." : "Could not load your email setting, try again";
}
