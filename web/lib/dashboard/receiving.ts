import type { BranchView, LotCorrectionInput, PurchaseOrderView, PurchaseProgress, PurchaseReceiptInput, PurchaseReceiptView, ReceivingLineView, ReceivingRowView, ReceivingView } from "../api-types";
import { lineName } from "../items";
import type { Verbs } from "./api";
import { auditActor } from "./audit";
import { atBranchText } from "./branches";
import { sendSave } from "./conflicts";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";
import { lotName } from "./lots";
import { purchaseTitle } from "./purchase-orders";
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
  const more = moreThanOrdered({ ordered, received, baseUnitName });
  return more ? `${came}, ${more}` : came;
}

/** "12 kg more than ordered", or null. */
function moreThanOrdered({ ordered, received, baseUnitName }: Omit<Progress, "outstanding">): string | null {
  const more = three(received - ordered);
  return more > 0 ? `${more} ${baseUnitName} more than ordered` : null;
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

/** What a save adds to the stock of each line, with how much more has then come than was ordered. */
export function arrivalNotes(rows: ArrivalRow[], { lines }: Pick<ReceivingView, "lines">): string[] {
  return lines.flatMap((line) => {
    const row = rows.find(({ lineId }) => lineId === line.id);
    const own = row && inOwn(row, line);
    if (!own) return [];
    const goods = `${own} ${line.baseUnitName} ${lineName(line.productName, line.variantLabel)}`;
    const more = moreThanOrdered({ ...line, received: line.received + own });
    return [`${line.tracked ? "+" : ""}${goods}${more ? `, ${more}` : ""}${line.tracked ? "" : ", not added to stock: it is not tracked"}`];
  });
}

/** What a press of Save came to. */
export type ReceiptSave =
  | { kind: "saved"; order: ReceivingView }
  /** A conflict: the form stays as typed and goes by the figures now. */
  | { kind: "changed"; order: ReceivingView; message: string }
  /** Nothing more can be received: with what was when it is closed, null when it was cancelled. */
  | { kind: "over"; order: ReceivingView | null; message: string }
  | { kind: "refused"; errors: ArrivalErrors };

export const receivedText = ({ number, status }: Pick<ReceivingView, "number" | "status">): string =>
  `${purchaseTitle(number)}: ${status === "closed" ? "all of it was received" : "received"}`;

/** Why nothing more can be received of a purchase order as it is now, null for one that is not there; null when something can. */
export function overText(now: Pick<ReceivingView, "number" | "status"> | null): string | null {
  if (!now) return "This purchase order was cancelled.";
  if (now.status !== "closed") return null;
  return `${purchaseTitle(now.number)} is now closed: nothing more can be received. If you pressed Save before, that receipt is below`;
}

const MOVED = "Received so far changed since you opened this, or an earlier save went through: check the receipts below before saving again";

/** Whether what came of a line is not what the form showed. */
const movedSince = (shown: ReceivingView, now: ReceivingView | null): boolean => Boolean(now?.lines.some(({ id, received }) => shown.lines.find((line) => line.id === id)?.received !== received));

/** What the button and the dialog of a purchase order say: where the goods are booked, too. */
export const receiveTitle = (order: Pick<ReceivingRowView, "number" | "branchId">, branches: BranchView[]): string =>
  atBranchText(`Receive ${purchaseTitle(order.number).toLowerCase()}`, branches, order);

export const receivingPath = (id: number): string => `/receiving/${id}`;

/** The purchase order as it is now, or null for a cancelled one, which is not there to receive. */
async function readAgain(api: Pick<Verbs, "get">, id: number): Promise<ReceivingView | null> {
  try {
    return await api.get<ReceivingView>(receivingPath(id));
  } catch (error) {
    if (hasStatus(error, 404)) return null;
    throw error;
  }
}

/** Records what came under the dialog's key, which ends once it is known what it saved. */
export async function savePurchaseReceipt(api: Pick<Verbs, "get" | "post">, key: SaveKey, shown: ReceivingView, input: Unkeyed<PurchaseReceiptInput>): Promise<ReceiptSave> {
  const send = async () => {
    const order = await api.post<ReceivingView>(`${receivingPath(shown.id)}/receipts`, { ...input, idempotencyKey: key.current() });
    // A body that was cut off is read as {}. The next press gets the whole answer, under the same key.
    if (!order.id) throw new Error("The answer does not hold the purchase order");
    return order;
  };
  const outcome = await sendSave(send, { again: () => readAgain(api, shown.id), over: overText, moved: (now) => (movedSince(shown, now) ? MOVED : null) });
  if (outcome.kind === "failed") return { kind: "refused", errors: receiptFailure(outcome.error, shown, input) };
  key.settled();
  if (outcome.kind === "saved") return { kind: "saved", order: outcome.result };
  // One that is not there is over, and never one that changed.
  return outcome.kind === "over" ? { kind: "over", order: outcome.now, message: outcome.message } : { kind: "changed", order: outcome.now ?? shown, message: outcome.message };
}

/** `lines[2].lotCode`: a line of the request is known by the line of the purchase order it is of. */
const LINE_FIELD = /^lines\[(\d+)\]\.(\w+)$/;
const LINE_FIELDS: Record<string, keyof LineErrors> = { baseQuantity: "quantity", lineId: "quantity", lotCode: "code", expiresOn: "expiresOn" };

/** What a refused save shows; nothing for a 401, already on its way to sign-in. */
function receiptFailure(error: unknown, { lines }: ReceivingView, input: Unkeyed<PurchaseReceiptInput>): ArrivalErrors {
  if (hasStatus(error, 404)) return { form: "This purchase order no longer exists." };
  const fields = fieldErrors(error);
  if (!fields) {
    const form = unexpectedFailure(error);
    return form ? { form } : {};
  }
  const errors: ArrivalErrors = {};
  for (const [name, message] of Object.entries(fields)) {
    const [, index, of] = LINE_FIELD.exec(name) ?? [];
    const line = lines.find(({ id }) => id === input.lines[Number(index)]?.lineId);
    const under = Object.hasOwn(LINE_FIELDS, of) ? LINE_FIELDS[of] : null;
    if (line && under && (under === "quantity" || namesALot(line))) errors.lines = { ...errors.lines, [line.id]: { ...errors.lines?.[line.id], [under]: message } };
    else if (name === "reference") errors.reference = message;
    else errors.form ??= message;
  }
  return errors;
}

type OwnersView = Pick<PurchaseOrderView, "status" | "lines" | "closedByName" | "closedByRole">;

/** How much came of each line of what was ordered. Nothing for one of which nothing comes, and of an API release that does not say. */
export function receivedLines({ status, lines }: Pick<OwnersView, "status" | "lines">): { id: number; name: string; progress: string }[] {
  if (status !== "ordered" && status !== "closed") return [];
  return lines.flatMap(({ id, productName, variantLabel, baseQuantity: ordered, received, outstanding, baseUnitName }) => {
    if (received === undefined || outstanding === undefined) return [];
    return [{ id, name: lineName(productName, variantLabel), progress: lineProgress({ ordered, received, outstanding, baseUnitName }) }];
  });
}

/** "Closed by Ana (staff)", or null for one that is not closed and for an API release that does not say. */
export function closedBy({ status, closedByName = null, closedByRole }: Pick<OwnersView, "status" | "closedByName" | "closedByRole">): string | null {
  return status === "closed" && closedByRole ? `Closed by ${auditActor({ actorName: closedByName, actorRole: closedByRole })}` : null;
}

/** What came at one time: "150 kg Flour: A1, expires 14 Feb 2027". */
export function receiptGoods(receipt: Pick<PurchaseReceiptView, "lines">, lines: Pick<ReceivingLineView, "id" | "productName" | "variantLabel" | "baseUnitName">[]): string[] {
  return receipt.lines.flatMap(({ lineId, baseQuantity, lotCode, expiresOn }) => {
    const line = lines.find(({ id }) => id === lineId);
    if (!line) return [];
    const lot = lotCode || expiresOn ? `: ${lotName({ code: lotCode, expiresOn })}` : "";
    return [`${baseQuantity} ${line.baseUnitName} ${lineName(line.productName, line.variantLabel)}${lot}`];
  });
}
