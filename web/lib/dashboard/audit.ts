import type { AuditArea, AuditEntryView, BranchView } from "../api-types";
import { formatClock, formatDate, formatLongDate, formatMoney, quoteNumber } from "../format";
import { lineName } from "../items";
import { atBranchText, branchLabel } from "./branches";
import { WEEKDAYS } from "./business-form";

// The Audit log screen's words (plan PI6): what each entry did, the fields it changed, who made
// it, and the area chips. Names are the API's text; the page renders them as text, never markup.

/** One chip of the audit log: the area it sends, null for every area. */
export interface AuditAreaChip {
  area: AuditArea | null;
  label: string;
}

export const AUDIT_AREAS: AuditAreaChip[] = [
  { area: null, label: "All" },
  { area: "catalog", label: "Products and prices" },
  { area: "resellers", label: "Resellers" },
  { area: "settings", label: "Settings" },
  { area: "staff", label: "Staff" },
  { area: "quotes", label: "Quotes" },
  { area: "purchasing", label: "Purchasing" },
];

/** The area the address asks for; anything the page does not list is every area. */
export function auditArea(wanted: string | null): AuditArea | null {
  return AUDIT_AREAS.find(({ area }) => area !== null && area === wanted)?.area ?? null;
}

/** A record by its kind and name, or by its kind alone when it has no name. */
function called(kind: string, name: string | null): string {
  return name ? `${kind} ${name}` : `a ${kind}`;
}

type Names = Pick<AuditEntryView, "productName" | "tierName" | "resellerName" | "quoteNumber" | "staffName" | "unitName" | "sellingUnitUnit" | "variantLabel" | "supplierName" | "purchaseOrderNumber">;

const product = (e: Names) => called("product", e.productName);
/** The product with the size a unit or a price is of: "product Longganisa · 500 g". */
const sized = (e: Names) => lineName(product(e), e.variantLabel);
const variant = (e: Names) => (e.variantLabel === "" ? "the variant" : called("variant", e.variantLabel ?? null));
const tier = (e: Names) => called("price tier", e.tierName);
const reseller = (e: Names) => called("reseller", e.resellerName);
const quote = (e: Names) => (e.quoteNumber === null ? "a quote" : `quote ${quoteNumber(e.quoteNumber)}`);
const supplier = (e: Names) => called("supplier", e.supplierName ?? null);
const purchaseOrder = (e: Names) => called("purchase order", e.purchaseOrderNumber ? String(e.purchaseOrderNumber) : null);
const theUnit = (name?: string | null) => (name ? `the unit ${name}` : "a unit");
const unit = (e: Names) => theUnit(e.unitName);
const sellingUnit = (e: Names) => theUnit(e.sellingUnitUnit);
/** Which of a product's prices: an entry from before selling units names none. */
const price = (e: Names) => (e.sellingUnitUnit ? `the ${e.sellingUnitUnit} price` : "the price");

const SENTENCES: Record<string, (e: Names) => string> = {
  product_created: (e) => `Added ${product(e)}`,
  product_updated: (e) => `Changed ${product(e)}`,
  price_tier_created: (e) => `Added ${tier(e)}`,
  price_tier_updated: (e) => `Changed ${tier(e)}`,
  tier_price_set: (e) => `Set ${price(e)} of ${sized(e)} for ${tier(e)}`,
  tier_price_cleared: (e) => `Cleared ${price(e)} of ${sized(e)} for ${tier(e)}`,
  reseller_tier_changed: (e) => `Changed the price tier of ${reseller(e)}`,
  reseller_created: (e) => `Added ${reseller(e)}`,
  reseller_updated: (e) => `Changed ${reseller(e)}`,
  reseller_blocked: (e) => `Blocked ${reseller(e)}`,
  reseller_unblocked: (e) => `Unblocked ${reseller(e)}`,
  reseller_link_reissued: (e) => `Reissued the order link of ${reseller(e)}`,
  reseller_delivery_days_changed: (e) => `Changed the delivery days of ${reseller(e)}`,
  reseller_sms_started: (e) => `Turned on texts for ${reseller(e)}`,
  reseller_sms_stopped: (e) => `Stopped texts for ${reseller(e)}`,
  settings_changed: () => "Changed the business settings",
  order_window_changed: () => "Changed the ordering hours",
  day_cutoffs_changed: () => "Changed the cut-off by day",
  delivery_blackout_set: () => "Added a day without delivery",
  delivery_blackout_removed: () => "Removed a day without delivery",
  staff_invited: () => "Invited a staff member",
  staff_invitation_cancelled: () => "Cancelled a staff invitation",
  staff_joined: () => "Joined as staff",
  staff_removed: (e) => `Removed ${called("staff member", e.staffName)}`,
  quote_created: (e) => `Created ${quote(e)}`,
  quote_sent: (e) => `Sent ${quote(e)}`,
  quote_cancelled: (e) => `Cancelled ${quote(e)}`,
  unit_created: (e) => `Added ${unit(e)}`,
  unit_updated: (e) => `Changed ${unit(e)}`,
  variant_created: (e) => `Added ${variant(e)} of ${product(e)}`,
  variant_updated: (e) => `Changed ${variant(e)} of ${product(e)}`,
  stock_tracking_started: (e) => `Started tracking the stock of ${product(e)}`,
  stock_tracking_stopped: (e) => `Stopped tracking the stock of ${product(e)}`,
  lot_tracking_started: (e) => `Started tracking the lots of ${product(e)}`,
  lot_tracking_stopped: (e) => `Stopped tracking the lots of ${product(e)}`,
  lot_corrected: (e) => `Corrected a lot of ${sized(e)}`,
  reorder_point_changed: (e) => `Changed the reorder point of ${sized(e)}`,
  recipe_saved: (e) => `Saved the recipe of ${sized(e)}`,
  recipe_removed: (e) => `Removed the recipe of ${sized(e)}`,
  selling_unit_created: (e) => `Added ${sellingUnit(e)} to ${sized(e)}`,
  selling_unit_updated: (e) => `Changed ${sellingUnit(e)} of ${sized(e)}`,
  supplier_created: (e) => `Added ${supplier(e)}`,
  supplier_updated: (e) => `Changed ${supplier(e)}`,
  purchase_order_created: (e) => `Created ${purchaseOrder(e)}`,
  purchase_order_updated: (e) => `Changed ${purchaseOrder(e)}`,
  purchase_order_ordered: (e) => `Ordered ${purchaseOrder(e)}`,
  purchase_order_closed: (e) => `Closed ${purchaseOrder(e)}`,
  purchase_order_cancelled: (e) => `Cancelled ${purchaseOrder(e)}`,
  online_payments_connected: () => "Connected online payments",
  online_payments_disconnected: () => "Disconnected online payments",
  sms_connected: () => "Connected a Semaphore account for texts",
  sms_disconnected: () => "Disconnected the Semaphore account for texts",
};

/** What was done to a branch itself: its name is the record's, and not where that is. */
const OF_BRANCH: Record<string, string> = { branch_created: "Added", branch_updated: "Changed", branch_closed: "Closed" };

/** What the entry did, in one sentence with the names it refers to, and at which branch once there are two. */
export function auditSentence(entry: AuditEntryView, branches: BranchView[] = []): string {
  if (Object.hasOwn(OF_BRANCH, entry.action)) return `${OF_BRANCH[entry.action]} ${called("branch", branchLabel(branches, entry))}`;
  // Where a reseller went is the change itself.
  if (entry.action === "reseller_branch_changed") return `Moved ${reseller(entry)} to another branch`;
  const sentence = Object.hasOwn(SENTENCES, entry.action) ? SENTENCES[entry.action] : null;
  return sentence ? atBranchText(sentence(entry), branches, entry) : "Made a change";
}

const text = (value: string) => value;
const yesNo = (stored: string) => (stored === "true" ? "yes" : "no");
const weekday = (day: string) => WEEKDAYS.find((weekday) => String(weekday.day) === day)?.label ?? day;
const days = (value: string) => value.split(",").map(weekday).join(", ");
/** `5=12:00,6=12:00` as `Fri 12:00 PM, Sat 12:00 PM`. */
const dayCutoffs = (value: string) =>
  value
    .split(",")
    .map((pair) => {
      const [day, clock] = pair.split("=");
      return clock ? `${weekday(day)} ${formatClock(clock)}` : pair;
    })
    .join(", ");

interface Field {
  label: string;
  /** How its stored text reads. */
  value: (stored: string) => string;
  /** What is said of one that is stored as it was before. */
  again?: string;
}

/** How each field the API records is called and read. */
const FIELDS: Record<string, Field> = {
  name: { label: "Name", value: text },
  label: { label: "Label", value: (stored) => stored || "none" },
  unit: { label: "Unit", value: text },
  price: { label: "Price", value: (stored) => formatMoney(Number(stored)) },
  active: { label: "Active", value: yesNo },
  fractional: { label: "Takes fractions", value: yesNo },
  contains: { label: "Contains", value: text },
  min_order_quantity: { label: "Minimum per delivery date", value: text },
  price_tier: { label: "Price tier", value: text },
  cutoff: { label: "Cut-off time", value: formatClock },
  delivery_days: { label: "Delivery days", value: days },
  order_window_start: { label: "Ordering opens at", value: formatClock },
  order_window_end: { label: "Ordering closes at", value: formatClock },
  restricted_days: { label: "Closed days", value: days },
  day_cutoffs: { label: "Cut-off by day", value: dayCutoffs },
  blackout_date: { label: "Day without delivery", value: formatLongDate },
  reorder_point: { label: "Reorder point", value: text },
  recipe_yield: { label: "A batch makes", value: text },
  recipe_ingredients: { label: "Ingredients", value: text },
  lot_code: { label: "Lot code", value: (stored) => stored || "no code" },
  lot_expiry: { label: "Expiry", value: (stored) => (stored ? formatDate(stored) : "no date") },
  branch: { label: "Branch", value: text },
  reseller_name: { label: "Name", value: text },
  reseller_mobile: { label: "Mobile number", value: text },
  supplier_name: { label: "Name", value: text },
  supplier_contact: { label: "Contact", value: text },
  // The mode is all that is stored of an account: another key of the same mode reads as it was.
  online_payments_mode: { label: "Online payments", value: (mode) => `${mode} mode`, again: "connected again" },
  sms_sender_name: { label: "Sender name", value: text },
};

/** One line for each field the entry changed: from and to, or "changed" for a field with no value. */
export function auditChangeLines(entry: Pick<AuditEntryView, "changes">): string[] {
  return entry.changes.map(({ field, from, to }) => {
    const known: Field = Object.hasOwn(FIELDS, field) ? FIELDS[field] : { label: field, value: text };
    if (from === null && to === null) return `${known.label} changed`;
    const read = (value: string | null) => (value === null ? "none" : known.value(value));
    if (known.again && from === to) return `${known.label}: ${read(to)}, ${known.again}`;
    return `${known.label}: ${read(from)} → ${read(to)}`;
  });
}

/** The characters that change the direction of the text after them (Unicode bidi controls). */
export const DIRECTION_CONTROLS = /[\u061C\u200E\u200F\u202A-\u202E\u2066-\u2069]/g;

/**
 * Who made the change: their name beside what they are in the business, else what they are. The
 * name is the person's own and can change after the fact; the role is computed by the API, so a
 * staff member never reads as the owner. The name loses its direction controls, which would
 * otherwise reverse the role after it on screen.
 */
export function auditActor(entry: Pick<AuditEntryView, "actorName" | "actorRole">): string {
  const name = entry.actorName?.replace(DIRECTION_CONTROLS, "");
  if (!name) return entry.actorRole === "owner" ? "Owner" : "Staff";
  return `${name} (${entry.actorRole})`;
}
