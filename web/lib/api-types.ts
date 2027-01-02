// Wire types from api/contract/openapi.yaml. Money arrives as a JSON number.
import type { Status } from "./format";

/** One page of a list: the rows, and the cursor to ask for the next page with, or null at the end. */
export interface Page<T> {
  items: T[];
  nextCursor: string | null;
}

export interface BusinessView {
  id: number;
  name: string;
  cutoff: string;
  deliveryDays: number[];
  /**
   * When ordering opens each day, `08:00:00`; null with no hours. The three window fields are
   * absent from an API release before V11, which the web can meet for a while after a deploy:
   * absent means always open.
   */
  orderWindowStart?: string | null;
  orderWindowEnd?: string | null;
  /** Weekdays, 1 Monday to 7 Sunday, on which orders are not taken. */
  restrictedDays?: number[];
}

export interface OrderWindowInput {
  start: string | null;
  end: string | null;
  restrictedDays: number[];
}

export interface BusinessInput {
  name: string;
  cutoff: string;
  deliveryDays: number[];
}

/** A place the business delivers from (plan PI15). */
export interface BranchView {
  id: number;
  name: string;
  cutoff: string;
  deliveryDays: number[];
  /** A closed one is kept for what names it, and takes nothing new. */
  active: boolean;
  /** The one the business has from the start, which is never closed. */
  first: boolean;
}

export interface BranchInput {
  name: string;
  cutoff: string;
  deliveryDays: number[];
}

export interface MeView {
  subject: string;
  user: { id: number; displayName: string | null; email: string | null };
  tenant: BusinessView | null;
  /** What the caller is in that business. Absent from an API that has no staff: read as owner. */
  role?: "owner" | "staff" | null;
}

export interface StaffMemberView {
  id: number;
  displayName: string | null;
  email: string | null;
  joinedAt: string;
}

export interface StaffInvitationView {
  id: number;
  email: string;
  invitedAt: string;
  expiresAt: string;
}

export interface StaffView {
  staff: StaffMemberView[];
  invitations: StaffInvitationView[];
}

/** An invitation the signed-in person can accept: the business's name and nothing else of it. */
export interface OpenInvitationView {
  id: number;
  businessName: string;
  invitedAt: string;
  expiresAt: string;
}

export interface InvitationInput {
  email: string;
}

/** One of the business's own units (plan PI9). */
export interface UnitView {
  id: number;
  name: string;
  /** Whether a quantity may have decimals. Set when the unit is made, never after. */
  fractional: boolean;
  /** A retired unit cannot be picked for a product; products already on it keep it. */
  active: boolean;
}

export interface UnitInput {
  name: string;
  fractional: boolean;
}

export interface UnitEditInput {
  name: string;
  /** Left out, the stored state is kept. */
  active?: boolean;
}

export interface ProductView {
  id: number;
  name: string;
  /** The unit's name now; an order keeps the name it was placed with. */
  unit: string;
  unitId: number;
  /** Whether a quantity may have decimals. Absent from an API release before units could be edited. */
  fractional?: boolean;
  /** What one of its base unit costs; null when it has several variants, whose selling units have their own. */
  price: number | null;
  active: boolean;
  /** Least a reseller must order per delivery date; 0 means none. */
  minOrderQuantity: number;
  /** Whether its stock is counted (plan PI11). Absent from an API release before stock on hand. */
  stockTracked?: boolean;
  /** Whether goods in must name a lot (plan PI12). Absent from an API release before lots. */
  lotsTracked?: boolean;
  /** The sizes or kinds it comes in, retired ones too; one without a label when it has none. Absent from an API release before variants. */
  variants?: VariantView[];
  /** What its variants are sold by, each one's base unit first, retired ones too. Absent from an API release before selling units. */
  sellingUnits?: SellingUnitView[];
}

/** A size or kind a product comes in (plan PI10). */
export interface VariantView {
  id: number;
  productId: number;
  /** Empty only while it is the product's one variant. */
  label: string;
  /** A retired one cannot be ordered. */
  active: boolean;
}

export interface NewVariantInput {
  label: string;
  /** Of its base selling unit. */
  price: number;
}

export interface VariantInput {
  label: string;
  active: boolean;
}

/** A unit a product is sold by, with its own price (plan PI9). */
export interface SellingUnitView {
  id: number;
  /** The variant of the product that is sold by it. Absent from an API release before variants. */
  variantId?: number;
  /** That variant's label, empty for none. */
  variantLabel?: string;
  unitId: number;
  /** The unit's name now. */
  unit: string;
  fractional: boolean;
  /** How many of the product's base unit it holds; 1 for the base unit itself. */
  contains: number;
  price: number;
  /** A retired one cannot be ordered. */
  active: boolean;
}

export interface SellingUnitInput {
  /** The variant it is for. An API release before variants knows none and reads none. */
  variantId: number | undefined;
  unitId: number;
  contains: number;
  price: number;
}

export interface SellingUnitEditInput {
  price: number;
  /** Left out, the stored state is kept. */
  active?: boolean;
}

export interface ProductInput {
  name: string;
  unitId: number;
  price: number;
  active?: boolean;
  /** Left out, the stored minimum is kept. */
  minOrderQuantity?: number;
}

/** A product the business uses and does not sell, such as an ingredient (plan PI13). */
export interface NotForSaleInput {
  name: string;
  unitId: number;
}

/** A saved product: its prices are its selling units'. */
export interface ProductEditInput {
  name: string;
  unitId: number;
  active: boolean;
  /** Left out, the stored minimum is kept. */
  minOrderQuantity?: number;
}

/** What a line sent to the API names. */
export interface LineItem {
  sellingUnitId: number;
}

/** What a file import created (plan PI8). */
export interface ImportView {
  created: number;
}

export interface ResellerView {
  id: number;
  name: string;
  mobile: string;
  status: "invited" | "active" | "blocked";
  token: string;
  orderLink: string;
  /** When the link stops working: 90 days after it was issued (ADR 0018). */
  linkExpiresAt: string;
  lastOrderAt: string | null;
  priceTierId: number | null;
  /**
   * The weekdays this reseller takes deliveries, ascending; empty follows the business's days.
   * Absent from an API release before the delivery calendar: read as empty.
   */
  deliveryDays?: number[];
  /** The branch that delivers to them (plan PI15). Absent from an API release before a second branch. */
  branchId?: number;
  /**
   * What their delivered orders owe, and what they paid that is for no order (plan PI16). The list has them;
   * null in every other answer. Absent from an API release before payments.
   */
  owed?: number | null;
  credit?: number | null;
  /** Whether they get a text when their order is confirmed or cancelled (plan PI19). Absent from an API release before texts. */
  sms?: boolean;
}

export interface PriceTierView {
  id: number;
  name: string;
  active: boolean;
}

export interface PriceTierInput {
  name: string;
  active?: boolean;
}

export interface TierProductPriceView {
  productId: number;
  productName: string;
  /** Its variant's label, empty for none. Absent from an API release before variants, which has a row per product. */
  variantLabel?: string;
  unit: string;
  basePrice: number;
  tierPrice: number | null;
  /** The base unit of the variant this row is for. Absent from an API release before selling units, as is the list. */
  sellingUnitId?: number;
  /** The bigger units it is sold by, in the order they were added. */
  sellingUnits?: TierSellingUnitPriceView[];
}

/** The two prices of a bigger unit of a product on a price tier. */
export interface TierSellingUnitPriceView {
  sellingUnitId: number;
  unit: string;
  contains: number;
  basePrice: number;
  tierPrice: number | null;
}

export interface TierPricesView {
  id: number;
  name: string;
  active: boolean;
  products: TierProductPriceView[];
}

export interface OrderItemView {
  productName: string;
  /** The label its variant had when it was ordered, empty for none. Absent from an API release before variants. */
  variantLabel?: string;
  unit: string;
  quantity: number;
}

export interface OrderSummaryView {
  id: number;
  number: number;
  resellerId: number;
  resellerName: string;
  placedAt: string;
  deliveryDate: string;
  status: Status;
  total: number;
  /** That nothing is owed for it: false of a cancelled order. */
  paid: boolean;
  /**
   * What is paid of it, what is left, and how it stands (plan PI16). Absent from an API release before
   * payments, and from a reseller's order.
   */
  amountPaid?: number;
  amountDue?: number;
  paymentStatus?: PaymentStatus;
  note: string | null;
  /** Where it was placed, and is delivered from (plan PI15). Absent from an API release before branches had orders, and from a reseller's order. */
  branchId?: number;
  /** Lines in the order they were entered. */
  items: OrderItemView[];
}

/** The orders that have one status, and what they come to in pesos. */
export interface StatusCountView {
  count: number;
  total: number;
}

/** `GET /orders/counts`: by status, for one delivery date or all. Absent from an API release before paging. */
export interface OrderCountsView {
  placed: StatusCountView;
  confirmed: StatusCountView;
  delivered: StatusCountView;
  cancelled: StatusCountView;
  /** Earliest delivery date among the placed and confirmed orders counted; null when there is none. */
  earliestOpenDeliveryDate: string | null;
}

export interface OrderLineView {
  /** What was ordered. */
  sellingUnitId: number;
  productId: number;
  productName: string;
  /** The label its variant had when it was ordered or quoted, empty for none. Absent from an API release before variants. */
  variantLabel?: string;
  unit: string;
  /** Whether a quantity may have decimals. Absent from an API release before units could be edited. */
  fractional?: boolean;
  quantity: number;
  price: number;
  total: number;
}

export interface OrderEventView {
  at: string;
  fromStatus: Status;
  toStatus: Status;
  /** The order's paid flag after the event. */
  paid: boolean;
  actorType: "owner" | "reseller";
  /** The owner's display name, a reseller's name, or the business name on a reseller's link. */
  actorName: string | null;
  /**
   * What the person who acted is in the business; null for a reseller and on a link. Absent from an
   * API that has no staff: the owner was the only one who could act.
   */
  actorRole?: "owner" | "staff" | null;
}

export interface OrderView extends Omit<OrderSummaryView, "items"> {
  confirmedAt: string | null;
  deliveredAt: string | null;
  cancelledAt: string | null;
  /** When it was marked paid; null for an order that payments paid. */
  paidAt: string | null;
  /** Its newest 50 payments, voided ones too, and whether there are older ones. Absent as `amountPaid` is. */
  payments?: PaymentView[];
  morePayments?: boolean;
  /** What a reseller started to pay online, while it is not confirmed or was a test. Absent from an API release before online payments. */
  onlinePayment?: OrderOnlinePaymentView | null;
  lines: OrderLineView[];
  /** What was done to the order, oldest first; empty for orders changed before history began. */
  events: OrderEventView[];
}

/** An order as a reseller's link gets it. The API sends it no figure of what is paid or owed: a page of the link that read one would not compile. */
export type LinkOrderView = Omit<OrderView, "amountPaid" | "amountDue" | "paymentStatus" | "payments" | "morePayments" | "onlinePayment">;

export interface CatalogProductView {
  id: number;
  name: string;
  unit: string;
  /** Whether a quantity may have decimals. Absent from an API release before units could be edited. */
  fractional?: boolean;
  /** Least the reseller must order per delivery date; 0 means none. */
  minOrderQuantity: number;
  /** What the reseller has already ordered of it for the delivery date shown. */
  orderedQuantity: number;
  /** What it may be ordered by, its base unit first. */
  sellingUnits: CatalogSellingUnitView[];
}

export interface CatalogSellingUnitView {
  id: number;
  /** The product's variant it is of, and that variant's label, empty for none. Absent from an API release before variants. */
  variantId?: number;
  variantLabel?: string;
  unit: string;
  fractional: boolean;
  /** How many of the product's base unit it holds; 1 for that unit. */
  contains: number;
  price: number;
}

export interface RecentOrderView {
  id: number;
  number: number;
  deliveryDate: string;
  total: number;
  status: Status;
  placedAt: string;
}

export interface CatalogView {
  businessName: string;
  resellerName: string;
  deliveryDate: string;
  cutoff: string;
  /**
   * Whether an order placed now is accepted. Absent from an API release before V11, which the
   * web can meet for a while after a deploy: only `false` means closed.
   */
  orderingOpen?: boolean;
  /** When ordering next opens; null while it is open. */
  opensAt?: string | null;
  /** When ordering closes today; null while closed or with no hours. */
  closesAt?: string | null;
  products: CatalogProductView[];
  recentOrders: RecentOrderView[];
}

/** An ingredient of a recipe: a variant of any product, and how much of its unit a batch takes. */
export interface RecipeLineView {
  ingredientVariantId: number;
  productId: number;
  productName: string;
  variantLabel: string;
  unitName: string;
  fractional: boolean;
  quantity: number;
  /** False once the product or the variant is no longer in use. */
  active: boolean;
  /** Whether its stock is tracked; then what is on hand of it and how much of that is expired, else null. All absent from an API release before runs. */
  tracked?: boolean;
  onHand?: number | null;
  expired?: number | null;
}

/** What one variant is made of (plan PI13). */
export interface RecipeView {
  productId: number;
  variantId: number;
  productName: string;
  variantLabel: string;
  unitName: string;
  fractional: boolean;
  /** How many of its unit a batch makes; null when it has no recipe, which has no lines either. */
  yield: number | null;
  /** Whether its stock is tracked, and by lot. Both absent from an API release before runs. */
  tracked?: boolean;
  lotsTracked?: boolean;
  lines: RecipeLineView[];
}

/** What was made of a variant, under the names of then (plan PI13), as the list says it. */
export interface ProductionRecordRowView {
  id: number;
  at: string;
  /** The delivery date it was made for, or null. */
  forDate: string | null;
  /** Where it was made (plan PI15). Absent from an API release before branches. */
  branchId?: number;
  variantId: number;
  productName: string;
  variantLabel: string;
  unitName: string;
  produced: number;
  actorName: string | null;
  actorRole: "owner" | "staff";
}

/** The same with what went in. */
export interface ProductionRecordView extends ProductionRecordRowView {
  /** What a batch of its recipe made then; null when it had none. */
  yield: number | null;
  /** What names the lot it entered, as typed then: empty and null for none. */
  lotCode: string;
  expiresOn: string | null;
  lines: { ingredientVariantId: number; productName: string; variantLabel: string; unitName: string; planned: number; used: number }[];
}

export interface ProductionRecordInput {
  /** Where it was made (plan PI15): none for an API release before branches. */
  branchId?: number;
  variantId: number;
  produced: number;
  forDate?: string;
  lotCode?: string;
  expiresOn?: string;
  lines: { ingredientVariantId: number; used: number }[];
  idempotencyKey: string;
}

export interface RecipeInput {
  yield: number;
  lines: { ingredientVariantId: number; quantity: number }[];
}

export interface ProductionIngredientView {
  variantId: number;
  productId: number;
  productName: string;
  variantLabel: string;
  unit: string;
  needed: number;
  /** On hand, how much of that is expired and what is missing: null when its stock is not tracked. */
  onHand: number | null;
  expired: number | null;
  shortBy: number | null;
}

export interface ProductionRunView {
  date: string;
  lines: {
    productId: number;
    productName: string;
    /** Its variant, by its label now, empty for none. Absent from an API release before variants, as is the label. */
    variantId?: number;
    variantLabel?: string;
    unit: string;
    quantity: number;
    /** What was made of it for the date and what is left; null for a row in a unit its product no longer has. Absent from an API release before runs. */
    made?: number | null;
    left?: number | null;
    orderCount: number;
    /** Whether its variant has a recipe, what is on hand of it and how much of that is expired; the last two null when its stock is not tracked. All absent from an API release before recipes. */
    recipe?: boolean;
    onHand?: number | null;
    expired?: number | null;
  }[];
  /** What the lines with a recipe take together. Absent from an API release before recipes. */
  ingredients?: ProductionIngredientView[];
  unconfirmedCount: number;
}

export interface SettingsPreviewView {
  /** Delivery date of an order placed now with these settings. */
  deliveryDate: string;
  /** The cut-off that applies today, `12:00:00`. Absent from an API before the delivery calendar. */
  cutoff?: string;
  timeZone: string;
}

/** A weekday's own cut-off, 1 Monday to 7 Sunday, `12:00:00`. */
export interface DayCutoff {
  day: number;
  cutoff: string;
}

/** A day without delivery, its owner-only note, and the placed and confirmed orders still due on it. */
export interface BlackoutView {
  date: string;
  label: string;
  openOrders: number;
}

/** The owner's delivery calendar: weekdays with their own cut-off, and days without delivery from today on. */
export interface DeliveryCalendarView {
  cutoffs: DayCutoff[];
  blackouts: BlackoutView[];
}

/** `PUT /settings/delivery-calendar/cutoffs`: every weekday's own cut-off as `HH:mm`; none clears them. */
export interface DayCutoffsInput {
  cutoffs: { day: number; cutoff: string }[];
}

/**
 * application/problem+json from the API. `errors` maps a field's JSON path (`price`,
 * `lines[0].quantity`) to a message; it is empty when no single field is at fault.
 */
export interface Problem {
  status: number;
  title?: string;
  detail?: string;
  errors?: Record<string, string>;
}

export type QuoteStatus = "draft" | "sent" | "accepted" | "declined" | "expired" | "cancelled";

export interface QuoteLineView {
  /** What was ordered. */
  sellingUnitId: number;
  productId: number;
  productName: string;
  /** The label its variant had when it was ordered or quoted, empty for none. Absent from an API release before variants. */
  variantLabel?: string;
  unit: string;
  /** Whether a quantity may have decimals. Absent from an API release before units could be edited. */
  fractional?: boolean;
  quantity: number;
  price: number;
  total: number;
}

export interface QuoteSummaryView {
  id: number;
  number: number;
  resellerId: number;
  resellerName: string;
  createdAt: string;
  /** Delivery date of an order placed when the quote was created: an estimate. */
  deliveryDate: string;
  /** Last day the reseller can accept. */
  expiresOn: string;
  /** A sent quote reads as expired once its last day has passed. */
  status: QuoteStatus;
  total: number;
}

/** `GET /quotes/counts`: a sent quote past its last day counts as expired. */
export type QuoteCountsView = Record<QuoteStatus, number>;

export interface QuoteView extends QuoteSummaryView {
  note: string;
  /** The order that accepting this quote placed. */
  acceptedOrderId: number | null;
  sentAt: string | null;
  acceptedAt: string | null;
  declinedAt: string | null;
  cancelledAt: string | null;
  lines: QuoteLineView[];
}

export interface QuoteInput {
  resellerId: number;
  lines: (LineItem & { quantity: number })[];
  note?: string;
  /** Last day the reseller can accept, `YYYY-MM-DD` in the business timezone. */
  expiresOn: string;
}

export type DiscrepancyStatus = "open" | "approved" | "declined";
export type DiscrepancyParty = "owner" | "reseller";

export interface DiscrepancyLineView {
  /** What was ordered. */
  sellingUnitId: number;
  productId: number;
  productName: string;
  /** The label its variant had when it was ordered or quoted, empty for none. Absent from an API release before variants. */
  variantLabel?: string;
  unit: string;
  /** Whether a quantity may have decimals. Absent from an API release before units could be edited. */
  fractional?: boolean;
  orderedQuantity: number;
  receivedQuantity: number;
  price: number;
  /** Negative when more arrived than was ordered. */
  shortfallTotal: number;
}

export interface DiscrepancyView {
  id: number;
  orderId: number;
  orderNumber: number;
  filedBy: DiscrepancyParty;
  filedAt: string;
  status: DiscrepancyStatus;
  note: string;
  resolutionNote: string;
  resolvedBy: DiscrepancyParty | null;
  resolvedAt: string | null;
  /** Information only: the order's total and paid flag never change. Negative for over-delivery. */
  shortfallTotal: number;
  lines: DiscrepancyLineView[];
}

export interface DiscrepancySummaryView {
  id: number;
  orderId: number;
  orderNumber: number;
  resellerId: number;
  resellerName: string;
  filedBy: DiscrepancyParty;
  status: DiscrepancyStatus;
  shortfallTotal: number;
  filedAt: string;
}

/** Only the lines whose received quantity differs from the order are sent. */
export interface DiscrepancyInput {
  lines: (LineItem & { receivedQuantity: number })[];
  note?: string;
  idempotencyKey: string;
}

/** The stock of one variant in its product's base unit (plan PI11); `id` is the variant's. */
export interface StockRowView {
  id: number;
  /** The branch it is at (plan PI15). Absent from an API release before branches, and then the business has one. */
  branchId?: number;
  productId: number;
  productName: string;
  /** Empty for a variant without one. */
  variantLabel: string;
  unitName: string;
  /** Whether the variant and its product are both in use. */
  active: boolean;
  /** Whether goods in must name a lot. Absent from an API release before lots, as withoutLot is. */
  lotsTracked?: boolean;
  /** Below 0 after a delivery of more than was counted. */
  onHand: number;
  /** On hand less what is in its lots; below 0 when more left than the lots held. */
  withoutLot?: number;
  /** What is in lots whose last day is over. Absent from an API release before the expiring list. */
  expired?: number;
  /** What placed and confirmed orders hold. */
  committed: number;
  /** On hand less expired and committed. */
  available: number;
  /** What is still to come on the purchase orders that are ordered. Absent from an API release before receiving. */
  onOrder?: number;
  reorderPoint: number | null;
  low: boolean;
}

/** The stock of every variant of a product, whether it is tracked or not. */
export interface ProductStockView {
  productId: number;
  productName: string;
  tracked: boolean;
  /** Whether goods in must name a lot. Absent from an API release before lots. */
  lotsTracked?: boolean;
  unitName: string;
  fractional: boolean;
  variants: StockRowView[];
}

/** The reasons a person gives for stock that came in or went out. */
export type AdjustmentReason = "received" | "returned" | "damaged" | "spoiled" | "lost" | "own_use";

export interface StockMovementView {
  id: number;
  at: string;
  /** One of the API's reasons; a newer API may send one this page does not know. */
  reason: string;
  /** Below 0 for stock that left. */
  change: number;
  onHandAfter: number;
  /** Empty for none. */
  note: string;
  /** The order a delivery was of; null for any other reason. */
  orderId: number | null;
  orderNumber: number | null;
  /** Where it moved (plan PI15). Absent from an API release before branches. */
  branchId?: number;
  /** Who that order was of. Absent from an API release before the expiring list. */
  resellerName?: string | null;
  /** The lot it was of, null for the goods in none. All three are absent from an API release before lots. */
  lotId?: number | null;
  lotCode?: string | null;
  lotExpiresOn?: string | null;
  /** The run that made it or used it, null for any other reason. Absent from an API release before runs. */
  productionRunId?: number | null;
  /** The purchase order it was received for and who sold it, null for any other. All three are absent from an API release before receiving. */
  purchaseOrderId?: number | null;
  purchaseOrderNumber?: number | null;
  supplierName?: string | null;
  /** The transfer it was part of, and where that went or came from; null for any other. Both are absent from an API release before transfers. */
  transferId?: number | null;
  otherBranchId?: number | null;
  actorName: string | null;
  actorRole: "owner" | "staff";
}

/** Goods of a variant with one code and one expiry date (plan PI12). */
export interface LotView {
  id: number;
  /** The branch that holds it (plan PI15). Absent from an API release before branches. */
  branchId?: number;
  variantId: number;
  /** As typed off the pack, empty for none. */
  code: string;
  /** The last day it is good, `yyyy-MM-dd`, or null for none. */
  expiresOn: string | null;
  onHand: number;
  /** Whether that day is over, by the API's clock. */
  expired: boolean;
  /** Days it is good after today, below 0 once expired; null for no date. */
  daysLeft: number | null;
}

/** The lots of a variant that hold stock, the first to expire first. */
export interface LotsView {
  items: LotView[];
}

/** A lot, with the variant it is of. */
export interface LotDetailView extends LotView {
  productId: number;
  productName: string;
  variantLabel: string;
  unitName: string;
  createdAt: string;
}

/** A lot on its own page, with where else its goods are or were. */
export interface TracedLotView extends LotDetailView {
  /** The lots with its code and date at the other branches, those with nothing left too. Absent from an API release before transfers. */
  alsoAt?: AlsoAtView[];
}

export interface AlsoAtView {
  branchId: number;
  lotId: number;
  /** 0 for none left. */
  onHand: number;
}

/** Goods to go from one branch to another (plan PI15). The quantities are in the product's base unit. */
export interface TransferInput {
  fromBranchId: number;
  toBranchId: number;
  note?: string;
  /** What goes that is in no lot. */
  lines: { variantId: number; quantity: number }[];
  /** What goes of a lot. */
  lotLines?: { lotId: number; quantity: number }[];
  idempotencyKey: string;
}

/** What one transfer took, under the names of now. */
export interface TransferLineView {
  variantId: number;
  productName: string;
  variantLabel: string;
  unitName: string;
  quantity: number;
  /** The lot it was taken from, null for goods in none. */
  lotId: number | null;
  lotCode: string;
  expiresOn: string | null;
}

/** `GET /stock/transfers`: goods that went from one branch to another. Absent from an API release before transfers. */
export interface TransferView {
  id: number;
  fromBranchId: number;
  toBranchId: number;
  at: string;
  /** Empty for none. */
  note: string;
  actorName: string | null;
  actorRole: "owner" | "staff";
  lines: TransferLineView[];
}

/** What is expired or will be within the days, and the goods whose date no lot says. */
export interface ExpiringLotsView {
  days: number;
  /** How many lots there are; the first 100 are here, the soonest first. */
  count: number;
  items: LotDetailView[];
  /** How many variants have goods in no lot; the first 50 are here. */
  withoutLotCount: number;
  withoutLot: StockRowView[];
}

/** What an order was delivered of a variant from one lot; the lot is null for goods in none. */
export interface OrderLotView {
  variantId: number;
  productName: string;
  variantLabel: string;
  unitName: string;
  lotId: number | null;
  code: string | null;
  expiresOn: string | null;
  quantity: number;
}

export interface OrderLotsView {
  items: OrderLotView[];
}

/** What a movement of a lot made by hand left, and the movement. */
export interface LotChangeView {
  level: StockRowView;
  lot: LotView;
  movement: StockMovementView;
}

/** What a movement made by hand left, and the movement. */
export interface StockChangeView {
  level: StockRowView;
  movement: StockMovementView;
}

/** A placed or confirmed order that holds a variant, with how much of it in the base unit. */
export interface OpenOrderView {
  orderId: number;
  number: number;
  resellerName: string;
  deliveryDate: string;
  status: Status;
  baseQuantity: number;
}

/** How many open orders hold a variant, and the first 50 by delivery date. */
export interface OpenOrdersView {
  count: number;
  items: OpenOrderView[];
}

export interface StockAdjustmentInput {
  /** Where the goods are (plan PI15): the branch of the row shown, and none when an API release before branches gave it. */
  branchId?: number;
  reason: AdjustmentReason;
  quantity: number;
  note?: string;
  idempotencyKey: string;
}

export interface StockCountInput {
  /** As an adjustment has it. */
  branchId?: number;
  counted: number;
  /** What was shown as on hand: the API refuses the count when it is not that any more. */
  expectedOnHand: number;
  note?: string;
  idempotencyKey: string;
}

/** Goods that come in into the lot of a code, a date or both. */
export interface LotReceiptInput {
  /** As an adjustment has it. */
  branchId?: number;
  reason: AdjustmentReason;
  quantity: number;
  code?: string;
  /** `yyyy-MM-dd`. */
  expiresOn?: string;
  note?: string;
  idempotencyKey: string;
}

/** Goods on hand in no lot that go into the lot of a code, a date or both. */
export type LotSortInput = Omit<LotReceiptInput, "reason">;

/** The whole code and date a lot should have: one that is left out is none. */
export type LotCorrectionInput = Pick<LotReceiptInput, "code" | "expiresOn">;

/** A lot counted, with what it was shown to hold: the API refuses the count when that moved. */
export type LotCountInput = StockCountInput;

/** The count a product's stock starts from: one for each of its variants, retired ones too. */
export interface StockStartInput {
  counts: { variantId: number; branchId?: number; counted: number; expectedCommitted: number }[];
}

export interface ReorderPointInput {
  /** As an adjustment has it. */
  branchId?: number;
  /** Null for none. */
  reorderPoint: number | null;
}

/** Who the business buys from (plan PI14). Only the owner reads one. */
export interface SupplierView {
  id: number;
  name: string;
  /** Who to ask for; this, the address and the note are empty for none. */
  contactName: string;
  mobile: string | null;
  email: string | null;
  address: string;
  note: string;
  /** A retired one takes no new purchase order. */
  active: boolean;
}

/** The whole of a supplier: what is left out is none. */
export interface SupplierInput {
  name: string;
  contactName?: string;
  mobile?: string;
  email?: string;
  address?: string;
  note?: string;
}

export interface SupplierEditInput extends SupplierInput {
  /** Left out, the stored state is kept. */
  active?: boolean;
}

export type PurchaseOrderStatus = "draft" | "ordered" | "closed" | "cancelled";

/** A purchase order as the list says it (plan PI14). */
export interface PurchaseOrderRowView {
  id: number;
  /** Runs from 1 in each business. */
  number: number;
  status: PurchaseOrderStatus;
  /** Where the goods go (plan PI15). Absent from an API release before a second branch. */
  branchId?: number;
  supplierName: string;
  /** `yyyy-MM-dd`, or null for none. */
  expectedOn: string | null;
  total: number;
  createdAt: string;
}

/** What is bought of a variant, as it was called when the draft was last saved. */
export interface PurchaseOrderLineView {
  id: number;
  variantId: number;
  productName: string;
  /** Empty for a product with one variant. */
  variantLabel: string;
  /** The unit it is bought in, and whether that takes fractions. */
  unitId: number;
  unitName: string;
  fractional: boolean;
  /** How much of the product's own unit one of that unit contains. */
  contains: number;
  baseUnitName: string;
  quantity: number;
  /** Of one of the unit it is bought in. */
  cost: number;
  total: number;
  /** The quantity in the product's own unit. */
  baseQuantity: number;
  /** How much of that came, and how much did not, never below 0. Both are absent from an API release before receiving. */
  received?: number;
  outstanding?: number;
}

/** What is ordered of a supplier. Only the owner reads one. */
export interface PurchaseOrderView extends PurchaseOrderRowView {
  /** One more at each save of the draft: ordering names the one that was read. */
  revision: number;
  supplierId: number;
  note: string;
  orderedAt: string | null;
  /** When it was closed or cancelled. */
  closedAt: string | null;
  /** Who did, or received the last of it. These and what came are absent from an API release before receiving. */
  closedByName?: string | null;
  closedByRole?: "owner" | "staff" | null;
  progress?: PurchaseProgress;
  lines: PurchaseOrderLineView[];
  /** Oldest first. */
  receipts?: PurchaseReceiptView[];
}

/** How much of what was ordered came. */
export type PurchaseProgress = "none" | "partly" | "fully";

/** What is still to come, as its list says it: no cost and nothing of the supplier but the name. */
export interface ReceivingRowView {
  id: number;
  number: number;
  /** Where the goods go (plan PI15). Absent from an API release before a second branch. */
  branchId?: number;
  supplierName: string;
  /** `yyyy-MM-dd`, or null for none. */
  expectedOn: string | null;
  progress: PurchaseProgress;
}

/** What was ordered of a variant and came, in the product's own unit. */
export interface ReceivingLineView {
  id: number;
  variantId: number;
  productId: number;
  productName: string;
  /** Empty for a product with one variant. */
  variantLabel: string;
  /** The unit it is bought in, and how much of the product's own unit one contains. */
  unitName: string;
  contains: number;
  baseUnitName: string;
  baseFractional: boolean;
  ordered: number;
  received: number;
  /** Never below 0, also when more came than was ordered. */
  outstanding: number;
  /** Whether what is received goes into stock, and whether it names a lot. */
  tracked: boolean;
  lotsTracked: boolean;
}

/** Goods that came at one time, and who received them. */
export interface PurchaseReceiptView {
  id: number;
  at: string;
  /** The number of the supplier's delivery receipt, empty for none. */
  reference: string;
  actorName: string | null;
  actorRole: "owner" | "staff";
  lines: { lineId: number; baseQuantity: number; lotCode: string; expiresOn: string | null }[];
}

/** A purchase order as whoever receives it reads it: ordered, or closed by now. */
export interface ReceivingView extends ReceivingRowView {
  status: "ordered" | "closed";
  lines: ReceivingLineView[];
  /** Oldest first. */
  receipts: PurchaseReceiptView[];
}

export interface PurchaseReceiptInput {
  reference?: string;
  /** In the product's own unit, each with what was shown as received of its line before. */
  lines: { lineId: number; baseQuantity: number; expectedReceived: number; lotCode?: string; expiresOn?: string }[];
  idempotencyKey: string;
}

/** How a variant was last bought of a supplier, on what was ordered or closed. */
export interface PurchaseLastLineView {
  variantId: number;
  unitId: number;
  unitName: string;
  contains: number;
  cost: number;
}

/** The whole of a draft: what is left out is none, and the lines are all of them. */
export interface PurchaseOrderInput {
  /** Where the goods go (plan PI15), for a new one alone: it never changes. */
  branchId?: number;
  supplierId: number;
  /** `yyyy-MM-dd`. */
  expectedOn?: string;
  note?: string;
  lines: { variantId: number; unitId: number; contains: number; quantity: number; cost: number }[];
}

/** The areas of the audit log, as `GET /audit-log?area=` takes them. */
export type AuditArea = "catalog" | "resellers" | "settings" | "staff" | "quotes" | "purchasing";

/**
 * A field an audit log entry changed: what it was and what it became, null for nothing. A field
 * that never carries a value (a reseller's name or mobile number) has both null.
 */
export interface AuditChangeView {
  /** One of the API's fields; a newer API may send one this page does not know. */
  field: string;
  from: string | null;
  to: string | null;
}

/** Who changed what and when. The names are the records' names now; null for none or a record gone. */
export interface AuditEntryView {
  id: number;
  at: string;
  /** One of the API's actions; a newer API may send one this page does not know. */
  action: string;
  actorName: string | null;
  actorRole: "owner" | "staff";
  productName: string | null;
  tierName: string | null;
  resellerName: string | null;
  quoteNumber: number | null;
  staffName: string | null;
  unitName: string | null;
  /** The unit of the selling unit it is about. Absent from an API release before selling units. */
  sellingUnitUnit?: string | null;
  /** The label of the variant it is about, empty for none; null for no variant. Absent from an API release before variants. */
  variantLabel?: string | null;
  /** What it names of a purchase. Both absent from an API release before purchase orders. */
  supplierName?: string | null;
  purchaseOrderNumber?: number | null;
  /** The branch it is about, null for the whole business. Absent from an API release before a second branch. */
  branchId?: number | null;
  invitationId: number | null;
  changes: AuditChangeView[];
}

/** A delivered order on a statement of account. */
export interface StatementOrderView {
  id: number;
  number: number;
  deliveryDate: string;
  total: number;
  paid: boolean;
  /** Both absent from an API release before payments. */
  amountPaid?: number;
  amountDue?: number;
}

/** A payment on a statement of account. */
export interface StatementPaymentView {
  paidOn: string;
  method: PaymentMethod;
  /** Empty for none. */
  reference: string;
  amount: number;
}

/** A reseller's statement of account for a period of delivery dates, made at `generatedAt`. */
export interface StatementView {
  resellerId: number;
  resellerName: string;
  resellerMobile: string;
  from: string;
  to: string;
  generatedAt: string;
  orders: StatementOrderView[];
  delivered: number;
  paid: number;
  unpaid: number;
  /** What was paid on a day of the period, and what is owed and left over now. Absent from an API release before payments. */
  payments?: StatementPaymentView[];
  owed?: number;
  credit?: number;
}

export type PaymentStatus = "unpaid" | "part_paid" | "paid";

export type PaymentMethod = "cash" | "gcash" | "maya" | "bank_transfer" | "cheque" | "other";

/** So much of a payment for an order. */
export interface PaymentAllocationView {
  orderId: number;
  orderNumber: number;
  amount: number;
  /** False once the payment is voided or the order cancelled. */
  counted: boolean;
  at: string;
  /** The name now of who used credit for it. */
  byName?: string | null;
  /** Null for a line written with its payment. Absent from an API of before the use of credit. */
  byRole?: "owner" | "staff" | null;
}

/** That a payment was recorded by mistake. */
export interface PaymentVoidView {
  reason: string;
  at: string;
  byName: string | null;
}

/** Money that came from a reseller. */
export interface PaymentView {
  id: number;
  resellerId: number;
  amount: number;
  method: PaymentMethod;
  /** Empty for none, as `note`. */
  reference: string;
  note: string;
  paidOn: string;
  recordedAt: string;
  recordedByName: string | null;
  recordedByRole: "owner" | "staff";
  /** What of it is for no order that counts it: the reseller's credit. */
  unapplied: number;
  allocations: PaymentAllocationView[];
  voided: PaymentVoidView | null;
  /** Whether it came through PayMongo, and how as PayMongo names it, such as `qrph`; null when it did not say. Absent from an API release before online payments. */
  online?: boolean;
  onlineChannel?: string | null;
}

export interface PaymentLineInput {
  orderId: number;
  amount: number;
}

export interface PaymentInput {
  amount: number;
  method: PaymentMethod;
  reference: string;
  note: string;
  paidOn: string;
  idempotencyKey: string;
  allocations: PaymentLineInput[];
}

export interface PaymentVoidInput {
  reason: string;
}

/** An order that is not paid in full. */
export interface OpenReceivableView {
  id: number;
  number: number;
  deliveryDate: string;
  status: Exclude<Status, "cancelled">;
  total: number;
  amountPaid: number;
  amountDue: number;
}

/** What a reseller owes and has left over, and the first 200 orders that owe. */
export interface ReceivableView {
  resellerId: number;
  owed: number;
  credit: number;
  orders: OpenReceivableView[];
  moreOrders: boolean;
}

/** The business's PayMongo account. With a test key no money moves; `unreadable` is one whose stored key was lost. */
export interface OnlinePaymentsView {
  /** False when the server cannot keep a key: nothing can be connected. */
  available: boolean;
  state: "none" | "test" | "live" | "unreadable";
  connectedAt: string | null;
}

export interface OnlinePaymentsInput {
  secretKey: string;
}

/** What a reseller started to pay online: `open` until it is confirmed, `test_paid` once paid with a test key, which records nothing. */
export interface OrderOnlinePaymentView {
  state: "open" | "test_paid";
  amount: number;
  startedAt: string;
}

/** What can be paid online of an order, as its reseller's link is told. */
export interface OnlineOfferView {
  offered: boolean;
  /** Null when it is not offered. */
  amount: number | null;
  test: boolean;
  /** Whether a payment was started and is not confirmed yet: also when nothing more is offered. */
  waiting: boolean;
}

/** PayMongo's page where an order is paid. */
export interface CheckoutView {
  checkoutUrl: string;
}

/** What a reseller or a payer did that the members are told of. */
export type NotificationKind = "order_placed" | "order_cancelled" | "quote_accepted" | "quote_declined" | "discrepancy_reported" | "paid_online";

/** One of the last 30 days, in `GET /notifications`: absent from an API release before notifications. */
export interface NotificationView {
  id: number;
  /** A newer API may name a kind that is not one of these. */
  kind: NotificationKind;
  at: string;
  /** Null for a declined quote. */
  orderId: number | null;
  orderNumber: number | null;
  /** Null but for what was done with a quote. */
  quoteId: number | null;
  quoteNumber: number | null;
  resellerId: number;
  resellerName: string;
  branchId: number;
  /** Whether the caller has not marked it as read. */
  unread: boolean;
}

/** `GET /notifications/count`: absent from an API release before notifications. */
export interface NotificationCountView {
  /** What the caller has not marked as read, 100 for that or more. */
  unread: number;
}

/** Whether the caller gets notifications by email: absent from an API release before it. */
export interface NotificationSettingView {
  email: boolean;
  /** False when the server sends no email: it can only be turned off. */
  emailAvailable: boolean;
}

/** The business's Semaphore account, which texts to resellers go from: absent from an API release before texts. */
export interface SmsView {
  /** False when the server cannot keep a key: nothing can be connected. */
  available: boolean;
  /** Also false for an account whose stored key was lost. */
  connected: boolean;
  /** Null for the account's own sender name, and when not connected. */
  senderName: string | null;
  connectedAt: string | null;
}

export interface SmsInput {
  apiKey: string;
  /** Left out for the account's own. */
  senderName?: string;
}

/** `GET /sms-messages`: one text to a reseller. It carries neither the number nor the words. */
export interface SmsMessageView {
  id: number;
  kind: "confirmed" | "cancelled";
  /** A newer API may name a state, or a reason, that is not one of these. */
  state: "waiting" | "sent" | "failed" | "unknown" | "not_sent";
  /** Why it was not sent; null in every other state. */
  reason: "switched_off" | "blocked" | "not_connected" | "overtaken" | "expired" | "limit" | "no_number" | "refused_text" | null;
  at: string;
  orderId: number;
  orderNumber: number;
  resellerId: number;
  resellerName: string;
}
