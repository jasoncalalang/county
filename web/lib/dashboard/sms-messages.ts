import type { SmsMessageView } from "../api-types";

// The list of texts to resellers (plan PI19): what each was about and what became of it. A newer API may name what has
// no words here, and nothing is made up for it.

const KINDS: Record<SmsMessageView["kind"], string> = { confirmed: "Order confirmed", cancelled: "Order cancelled" };

/** What a text told the reseller. */
export const smsKindText = (kind: SmsMessageView["kind"]): string => (Object.hasOwn(KINDS, kind) ? KINDS[kind] : "About the order");

export interface SmsOutcome {
  word: string;
  sentence: string | null;
}

/** "Sent" is that Semaphore took it, and "Not known" that it may have gone: neither says more. */
const OUTCOMES: Record<Exclude<SmsMessageView["state"], "not_sent">, SmsOutcome> = {
  waiting: { word: "Waiting", sentence: "It goes out within a few minutes, or at 7:00 AM if it is night." },
  sent: { word: "Sent", sentence: null },
  failed: { word: "Failed", sentence: "Semaphore did not send it. county does not try again." },
  unknown: { word: "Not known", sentence: "Semaphore gave no clear answer. The reseller may or may not have this text. county does not send it again." },
};

const REASONS: Record<NonNullable<SmsMessageView["reason"]>, string> = {
  switched_off: "Texts were turned off for this reseller before it went out.",
  blocked: "The reseller was blocked before it went out.",
  not_connected: "No Semaphore account was connected when it was due.",
  overtaken: "The order changed again before it went out.",
  expired: "It waited more than 18 hours, which is too late to be of use.",
  limit: "The reseller already had 6 texts that day.",
  no_number: "The reseller's mobile number is not one a text can go to.",
  refused_text: "county held it back. The text was too long or could be taken for a link, which can come from the business name.",
};

/** What became of a text: one word, and a sentence where the word alone would be misread. */
export function smsOutcome({ state, reason }: Pick<SmsMessageView, "state" | "reason">): SmsOutcome {
  if (state === "not_sent") return { word: "Not sent", sentence: reason && Object.hasOwn(REASONS, reason) ? REASONS[reason] : null };
  return Object.hasOwn(OUTCOMES, state) ? OUTCOMES[state] : { word: "Not shown here", sentence: "Reload to see what became of it." };
}
