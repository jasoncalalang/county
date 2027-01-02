import type { SmsInput, SmsView } from "../api-types";
import type { Verbs } from "./api";
import type { Get } from "./paging";

// Texts to resellers (plan PI19, ADR 0028): the business's Semaphore account on Settings.

export type SmsErrors = { apiKey?: string; senderName?: string; form?: string };
export type SmsSave = { kind: "saved"; connection: SmsView } | { kind: "refused"; errors: SmsErrors };

export function apiKeyProblem(typed: string): string | null {
  throw new Error(`not implemented: ${typed.length}`);
}
export function senderNameProblem(typed: string): string | null {
  throw new Error(`not implemented: ${typed.length}`);
}
export function readSmsForm(form: FormData): { input: SmsInput | null; errors: SmsErrors } {
  throw new Error(`not implemented: ${[...form.keys()].length}`);
}
export const SMS_NOTES: string[] = [];
export function smsText(view: SmsView): string {
  throw new Error(`not implemented: ${view.connected}`);
}
export async function readSms(get: Get): Promise<SmsView> {
  throw new Error(`not implemented: ${get.name}`);
}
export function smsFailure(error: unknown): string | null {
  throw new Error(`not implemented: ${typeof error}`);
}
export async function connectSms(api: Pick<Verbs, "put">, input: SmsInput): Promise<SmsSave> {
  throw new Error(`not implemented: ${typeof api}, ${Object.keys(input).length}`);
}
export async function disconnectSms(api: Pick<Verbs, "delete">): Promise<SmsSave> {
  throw new Error(`not implemented: ${typeof api}`);
}
