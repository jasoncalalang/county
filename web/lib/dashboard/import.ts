// The owner's import of products or resellers from a CSV file (plan PI8). The browser reads the
// file and names every bad line; the API takes typed rows and checks them again.
import type { ProductInput } from "../api-types";

export type ImportKind = "products" | "resellers";

/** A reseller's row: the number as typed, for the API to judge. */
export interface ResellerRow {
  name: string;
  mobile: string;
}

/** What is wrong on a line of the file, and in which column when it is one cell. */
export interface LineError {
  line: number;
  column?: string;
  message: string;
}

/** A file's rows with the line each is on, or everything to correct: the file itself, or its lines. */
export type FileRead<T> =
  | { ok: true; rows: T[]; lines: number[] }
  | { ok: false; count: number; message?: string; errors: LineError[] };

/** A file ready to import: its rows and the one key every attempt to import it sends. */
export interface Draft<T> {
  key: string;
  rows: T[];
  lines: number[];
}

const stub = (...args: unknown[]): never => {
  throw new Error(`not implemented: ${args.length}`);
};

export const readProductRows = (text: string): FileRead<ProductInput> => stub(text);
export const readResellerRows = (text: string): FileRead<ResellerRow> => stub(text);
export const newDraft = <T>(read: { rows: T[]; lines: number[] }, newKey: () => string): Draft<T> => stub(read, newKey);
export const importPath = (kind: ImportKind): string => stub(kind);
export const importBody = <T>(draft: Draft<T>): { idempotencyKey: string; rows: T[] } => stub(draft);
export const importErrors = (fields: Record<string, string>, lines: number[]): { errors: LineError[]; message?: string } => stub(fields, lines);
export const importFailure = (error: unknown): string | null => stub(error);
export const errorLabel = (error: LineError): string => stub(error);
export const rowCount = (count: number): string => stub(count);
export const importedMessage = (kind: ImportKind, created: number): string => stub(kind, created);
export const templateCsv = (kind: ImportKind): string => stub(kind);
export const templateFilename = (kind: ImportKind): string => stub(kind);
