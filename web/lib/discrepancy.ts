// Pure helpers for short-delivery reports, shared by the reseller's page and the dashboard.
import type {
  DiscrepancyInput,
  DiscrepancyParty,
  DiscrepancyStatus,
  DiscrepancyView,
  LineItem,
  OrderLineView,
} from "./api-types";
import { formatDayTime, formatMoney, type Status } from "./format";
import { itemKey, itemName, lineItem, lineName } from "./items";
import { parseQuantity, takesFractions } from "./quantity";

export const DISCREPANCY_STATUS_LABEL: Record<DiscrepancyStatus, string> = {
  open: "Open",
  approved: "Approved",
  declined: "Declined",
};

export interface ReceivedForm {
  /** Received quantities as typed, by the key of what was ordered. */
  received: Record<string, string>;
  note: string;
}

export interface FormErrors {
  /** By the same key. */
  lines: Record<string, string>;
  note?: string;
  form?: string;
}

type OrderedLine = Pick<OrderLineView, "sellingUnitId" | "productId" | "unit" | "fractional" | "quantity">;

const NOTE_LIMIT = 500;
const BLANK = "Enter the quantity received";
const NOTHING = "Change at least one received quantity to report a problem.";

/** Who did something, from the viewer's side: "You", "Your supplier", "The reseller". */
export function partyLabel(party: DiscrepancyParty, viewer: DiscrepancyParty): string {
  if (party === viewer) return "You";
  return viewer === "reseller" ? "Your supplier" : "The reseller";
}

/** A positive total is short, a negative one is over-delivery; neither shows a minus sign. */
export function shortfallText(total: number): string {
  if (total === 0) return "No difference in value";
  return `${formatMoney(Math.abs(total))} ${total > 0 ? "short" : "over"}`;
}

type Received = { orderedQuantity: number; receivedQuantity: number };

export function receivedCount(line: Received): string {
  return `${line.receivedQuantity} of ${line.orderedQuantity}`;
}

export function receivedText(line: Received & { unit: string }): string {
  return `${receivedCount(line)} ${line.unit}`;
}

/** "The reseller reported this Fri 11:00 AM", then how it was answered, from the viewer's side. */
export function reportTimeline(report: DiscrepancyView, viewer: DiscrepancyParty): string[] {
  const lines = [`${partyLabel(report.filedBy, viewer)} reported this ${formatDayTime(report.filedAt)}`];
  if (report.resolvedBy && report.resolvedAt) {
    const did = report.status === "approved" ? "approved" : "declined";
    lines.push(`${partyLabel(report.resolvedBy, viewer)} ${did} this ${formatDayTime(report.resolvedAt)}`);
  }
  return lines;
}

/** What a read of the order's report came back with; null before it has. */
export type ReportRead = { report: DiscrepancyView } | { status: number } | null;

export type ReportState =
  | { kind: "loading" }
  | { kind: "none" }
  | { kind: "report"; report: DiscrepancyView }
  | { kind: "failed" };

/** 404 is "no report"; any other failed read is a failure the owner can retry. */
export function reportState(read: ReportRead): ReportState {
  if (read === null) return { kind: "loading" };
  if ("report" in read) return { kind: "report", report: read.report };
  return read.status === 404 ? { kind: "none" } : { kind: "failed" };
}

export function canFile(orderStatus: Status, hasReport: boolean): boolean {
  return orderStatus === "delivered" && !hasReport;
}

/** The other party answers an open report, once. */
export function canResolve(report: Pick<DiscrepancyView, "status" | "filedBy">, viewer: DiscrepancyParty): boolean {
  return report.status === "open" && report.filedBy !== viewer;
}

/** The API wants a JSON body even when there is no note. */
export function resolveBody(note: string): { note?: string } {
  const text = note.trim().slice(0, NOTE_LIMIT);
  return text ? { note: text } : {};
}

/** Every box starts at what was ordered; the reseller changes only what differs. */
export function receivedDefaults(lines: OrderedLine[]): Record<string, string> {
  return Object.fromEntries(lines.map((l) => [itemKey(l), String(l.quantity)]));
}

/** What the owner's form says of a line: `title` over its box, `ordered` under that, and `label` on the box itself. */
export interface ReceivedRow {
  key: string;
  title: string;
  ordered: string;
  label: string;
}

export function receivedRow(line: Pick<OrderLineView, "sellingUnitId" | "productName" | "variantLabel" | "unit" | "quantity">): ReceivedRow {
  return {
    key: itemKey(line),
    title: lineName(line.productName, line.variantLabel),
    ordered: `Ordered ${line.quantity} ${line.unit}`,
    label: `Received quantity of ${itemName(line)}`,
  };
}

/**
 * Builds the request from what was typed. Only lines that differ from the order are sent; a
 * box left at the ordered quantity is a line the report does not mention. Zero is a valid
 * received quantity (nothing arrived), unlike on an order, where it means "not ordered".
 */
export function discrepancyInput(
  form: ReceivedForm,
  lines: OrderedLine[],
  idempotencyKey: string,
): { ok: true; input: DiscrepancyInput } | { ok: false; errors: FormErrors } {
  const errors: FormErrors = { lines: {} };
  const differing: DiscrepancyInput["lines"] = [];
  for (const [key, typed] of Object.entries(form.received)) {
    const line = lines.find((l) => itemKey(l) === key);
    if (!line) continue;
    if (typed.trim() === "") {
      errors.lines[key] = BLANK;
      continue;
    }
    const parsed = parseQuantity(typed, takesFractions(line));
    if ("error" in parsed) errors.lines[key] = parsed.error;
    else if ((parsed.quantity ?? 0) !== line.quantity) differing.push({ ...lineItem(key), receivedQuantity: parsed.quantity ?? 0 });
  }
  const note = form.note.trim();
  if (note.length > NOTE_LIMIT) errors.note = "Use 500 characters or fewer";
  if (Object.keys(errors.lines).length === 0 && !errors.note && differing.length === 0) errors.form = NOTHING;
  if (Object.keys(errors.lines).length || errors.note || errors.form) return { ok: false, errors };
  return { ok: true, input: { lines: differing, ...(note ? { note } : {}), idempotencyKey } };
}

/**
 * Maps the API's field errors onto the form. A path indexes into what was sent, so
 * `lines[1].receivedQuantity` is the second line sent, which `sent` turns back into its key.
 */
export function discrepancyApiErrors(fields: Record<string, string>, sent: LineItem[]): FormErrors {
  const errors: FormErrors = { lines: {} };
  for (const [path, message] of Object.entries(fields)) {
    const index = /^lines\[(\d+)\]/.exec(path);
    const item = index ? sent[Number(index[1])] : undefined;
    if (item) errors.lines[itemKey(item)] = message;
    else if (path === "note") errors.note = message;
    else errors.form ??= message;
  }
  return errors;
}
