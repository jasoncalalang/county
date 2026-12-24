// Reads a file's bytes as the UTF-8 text they must be (plan PI8, A24).

export type CsvDecoded = { text: string } | { error: string };

/** The largest file, in bytes; the API takes no request over 1 MB either. */
const MAX_BYTES = 1_000_000;

/** The file's text without its byte order mark. A guess at another encoding would garble names. */
export function decodeCsv(bytes: Uint8Array): CsvDecoded {
  if (bytes.length > MAX_BYTES) return { error: "The file is larger than 1 MB" };
  try {
    return { text: new TextDecoder("utf-8", { fatal: true }).decode(bytes) };
  } catch {
    return { error: "Save the file as CSV UTF-8 (Comma delimited) and try again" };
  }
}
