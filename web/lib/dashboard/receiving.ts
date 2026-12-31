import type { LotCorrectionInput, PurchaseProgress, PurchaseReceiptInput, ReceivingLineView, ReceivingView } from "../api-types";
import type { Verbs } from "./api";
import { amountMessage, readAmount, type Read, type SaveKey } from "./stock-forms";

// Receiving what a supplier delivers (plan PI14): what is still to come, and the form of what came.

type Unkeyed<T> = Omit<T, "idempotencyKey">;

export const PROGRESS_LABEL: Record<PurchaseProgress, string> = {
  none: "Nothing came yet",
  partly: "Partly received",
  fully: "Fully received",
};

/** Three decimals: 0.3 less 0.1 is not 0.2 in binary. */
const three = (quantity: number): number => Math.round(quantity * 1000) / 1000;

type Progress = Pick<ReceivingLineView, "ordered" | "received" | "outstanding" | "baseUnitName">;

/** "100 of 250 kg received, 150 kg outstanding", or how much more came than was ordered. */
export function lineProgress({ ordered, received, outstanding, baseUnitName }: Progress): string {
  const came = `${received} of ${ordered} ${baseUnitName} received`;
  if (outstanding > 0) return `${came}, ${outstanding} ${baseUnitName} outstanding`;
  const more = three(received - ordered);
  return more > 0 ? `${came}, ${more} ${baseUnitName} more than ordered` : came;
}

/** Whether what came of it enters a lot. */
export const namesALot = ({ tracked, lotsTracked }: Pick<ReceivingLineView, "tracked" | "lotsTracked">): boolean => tracked && lotsTracked;

/** The unit a quantity is typed in: the one it was bought in, or the product's own. */
export type TypedIn = "bought" | "own";

type Units = Pick<ReceivingLineView, "unitName" | "contains" | "baseUnitName">;

export function unitsOf({ unitName, contains, baseUnitName }: Units): { unit: TypedIn; label: string }[] {
  const own = { unit: "own" as const, label: baseUnitName };
  return contains === 1 && unitName === baseUnitName ? [own] : [{ unit: "bought", label: unitName }, own];
}

/** What came of one line, as it is typed. */
export interface ArrivalRow {
  lineId: number;
  quantity: string;
  unit: TypedIn;
}

/** So much of the product's own unit as the unit it was bought in, or null when that has no such number. */
function asBought(own: number, { contains }: Units): number | null {
  const bought = three(own / contains);
  return three(bought * contains) === own ? bought : null;
}

/** What is typed in the product's own unit, or null for what is no quantity of it. */
function inOwn({ quantity, unit }: ArrivalRow, { contains, baseFractional }: ReceivingLineView): number | null {
  const typed = readAmount(quantity.trim(), unit === "bought" || baseFractional);
  if (typed === null || unit === "own") return typed;
  return readAmount(String((Math.round(typed * 1000) * contains) / 1000), baseFractional);
}

/** What the form starts with: what is outstanding, in the unit it was bought in when that is a whole number of them. */
export function arrivalRows({ lines }: Pick<ReceivingView, "lines">): ArrivalRow[] {
  return lines.map((line) => {
    const [{ unit }] = unitsOf(line);
    const bought = asBought(line.outstanding, line);
    if (unit === "bought" && Number.isInteger(bought)) return { lineId: line.id, unit, quantity: bought ? String(bought) : "" };
    return { lineId: line.id, unit: "own", quantity: line.outstanding ? String(line.outstanding) : "" };
  });
}

/** The same goods typed in the other unit; nothing when that has no such number. */
export function withUnit(row: ArrivalRow, line: ReceivingLineView, unit: TypedIn): ArrivalRow {
  if (row.unit === unit) return row;
  const own = inOwn(row, line);
  const quantity = own && (unit === "own" ? own : asBought(own, line));
  return { ...row, unit, quantity: quantity ? String(quantity) : "" };
}

/** "6 Sack = 150 kg", or null for nothing, for one unit and for what has no such number of the other. */
export function equals(row: ArrivalRow, line: ReceivingLineView): string | null {
  const own = inOwn(row, line);
  const bought = own && asBought(own, line);
  return bought && unitsOf(line).length > 1 ? `${bought} ${line.unitName} = ${own} ${line.baseUnitName}` : null;
}

/** Messages by the field they are under: those of a line by its id, and `form` for the rest. */
export interface ArrivalErrors {
  reference?: string;
  lines?: Record<number, { quantity?: string; code?: string; expiresOn?: string }>;
  form?: string;
}

/** What is typed beside the quantities. */
export interface ArrivedWith {
  reference: string;
  /** What names the lot of a line. */
  lotOf: (lineId: number) => Read<LotCorrectionInput>;
}

const MAX_REFERENCE = 40;

const isNothing = ({ quantity }: ArrivalRow): boolean => quantity.trim() === "" || Number(quantity) === 0;

function quantityMessage({ unit }: ArrivalRow, { baseFractional, baseUnitName }: ReceivingLineView): string {
  if (unit === "own") return amountMessage(baseFractional, baseFractional ? "0.001" : "1");
  return baseFractional
    ? `Enter a number with up to 3 decimals that comes to at most 9999999.999 ${baseUnitName}.`
    : `Enter what comes to a whole number of ${baseUnitName}, at most 9999999.`;
}

type LineErrors = NonNullable<ArrivalErrors["lines"]>[number];
type ArrivedLine = PurchaseReceiptInput["lines"][number];

/** What came of one line, with the lot it names where lots are on, or the messages for its fields. */
function readLine(row: ArrivalRow, line: ReceivingLineView, lotOf: ArrivedWith["lotOf"]): { ok: true; line: ArrivedLine } | { ok: false; errors: LineErrors } {
  const baseQuantity = inOwn(row, line);
  const lot = namesALot(line) ? lotOf(line.id) : null;
  if (baseQuantity && lot?.ok !== false) {
    const named = lot && { lotCode: lot.input.code, expiresOn: lot.input.expiresOn };
    return { ok: true, line: { lineId: line.id, baseQuantity, expectedReceived: line.received, ...named } };
  }
  return { ok: false, errors: { ...(!baseQuantity && { quantity: quantityMessage(row, line) }), ...(lot?.ok === false && lot.errors) } };
}

/** Reads the form into a request of the lines something came of, or the messages for the fields that do not check. */
export function readArrival(
  rows: ArrivalRow[],
  { lines }: Pick<ReceivingView, "lines">,
  { reference: typed, lotOf }: ArrivedWith,
): { ok: true; input: Unkeyed<PurchaseReceiptInput> } | { ok: false; errors: ArrivalErrors } {
  const errors: ArrivalErrors = {};
  const reference = typed.trim();
  if (reference.length > MAX_REFERENCE) errors.reference = `Use ${MAX_REFERENCE} characters or fewer.`;
  const came = lines.flatMap((line) => {
    const row = rows.find(({ lineId }) => lineId === line.id);
    if (!row || isNothing(row)) return [];
    const read = readLine(row, line, lotOf);
    if (read.ok) return [read.line];
    errors.lines = { ...errors.lines, [line.id]: read.errors };
    return [];
  });
  if (came.length === 0 && !errors.lines) errors.form = "Enter how much came of at least one item.";
  return Object.keys(errors).length ? { ok: false, errors } : { ok: true, input: { reference: reference || undefined, lines: came } };
}

const todo = (): never => {
  throw new Error("Not built");
};

/** What a press of Save came to. */
export type ReceiptSave =
  | { kind: "saved"; order: ReceivingView }
  /** A conflict: the form stays as typed and goes by the figures now. */
  | { kind: "changed"; order: ReceivingView; message: string }
  /** Nothing more can be received: with what was when it is closed, null when it was cancelled. */
  | { kind: "over"; order: ReceivingView | null; message: string }
  | { kind: "refused"; errors: ArrivalErrors };

export const arrivalNotes: (rows: ArrivalRow[], order: Pick<ReceivingView, "lines">) => string[] = todo;
export const receivedText: (order: Pick<ReceivingView, "number" | "status">) => string = todo;
export const overText: (order: Pick<ReceivingView, "number" | "status"> | null) => string | null = todo;
export const savePurchaseReceipt: (api: Pick<Verbs, "get" | "post">, key: SaveKey, shown: ReceivingView, input: Unkeyed<PurchaseReceiptInput>) => Promise<ReceiptSave> = todo;
