"use client";
// A file the owner downloads from the API (plan PI8): a fetch with the bearer token, never a link,
// so no address carries a token.
import { ApiError, sendApi, type Transport } from "./api";

/** The file at `path` as a blob, or an ApiError with the API's problem. */
export async function downloadFile(transport: Transport, token: string | undefined, path: string): Promise<Blob> {
  const response = await sendApi(transport, token, "GET", path, undefined, "text/csv");
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new ApiError({ status: response.status, ...body });
  }
  return response.blob();
}
