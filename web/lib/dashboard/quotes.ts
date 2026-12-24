// Pure helpers for the dashboard's quote screens, kept apart so they can be tested.
import type { ProductView, QuoteCountsView, QuoteStatus, QuoteView, ResellerView, Unit } from "../api-types";
import { manilaDate, quoteNumber } from "../format";
import { parseQuantity } from "../quantity";
import { fieldErrors, hasStatus } from "./errors";

export const QUOTE_FILTERS: (QuoteStatus | "all")[] = ["all", "draft", "sent", "accepted", "declined", "expired", "cancelled"];

/** The status chip the address asks for; anything the page does not list is "all". */
export function quoteFilter(wanted: string | null): QuoteStatus | "all" {
  return (QUOTE_FILTERS as string[]).includes(wanted ?? "") ? (wanted as QuoteStatus) : "all";
}

/** One status chip: the number is null when the API gave no counts. */
export interface QuoteChip {
  filter: QuoteStatus | "all";
  count: number | null;
}

export function quoteChips(counts: QuoteCountsView | null): QuoteChip[] {
  return QUOTE_FILTERS.map((filter) => ({
    filter,
    count: !counts ? null : filter === "all" ? QUOTE_FILTERS.slice(1).reduce((sum, s) => sum + counts[s as QuoteStatus], 0) : counts[filter],
  }));
}

/** Days a new quote stays open unless the owner picks another last day. */
export const DEFAULT_QUOTE_DAYS = 7;

/** Today in Manila plus `days`, as `YYYY-MM-DD`: the default last day to accept. */
export function defaultExpiry(now: Date = new Date(), days = DEFAULT_QUOTE_DAYS): string {
  const d = new Date(`${manilaDate(now)}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

/** The quote's page on the reseller's order link. */
export function quoteLink(orderLink: string, quoteId: number): string {
  return `${orderLink.replace(/\/$/, "")}/quotes/${quoteId}`;
}

export function quoteShareMessage(
  reseller: Pick<ResellerView, "name" | "orderLink">,
  business: string,
  quote: Pick<QuoteView, "id" | "number">,
): string {
  return `Hi ${reseller.name}, here is quote ${quoteNumber(quote.number)} from ${business}: ${quoteLink(reseller.orderLink, quote.id)}`;
}

export interface QuoteDraft {
  resellerId: string;
  /** Quantities as typed, by product id. */
  quantities: Record<string, string>;
  expiresOn: string;
  note: string;
}

export type DraftErrors = Partial<Record<"resellerId" | "lines" | "expiresOn" | "note" | "form", string>> & {
  /** By product id. */
  quantities?: Record<string, string>;
};

/**
 * Checks the new-quote form before it is sent. The API checks again; this only spares a round
 * trip for what the owner can see is wrong. `today` is the business date in Manila.
 */
export function quoteInput(
  draft: QuoteDraft,
  today: string,
  units: Record<string, Unit | boolean> = {},
): { ok: true; input: { resellerId: number; lines: { productId: number; quantity: number }[]; note?: string; expiresOn: string } } | { ok: false; errors: DraftErrors } {
  const errors: DraftErrors = {};
  const quantities: Record<string, string> = {};
  const lines: { productId: number; quantity: number }[] = [];
  for (const [id, raw] of Object.entries(draft.quantities)) {
    const parsed = parseQuantity(raw, units[id]);
    if ("error" in parsed) quantities[id] = parsed.error;
    else if (parsed.quantity !== null) lines.push({ productId: Number(id), quantity: parsed.quantity });
  }
  if (Object.keys(quantities).length) errors.quantities = quantities;
  else if (lines.length === 0) errors.lines = "Add at least one product";
  else if (lines.length > 50) errors.lines = "A quote can have up to 50 products";
  if (!/^[1-9]\d*$/.test(draft.resellerId)) errors.resellerId = "Choose a reseller";
  if (!/^\d{4}-\d{2}-\d{2}$/.test(draft.expiresOn)) errors.expiresOn = "Choose the last day to accept";
  else if (draft.expiresOn < today) errors.expiresOn = "Choose today or a later day";
  const note = draft.note.trim();
  if (note.length > 500) errors.note = "Use 500 characters or fewer";
  if (Object.keys(errors).length) return { ok: false, errors };
  return {
    ok: true,
    input: { resellerId: Number(draft.resellerId), lines, expiresOn: draft.expiresOn, ...(note ? { note } : {}) },
  };
}

/**
 * Maps the API's field errors onto the form. Paths index into what was sent, so
 * `lines[1].productId` is the second line sent, which `sent` turns back into a product id.
 */
export function apiErrors(fields: Record<string, string>, sent: { productId: number }[]): DraftErrors {
  const errors: DraftErrors = {};
  for (const [path, message] of Object.entries(fields)) {
    const line = /^lines\[(\d+)\]/.exec(path);
    const productId = line ? sent[Number(line[1])]?.productId : undefined;
    if (productId !== undefined) errors.quantities = { ...errors.quantities, [String(productId)]: message };
    else if (path === "resellerId" || path === "expiresOn" || path === "note" || path === "lines") errors[path] = message;
    else errors.form = message;
  }
  return errors;
}

/** "Created", "Sent", then how it ended, each with its time, for the detail's history. */
export function quoteHistory(q: Pick<QuoteView, "createdAt" | "sentAt" | "acceptedAt" | "declinedAt" | "cancelledAt">): [string, string][] {
  return (
    [
      ["Created", q.createdAt],
      ["Sent", q.sentAt],
      ["Accepted", q.acceptedAt],
      ["Declined", q.declinedAt],
      ["Cancelled", q.cancelledAt],
    ] as [string, string | null][]
  ).filter((entry): entry is [string, string] => Boolean(entry[1]));
}

/** The toast after the owner sends or cancels a quote. */
export function quoteActionMessage(action: "send" | "cancel", number: number): string {
  return `Quote ${quoteNumber(number)} ${action === "send" ? "sent" : "cancelled"}`;
}

/** After a 409 and a fresh read: the API's refusal if the status is the one the owner saw, else what the quote is now. */
export function quoteConflictMessage(refusal: string, before: QuoteStatus, now: QuoteStatus): string {
  return now === before ? refusal : `This quote is now ${now}`;
}

/** What the new-quote form offers: resellers that are not blocked, products that are active. */
export function quoteChoices(resellers: ResellerView[], products: ProductView[]): { resellers: ResellerView[]; products: ProductView[] } {
  return { resellers: resellers.filter((r) => r.status !== "blocked"), products: products.filter((p) => p.active) };
}

/** Each product's unit by its id as text, which `quoteInput` reads quantities against. */
export function productUnits(products: Pick<ProductView, "id" | "unit">[]): Record<string, Unit> {
  return Object.fromEntries(products.map((p) => [String(p.id), p.unit]));
}

/** Whether each product takes decimals, by its id as text. */
export function productFractions(products: Pick<ProductView, "id" | "unit" | "fractional">[]): Record<string, boolean> {
  return Object.fromEntries(products.map((p) => [String(p.id), false]));
}

/** What a refused save shows on the form, or null when there is nothing to show (a 401 is already on its way to sign-in). */
export function quoteSaveFailure(error: unknown, sent: { productId: number }[]): DraftErrors | null {
  const fields = fieldErrors(error);
  if (fields) return apiErrors(fields, sent);
  if (hasStatus(error, 404)) return { form: "That reseller or a product is no longer available. Reload and try again." };
  return hasStatus(error, 401) ? null : { form: "Could not save, try again" };
}
