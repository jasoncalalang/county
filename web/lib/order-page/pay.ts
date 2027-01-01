// Paying an order online from its reseller's link (plan PI17).
import type { Fetch } from "./api";

// eslint-disable-next-line @typescript-eslint/no-unused-vars
export async function payOnline(token: string, rawId: string, fetchImpl?: Fetch): Promise<Response> {
  throw new Error("not implemented");
}

export function paymentReturn(): Response {
  throw new Error("not implemented");
}
