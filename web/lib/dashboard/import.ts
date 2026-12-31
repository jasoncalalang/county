// The owner's import of products or resellers from a CSV file (plan PI8). The browser reads the
// file and names every bad line; the API takes typed rows and checks them again.
import type { ProductInput, UnitView } from "../api-types";
import { decodeCsv, MAX_BYTES, TOO_LARGE } from "../csv/decode";
import { readCsv, type CsvRecord } from "../csv/read";
import { parseQuantity } from "../quantity";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";
import { readPrice } from "./price";
import { validateProductName, validateProductPrice } from "./product-form";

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

/** One line's cells by column, empty for a column the file does not have. */
type Cells = (column: string) => string;
/** A line's row, or the message for each column that does not check. */
type RowRead<T> = { row: T } | { errors: Record<string, string> };

const HEADER: Record<ImportKind, string[]> = { products: ["name", "unit", "price", "minimum"], resellers: ["name", "mobile"] };
const OPTIONAL = "minimum";
const COLUMNS_MESSAGE: Record<ImportKind, string> = {
  products: `Name these columns on the first line, once each: ${HEADER.products.join(", ")} (${OPTIONAL} may be left out)`,
  resellers: `Name these columns on the first line, once each: ${HEADER.resellers.join(", ")}`,
};
const EXAMPLE: Record<ImportKind, string[]> = {
  products: ["Hamonado", "pack", "120.00", "5"],
  resellers: ["Aling Rosa", "0917 123 4567"],
};
/** The API's fields of a row, and the column each is in the file. */
const FIELD_COLUMN = new Map([
  ["name", "Name"],
  ["unitId", "Unit"],
  // As an API release from before units names it.
  ["unit", "Unit"],
  ["price", "Price"],
  ["minOrderQuantity", "Minimum"],
  ["mobile", "Mobile"],
]);

export function readProductRows(text: string, units: UnitView[]): FileRead<ProductInput> {
  const active = units.filter((unit) => unit.active);
  return readRows(text, "products", (cell) => readProduct(cell, active));
}
export const readResellerRows = (text: string): FileRead<ResellerRow> => readRows(text, "resellers", readReseller);

function readRows<T>(text: string, kind: ImportKind, readRow: (cells: Cells) => RowRead<T>): FileRead<T> {
  const refused = (message: string): FileRead<T> => ({ ok: false, count: 0, message, errors: [] });
  const file = readCsv(text);
  if ("error" in file) return refused(file.error);
  const [first, ...records] = file.records;
  const header = first?.cells.map((cell) => cell.trim().toLowerCase()) ?? [];
  if (!namesColumns(header, HEADER[kind])) return refused(COLUMNS_MESSAGE[kind]);
  if (!records.length) return refused("The file has no rows under its first line");

  const rows: T[] = [];
  const errors: LineError[] = [];
  for (const record of records) {
    const read = readRecord(record, header, readRow);
    if ("row" in read) rows.push(read.row);
    else errors.push(...read.errors);
  }
  if (errors.length) return { ok: false, count: records.length, errors };
  return { ok: true, rows, lines: records.map((record) => record.line) };
}

/** Whether the first line has every column once, but for the optional one, and nothing else. */
function namesColumns(header: string[], columns: string[]): boolean {
  return (
    new Set(header).size === header.length &&
    header.every((name) => columns.includes(name)) &&
    columns.every((column) => column === OPTIONAL || header.includes(column))
  );
}

function readRecord<T>({ line, cells }: CsvRecord, header: string[], readRow: (cells: Cells) => RowRead<T>): { row: T } | { errors: LineError[] } {
  if (cells.length > header.length) {
    return { errors: [{ line, message: "More cells than the first line: put a value that has a comma in double quotes" }] };
  }
  const read = readRow((column) => cells[header.indexOf(column)]?.trim() ?? "");
  if ("row" in read) return read;
  return { errors: Object.entries(read.errors).map(([column, message]) => ({ line, column, message })) };
}

/** The one unit a cell names, ignoring case, or undefined for none and for two that differ only by case. */
function unitNamed(cell: string, units: UnitView[]): UnitView | undefined {
  const named = units.filter((unit) => unit.name.toLowerCase() === cell.toLowerCase());
  return named.length === 1 ? named[0] : undefined;
}

function readProduct(cell: Cells, units: UnitView[]): RowRead<ProductInput> {
  const name = cell("name");
  const unit = unitNamed(cell("unit"), units);
  const price = readPrice(cell("price"));
  const minimum = parseQuantity(cell("minimum"), unit?.fractional);
  const errors: Record<string, string> = {};
  const nameError = validateProductName(name);
  if (nameError) errors.Name = nameError;
  if (!unit) errors.Unit = `Use one of your units: ${units.map((known) => known.name).join(", ")}`;
  const priceError = validateProductPrice(cell("price"));
  if (priceError) errors.Price = priceError;
  // Without its unit a minimum cannot be judged: 1.5 is right only for one that takes fractions.
  if (unit && "error" in minimum) errors.Minimum = minimum.error;
  if (!unit || price === null || "error" in minimum || nameError) return { errors };
  return { row: { name, unitId: unit.id, price, active: true, minOrderQuantity: minimum.quantity ?? 0 } };
}

function readReseller(cell: Cells): RowRead<ResellerRow> {
  const row = { name: cell("name"), mobile: cell("mobile") };
  const errors: Record<string, string> = {};
  const nameError = validateProductName(row.name);
  if (nameError) errors.Name = nameError;
  if (!row.mobile) errors.Mobile = "Enter a Philippine mobile number";
  return nameError || !row.mobile ? { errors } : { row };
}

/** One key for the file, so that a second try after a lost answer creates nothing twice. */
export function newDraft<T>(read: { rows: T[]; lines: number[] }, newKey: () => string): Draft<T> {
  return { key: newKey(), rows: read.rows, lines: read.lines };
}

/** What the screen holds of a chosen file: its rows to import, or everything wrong with it. */
export interface ChosenFile {
  count: number;
  /** Null while a line is wrong or the file cannot be read. */
  draft: Draft<ProductInput | ResellerRow> | null;
  errors: LineError[];
  message?: string;
}

const READERS: Record<ImportKind, (text: string, units: UnitView[]) => FileRead<ProductInput | ResellerRow>> = { products: readProductRows, resellers: readResellerRows };

/** Reads a chosen file; one of products names these units. */
export async function readImportFile(file: Pick<File, "size" | "arrayBuffer">, kind: ImportKind, newKey: () => string, units: UnitView[] = []): Promise<ChosenFile> {
  const refused = (message: string): ChosenFile => ({ count: 0, draft: null, errors: [], message });
  if (file.size > MAX_BYTES) return refused(TOO_LARGE);
  const bytes = await file.arrayBuffer().catch(() => null);
  if (!bytes) return refused("Could not read the file, choose it again");
  const decoded = decodeCsv(new Uint8Array(bytes));
  if ("error" in decoded) return refused(decoded.error);
  const read = READERS[kind](decoded.text, units);
  if (read.ok) return { count: read.rows.length, draft: newDraft(read, newKey), errors: [] };
  return { count: read.count, draft: null, errors: read.errors, ...(read.message ? { message: read.message } : {}) };
}

/**
 * The file once another branch is chosen for it, which is another import: its first key may already
 * have created the rows elsewhere, and would only answer that it did.
 */
export function forAnotherBranch(chosen: ChosenFile, newKey: () => string): ChosenFile {
  return chosen.draft ? { ...chosen, draft: { ...chosen.draft, key: newKey() }, message: undefined } : chosen;
}

/** One section's reads of the files chosen in it. */
export interface ImportReader {
  /** The file as read, or null when it was dropped, or another was chosen, before the read ended. */
  read: (file: Pick<File, "size" | "arrayBuffer">, units?: UnitView[]) => Promise<ChosenFile | null>;
  /** Drops the file whose read is still under way. */
  forget: () => void;
}

/** Only the file chosen last counts: a slow read must not replace it when it ends. */
export function importReader(kind: ImportKind, newKey: () => string): ImportReader {
  let latest = 0;
  return {
    async read(file, units) {
      const mine = ++latest;
      const chosen = await readImportFile(file, kind, newKey, units);
      return mine === latest ? chosen : null;
    },
    forget() {
      latest += 1;
    },
  };
}

/** The file after the API refused the import: the lines it named, else what to say. */
export function refusedImport(chosen: ChosenFile, error: unknown): ChosenFile {
  const { count, draft } = chosen;
  const fields = fieldErrors(error);
  if (fields && draft) {
    const named = importErrors(fields, draft.lines);
    return { count, draft: named.errors.length ? null : draft, ...named };
  }
  const message = importFailure(error);
  return { count, draft, errors: [], ...(message ? { message } : {}) };
}

export const importPath = (kind: ImportKind): string => `/imports/${kind}`;

/** `at` is where resellers are put: products are at no branch. */
export function importBody<T>(draft: Draft<T>, at: { branchId?: number } = {}): { idempotencyKey: string; branchId?: number; rows: T[] } {
  return { idempotencyKey: draft.key, ...at, rows: draft.rows };
}

/** The API's field messages as the file's lines and columns; any other is about the whole file. */
export function importErrors(fields: Record<string, string>, lines: number[]): { errors: LineError[]; message?: string } {
  const errors: LineError[] = [];
  let message: string | undefined;
  for (const [field, text] of Object.entries(fields)) {
    const [, row, name] = /^rows\[(\d+)\]\.(\w+)$/.exec(field) ?? [];
    const line = lines[Number(row)];
    const column = FIELD_COLUMN.get(name);
    if (line && column) errors.push({ line, column, message: text });
    else message ??= text;
  }
  const order = [...FIELD_COLUMN.values()];
  errors.sort((a, b) => a.line - b.line || order.indexOf(a.column ?? "") - order.indexOf(b.column ?? ""));
  return message === undefined ? { errors } : { errors, message };
}

/** What to say when an import fails with no line to name, or null when already on the way to sign-in. */
export function importFailure(error: unknown): string | null {
  if (hasStatus(error, 401, 403)) return unexpectedFailure(error);
  if (hasStatus(error, 409)) return "A row was added somewhere else just now. Import again to see which";
  if (hasStatus(error, 413)) return TOO_LARGE;
  return "Could not import, try again";
}

export function errorLabel({ line, column }: LineError): string {
  return column ? `Line ${line}, ${column}` : `Line ${line}`;
}

const counted = (count: number, plural: string): string => `${count} ${count === 1 ? plural.slice(0, -1) : plural}`;

export const rowCount = (count: number): string => counted(count, "rows");
export const importedMessage = (kind: ImportKind, created: number): string => `Imported ${counted(created, kind)}`;

/** The columns and one example row. The byte order mark makes a spreadsheet read and save UTF-8. */
export function templateCsv(kind: ImportKind): string {
  return `\uFEFF${HEADER[kind].join(",")}\r\n${EXAMPLE[kind].join(",")}\r\n`;
}

export const templateFilename = (kind: ImportKind): string => `county-${kind}-template.csv`;
