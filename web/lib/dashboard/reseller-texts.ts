import type { ResellerView } from "../api-types";
import type { Verbs } from "./api";

// Texts to one reseller (plan PI19): the line under their name, who may turn them on or stop them, and what came of it.

export type TextsAction = "start" | "stop";

/** The line under a reseller's name, or null when they get no texts. */
export function textsLine(reseller: Pick<ResellerView, "sms">): string | null {
  throw new Error(`not implemented: ${reseller.sms}`);
}

/** What this member can do about it: the owner turns texts on, and every member can stop them. */
export function textsAction(reseller: Pick<ResellerView, "sms">, owner: boolean): TextsAction | null {
  throw new Error(`not implemented: ${reseller.sms} ${owner}`);
}

/** What a press came to. A refusal has no message when the screen is on its way to sign-in. */
export type TextsSave = { kind: "saved"; reseller: ResellerView; message: string } | { kind: "refused"; message: string | null };

export async function setTexts(_api: Pick<Verbs, "post">, reseller: ResellerView, action: TextsAction): Promise<TextsSave> {
  throw new Error(`not implemented: ${action} ${reseller.id}`);
}
