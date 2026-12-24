// Reads a file's bytes as the UTF-8 text they must be (plan PI8, A24).

export type CsvDecoded = { text: string } | { error: string };

/** The largest file, in bytes; the API takes no request over 1 MB either. */
export const MAX_BYTES = 1_000_000;
export const TOO_LARGE = "The file is larger than 1 MB";

/** The file's text without its byte order mark. A guess at another encoding would garble names. */
export function decodeCsv(bytes: Uint8Array): CsvDecoded {
  if (bytes.length > MAX_BYTES) return { error: TOO_LARGE };
  try {
    return { text: new TextDecoder("utf-8", { fatal: true }).decode(bytes) };
  } catch {
    return { error: "Save the file as CSV UTF-8 (Comma delimited) and try again" };
  }
}
