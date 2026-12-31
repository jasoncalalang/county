import type { BranchView, LotView, TransferInput, TransferView } from "../api-types";
import type { Verbs } from "./api";
import type { Get } from "./paging";
import type { SaveKey } from "./stock-forms";

// The form that moves stock from one branch to another (plan PI15): what it holds, what it reads
// into a request, and what its save does.

/** The most lines a transfer has. */
export const MAX_LINES = 50;

/** What there is at a branch that can go. */
export interface Movable {
  variantId: number;
  /** "Tocino · 250 g" */
  name: string;
  unitName: string;
  fractional: boolean;
  onHand: number;
  lotsTracked: boolean;
  /** What of it is in no lot. */
  withoutLot: number;
}

/** What a line takes of goods with lots that are in none. */
export const WITHOUT_LOT = "none";

/** One line of the form, as typed; its key stays its own while others come and go. */
export interface TransferRow {
  key: number;
  /** Null until one is chosen. */
  goods: Movable | null;
  /** The id of a lot, `WITHOUT_LOT`, or empty until one is chosen. */
  lot: string;
  quantity: string;
}

export interface TransferDraft {
  from: string;
  to: string;
  note: string;
  rows: TransferRow[];
}

export type TransferRowErrors = Partial<Record<"goods" | "lot" | "quantity", string>>;

/** Messages by the field they are under: those of a row by its key, and `form` for the rest. */
export interface TransferErrors {
  from?: string;
  to?: string;
  note?: string;
  lines?: string;
  rows?: Record<number, TransferRowErrors>;
  form?: string;
}

export type TransferSave = { kind: "saved"; transfer: TransferView } | { kind: "refused"; errors: TransferErrors };

/** Whether there is a branch to move stock from and another to move it to. */
export function canMove(branches: BranchView[]): boolean {
  void branches;
  throw new Error("Not built");
}

export function newTransfer(): TransferDraft {
  throw new Error("Not built");
}

export function withLine(draft: TransferDraft): TransferDraft {
  void draft;
  throw new Error("Not built");
}

export function withoutLine(draft: TransferDraft, key: number): TransferDraft {
  void [draft, key];
  throw new Error("Not built");
}

export function withFrom(draft: TransferDraft, from: string, branches: BranchView[]): TransferDraft {
  void [draft, from, branches];
  throw new Error("Not built");
}

export function withGoods(draft: TransferDraft, key: number, goods: Movable | null): TransferDraft {
  void [draft, key, goods];
  throw new Error("Not built");
}

export function withTyped(draft: TransferDraft, key: number, typed: Partial<Pick<TransferRow, "lot" | "quantity">>): TransferDraft {
  void [draft, key, typed];
  throw new Error("Not built");
}

export async function movableAt(get: Get, branchId: number): Promise<Movable[]> {
  void [get, branchId];
  throw new Error("Not built");
}

export function lotChoices(goods: Movable, lots: LotView[]): { value: string; label: string }[] {
  void [goods, lots];
  throw new Error("Not built");
}

export function readTransfer(draft: TransferDraft, branches: BranchView[]): { ok: true; input: Omit<TransferInput, "idempotencyKey"> } | { ok: false; errors: TransferErrors } {
  void [draft, branches];
  throw new Error("Not built");
}

export async function saveTransfer(api: Pick<Verbs, "post">, key: SaveKey, draft: TransferDraft, input: Omit<TransferInput, "idempotencyKey">): Promise<TransferSave> {
  void [api, key, draft, input];
  throw new Error("Not built");
}
