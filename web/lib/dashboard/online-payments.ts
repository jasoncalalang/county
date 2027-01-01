import type { OnlinePaymentsView } from "../api-types";
import type { Verbs } from "./api";
import type { Get } from "./paging";

// Online payments on Settings (plan PI17): the business's PayMongo account.

const notYet = () => new Error("not implemented");

/** What a press of "Connect", "Replace key" or "Disconnect" came to. */
export type ConnectionSave = { kind: "saved"; connection: OnlinePaymentsView } | { kind: "refused"; errors: { secretKey?: string; form?: string } };

// eslint-disable-next-line @typescript-eslint/no-unused-vars
export function keyProblem(typed: string): string | null {
  throw notYet();
}

// eslint-disable-next-line @typescript-eslint/no-unused-vars
export function connectionText(connection: OnlinePaymentsView): string {
  throw notYet();
}

// eslint-disable-next-line @typescript-eslint/no-unused-vars
export function connectionNotes(connection: Pick<OnlinePaymentsView, "state">): string[] {
  throw notYet();
}

// eslint-disable-next-line @typescript-eslint/no-unused-vars
export async function readConnection(get: Get): Promise<OnlinePaymentsView> {
  throw notYet();
}

// eslint-disable-next-line @typescript-eslint/no-unused-vars
export function connectionFailure(error: unknown): string | null {
  throw notYet();
}

// eslint-disable-next-line @typescript-eslint/no-unused-vars
export async function connect(api: Pick<Verbs, "put">, secretKey: string): Promise<ConnectionSave> {
  throw notYet();
}

// eslint-disable-next-line @typescript-eslint/no-unused-vars
export async function disconnect(api: Pick<Verbs, "delete">): Promise<ConnectionSave> {
  throw notYet();
}
