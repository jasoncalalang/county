// Reads a file's bytes as the UTF-8 text they must be (plan PI8, A24).

export type CsvDecoded = { text: string } | { error: string };

export function decodeCsv(bytes: Uint8Array): CsvDecoded {
  throw new Error(`not implemented: ${bytes.length}`);
}
