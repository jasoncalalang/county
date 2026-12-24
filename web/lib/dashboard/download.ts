"use client";
// A file the owner downloads from the API (plan PI8): a fetch with the bearer token, never a link,
// so no address carries a token.
import type { Transport } from "./api";

/** The file at `path` as a blob, or an ApiError. */
export async function downloadFile(transport: Transport, token: string | undefined, path: string): Promise<Blob> {
  void transport;
  void token;
  void path;
  throw new Error("not implemented");
}
