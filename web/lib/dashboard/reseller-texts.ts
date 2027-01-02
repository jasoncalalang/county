import type { ResellerView } from "../api-types";
import type { Verbs } from "./api";
import { unexpectedFailure } from "./errors";
import { afterAction } from "./resellers";

// Texts to one reseller (plan PI19): the line under their name, who may turn them on or stop them, and what came of it.

export type TextsAction = "start" | "stop";

/** The line under a reseller's name, or null when they get no texts. */
export const textsLine = ({ sms }: Pick<ResellerView, "sms">): string | null => (sms ? "Texts on" : null);

/** What this member can do about it: the owner turns texts on, and every member can stop them. Nothing where the API has none. */
export function textsAction({ sms }: Pick<ResellerView, "sms">, owner: boolean): TextsAction | null {
  if (sms) return "stop";
  return owner && sms === false ? "start" : null;
}

/** What a press came to. A refusal has no message when the screen is on its way to sign-in. */
export type TextsSave = { kind: "saved"; reseller: ResellerView; message: string } | { kind: "refused"; message: string | null };

const DONE: Record<TextsAction, string> = { start: "Texts turned on for", stop: "Texts stopped for" };

export async function setTexts(api: Pick<Verbs, "post">, reseller: ResellerView, action: TextsAction): Promise<TextsSave> {
  try {
    const answer = await api.post<ResellerView>(`/resellers/${reseller.id}/sms/${action}`);
    return { kind: "saved", reseller: afterAction(reseller, answer), message: `${DONE[action]} ${reseller.name}` };
  } catch (error) {
    return { kind: "refused", message: unexpectedFailure(error) };
  }
}
