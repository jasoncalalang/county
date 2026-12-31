import { hasStatus, TRY_AGAIN } from "./errors";

/** What a conflict does to a screen, by what it shows read again: never by the sentence of the refusal. */
export interface Conflict<S> {
  again: () => Promise<S>;
  /** Why there is nothing left to save. */
  over: (now: S) => string | null;
  /** What moved of the figures the screen showed. */
  moved: (now: S) => string | null;
  /** How the refusal's own sentence is said, when it is more than that. */
  rule?: (sentence: string) => string;
}

/** What a save came to. `S` is what the screen shows. */
export type Outcome<T, S> =
  | { kind: "saved"; result: T }
  | { kind: "over"; now: S; message: string }
  | { kind: "changed"; now: S; message: string }
  /** Refused, or it is not known what it did: of the save, or of the reading again after a conflict. */
  | { kind: "failed"; error: unknown };

/**
 * Sends a save. After a conflict what the screen shows is read again and that decides: whether there
 * is something left to save, then a figure that moved. When none did the refusal is a rule, and its
 * own sentence is said.
 */
export async function sendSave<T, S>(send: () => Promise<T>, { again, over, moved, rule = (sentence) => sentence }: Conflict<S>): Promise<Outcome<T, S>> {
  let sentence: string;
  try {
    return { kind: "saved", result: await send() };
  } catch (error) {
    if (!hasStatus(error, 409)) return { kind: "failed", error };
    sentence = error.problem.detail ?? TRY_AGAIN;
  }
  try {
    const now = await again();
    const ended = over(now);
    return ended ? { kind: "over", now, message: ended } : { kind: "changed", now, message: moved(now) ?? rule(sentence) };
  } catch (error) {
    return { kind: "failed", error };
  }
}
