// Pure helpers for the dashboard's quote screens, kept apart so they can be tested.
import type { LineItem, ProductView, QuoteCountsView, QuoteInput, QuoteStatus, QuoteView, ResellerView } from "../api-types";
import { formatMoney, manilaDate, quoteNumber } from "../format";
import { itemKey, lineItem, lineName, sellingUnitsOf, unitText, type SoldAs } from "../items";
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
  /** Quantities as typed, by the key of what is offered. */
  quantities: Record<string, string>;
  expiresOn: string;
  note: string;
}

export type DraftErrors = Partial<Record<"resellerId" | "lines" | "expiresOn" | "note" | "form", string>> & {
  /** By the same key. */
  quantities?: Record<string, string>;
};

/**
 * Checks the new-quote form before it is sent. The API checks again; this only spares a round
 * trip for what the owner can see is wrong. `today` is the business date in Manila.
 */
export function quoteInput(
  draft: QuoteDraft,
  today: string,
  fractional: Record<string, boolean> = {},
): { ok: true; input: QuoteInput } | { ok: false; errors: DraftErrors } {
  const errors: DraftErrors = {};
  const quantities: Record<string, string> = {};
  const lines: (LineItem & { quantity: number })[] = [];
  for (const [key, raw] of Object.entries(draft.quantities)) {
    const parsed = parseQuantity(raw, fractional[key]);
    if ("error" in parsed) quantities[key] = parsed.error;
    else if (parsed.quantity !== null) lines.push({ ...lineItem(key), quantity: parsed.quantity });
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
 * `lines[1].sellingUnitId` is the second line sent, which `sent` turns back into its key.
 */
export function apiErrors(fields: Record<string, string>, sent: LineItem[]): DraftErrors {
  const errors: DraftErrors = {};
  for (const [path, message] of Object.entries(fields)) {
    const line = /^lines\[(\d+)\]/.exec(path);
    const item = line ? sent[Number(line[1])] : undefined;
    if (item) errors.quantities = { ...errors.quantities, [itemKey(item)]: message };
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

/** A quantity the new-quote form asks for: `title` is what is sold and `offer` its unit and price. */
export type QuoteItem = SoldAs & { title: string; offer: string };

/** What the form offers of these products: each unit of each variant that is sold now. */
export function quoteItems(products: ProductView[]): QuoteItem[] {
  return products.flatMap((p) => {
    const retired = new Set(p.variants?.filter((v) => !v.active).map((v) => v.id));
    return sellingUnitsOf(p)
      .filter(({ variantId }) => variantId === undefined || !retired.has(variantId))
      .map((item) => ({ ...item, title: lineName(p.name, item.variantLabel), offer: `${unitText(item, p.unit)} · ${formatMoney(item.price)}` }));
  });
}

/** Whether each unit the products are sold by takes decimals, by its key, which `quoteInput` reads quantities against. */
export function productFractions(products: ProductView[]): Record<string, boolean> {
  return Object.fromEntries(quoteItems(products).map(({ key, fractional }) => [key, fractional]));
}

/** What a refused save shows on the form, or null when there is nothing to show (a 401 is already on its way to sign-in). */
export function quoteSaveFailure(error: unknown, sent: LineItem[]): DraftErrors | null {
  const fields = fieldErrors(error);
  if (fields) return apiErrors(fields, sent);
  if (hasStatus(error, 404)) return { form: "That reseller or a product is no longer available. Reload and try again." };
  return hasStatus(error, 401) ? null : { form: "Could not save, try again" };
}
