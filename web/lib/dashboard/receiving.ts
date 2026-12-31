import type { LotCorrectionInput, PurchaseProgress, PurchaseReceiptInput, ReceivingLineView, ReceivingView } from "../api-types";
import type { Read } from "./stock-forms";

// Receiving what a supplier delivers (plan PI14): what is still to come, and the form of what came.

const todo = (): never => {
  throw new Error("Not built");
};

type Unkeyed<T> = Omit<T, "idempotencyKey">;

export const PROGRESS_LABEL: Partial<Record<PurchaseProgress, string>> = {};

/** The unit a quantity is typed in: the one it was bought in, or the product's own. */
export type TypedIn = "bought" | "own";

/** What came of one line, as it is typed. */
export interface ArrivalRow {
  lineId: number;
  quantity: string;
  unit: TypedIn;
}

/** Messages by the field they are under: those of a line by its id, and `form` for the rest. */
export interface ArrivalErrors {
  reference?: string;
  lines?: Record<number, { quantity?: string; code?: string; expiresOn?: string }>;
  form?: string;
}

type Progress = Pick<ReceivingLineView, "ordered" | "received" | "outstanding" | "baseUnitName">;
export const lineProgress: (line: Progress) => string = todo;
export const namesALot: (line: Pick<ReceivingLineView, "tracked" | "lotsTracked">) => boolean = todo;
export const unitsOf: (line: Pick<ReceivingLineView, "unitName" | "contains" | "baseUnitName">) => { unit: TypedIn; label: string }[] = todo;
export const arrivalRows: (order: Pick<ReceivingView, "lines">) => ArrivalRow[] = todo;
export const withUnit: (row: ArrivalRow, line: ReceivingLineView, unit: TypedIn) => ArrivalRow = todo;
export const equals: (row: ArrivalRow, line: ReceivingLineView) => string | null = todo;

/** What is typed beside the quantities. */
export interface ArrivedWith {
  reference: string;
  /** What names the lot of a line. */
  lotOf: (lineId: number) => Read<LotCorrectionInput>;
}
export const readArrival: (
  rows: ArrivalRow[],
  order: Pick<ReceivingView, "lines">,
  typed: ArrivedWith,
) => { ok: true; input: Unkeyed<PurchaseReceiptInput> } | { ok: false; errors: ArrivalErrors } = todo;
