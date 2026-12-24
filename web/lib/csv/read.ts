// Reads a CSV file's text (plan PI8): RFC 4180, bounded. The browser has no reader of its own.

/** One record of the file: the line it starts on, counting from 1, and its cells as written. */
export interface CsvRecord {
  line: number;
  cells: string[];
}

export type CsvRead = { records: CsvRecord[] } | { error: string };

export function readCsv(text: string): CsvRead {
  throw new Error(`not implemented: ${text.length}`);
}
