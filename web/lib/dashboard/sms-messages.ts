import type { SmsMessageView } from "../api-types";

// The list of texts to resellers (plan PI19): what each was about and what became of it.

/** What a text told the reseller. */
export function smsKindText(kind: SmsMessageView["kind"]): string {
  throw new Error(`not implemented: ${kind}`);
}

export interface SmsOutcome {
  word: string;
  sentence: string | null;
}

/** What became of a text: one word, and a sentence where the word alone would be misread. */
export function smsOutcome({ state, reason }: Pick<SmsMessageView, "state" | "reason">): SmsOutcome {
  throw new Error(`not implemented: ${state} ${reason}`);
}
