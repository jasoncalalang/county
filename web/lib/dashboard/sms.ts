import type { SmsInput, SmsView } from "../api-types";
import { formatLongDate, manilaDate } from "../format";
import type { Verbs } from "./api";
import { fieldErrors, hasStatus, TRY_AGAIN, unexpectedFailure } from "./errors";
import type { Get } from "./paging";

// Texts to resellers (plan PI19, ADR 0028): the business's Semaphore account on Settings. No message here repeats what
// was typed: an API key can spend the account's credits.

/** What an API of before texts answers. */
const NOT_THERE = "Text messages are not available yet. Reload and try again.";

const API_KEY = /^[A-Za-z0-9]{8,100}$/;
const SENDER_NAME = /^[A-Za-z0-9]{1,11}$/;

/** What is wrong with a typed key by its form, in the API's words, or null. */
export const apiKeyProblem = (typed: string): string | null => (API_KEY.test(typed) ? null : "Enter the API key as Semaphore shows it: letters and digits");

/** The same of a sender name. None is right too: the account has one of its own. */
export const senderNameProblem = (typed: string): string | null =>
  typed === "" || SENDER_NAME.test(typed) ? null : "Enter a sender name registered with Semaphore: up to 11 letters and digits";

export interface SmsErrors {
  apiKey?: string;
  senderName?: string;
  form?: string;
}

/** What to send, or a message for each field that is wrong. A key that was pasted often has spaces at its ends. */
export function readSmsForm(form: FormData): { input: SmsInput | null; errors: SmsErrors } {
  const typed = (name: string) => String(form.get(name) ?? "").trim();
  const [apiKey, senderName] = [typed("apiKey"), typed("senderName")];
  const errors: SmsErrors = {};
  const [ofKey, ofName] = [apiKeyProblem(apiKey), senderNameProblem(senderName)];
  if (ofKey) errors.apiKey = ofKey;
  if (ofName) errors.senderName = ofName;
  if (ofKey || ofName) return { input: null, errors };
  return { input: senderName ? { apiKey, senderName } : { apiKey }, errors };
}

/** What the owner is told before they give a key. */
export const SMS_NOTES = [
  "A reseller with texts on gets a text when you confirm or cancel their order. Nothing else is texted, and a text never has a link.",
  "Texts go from your business's own Semaphore account, and Semaphore charges that account for each one.",
  "Texts go out between 7:00 AM and 9:00 PM. One made later waits until morning. A reseller gets at most 6 a day.",
  "The API key can spend your Semaphore credits. county keeps it sealed and never shows it again.",
  "county cannot check your credits or your sender name. If either is wrong, texts show as failed or not known.",
];

/** How the account stands. */
export function smsText({ available, connected, senderName, connectedAt }: SmsView): string {
  if (!available) return "Text messages are not set up on this server, so no account can be connected.";
  if (!connected || !connectedAt) return "No Semaphore account is connected, so no texts go out. If you connected one before, connect it again.";
  return `Connected since ${formatLongDate(manilaDate(new Date(connectedAt)))}. Texts show as from ${senderName ?? "the account's own sender name"}.`;
}

const PATH = "/settings/sms";

/** Throws when the answer was cut off. */
function whole(connection: Partial<SmsView> | undefined): SmsView {
  if (typeof connection?.available !== "boolean" || typeof connection.connected !== "boolean") throw new Error("The answer does not hold the account");
  return connection as SmsView;
}

export const readSms = async (get: Get): Promise<SmsView> => whole(await get(PATH));

/** What to say when the account does not load, or null when the screen is on its way to sign-in. */
export function smsFailure(error: unknown): string | null {
  if (hasStatus(error, 404)) return NOT_THERE;
  return hasStatus(error, 401) ? null : "Could not load text messages, try again";
}

/** What a press of "Connect", "Replace key" or "Disconnect" came to. */
export type SmsSave = { kind: "saved"; connection: SmsView } | { kind: "refused"; errors: SmsErrors };

/** What is said of a refusal: nothing, when the screen is on its way to sign-in. */
function refusal(error: unknown): SmsErrors {
  const { apiKey, senderName } = fieldErrors(error) ?? {};
  if (apiKey || senderName) return { apiKey, senderName };
  if (hasStatus(error, 404)) return { form: NOT_THERE };
  // Semaphore did not answer, or this server keeps no keys: the API says which.
  if (hasStatus(error, 503)) return { form: error.problem.detail ?? TRY_AGAIN };
  const form = unexpectedFailure(error);
  return form ? { form } : {};
}

async function saved(save: () => Promise<SmsView>): Promise<SmsSave> {
  try {
    return { kind: "saved", connection: whole(await save()) };
  } catch (error) {
    return { kind: "refused", errors: refusal(error) };
  }
}

/** Connects the account the key is of, in the place of the one before. */
export const connectSms = (api: Pick<Verbs, "put">, input: SmsInput): Promise<SmsSave> => saved(() => api.put<SmsView>(PATH, input));

export const disconnectSms = (api: Pick<Verbs, "delete">): Promise<SmsSave> => saved(() => api.delete<SmsView>(PATH));
