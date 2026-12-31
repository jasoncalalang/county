package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * What a service returns: one record for each view the API sends, with the same components in the
 * same order but typed values (times, dates, enums) instead of wire text. The {@code api} package
 * turns them into views; they carry no tenant id.
 */
public final class Results {
  private Results() {}

  /** One page of a list; {@code nextCursor} is the key of the last row, or null at the end. */
  public record Page<T, K>(List<T> items, K nextCursor) {}

  public record User(long id, String displayName, String email) {}

  public record Me(String subject, User user, Business tenant, Role role) {}

  /** A staff member as the owner sees them; the name and address are the user's own, as stored. */
  public record StaffMember(long id, String displayName, String email, Instant joinedAt) {}

  public record StaffInvitation(long id, String email, Instant invitedAt, Instant expiresAt) {}

  public record Staff(List<StaffMember> staff, List<StaffInvitation> invitations) {}

  /** An invitation as the invited person sees it: the inviting business's name and nothing else. */
  public record OpenInvitation(long id, String businessName, Instant invitedAt, Instant expiresAt) {}

  public record Business(
      long id,
      String name,
      LocalTime cutoff,
      List<Integer> deliveryDays,
      LocalTime orderWindowStart,
      LocalTime orderWindowEnd,
      List<Integer> restrictedDays) {}

  /** A weekday's own cut-off: 1 Monday to 7 Sunday. */
  public record DayCutoff(int day, LocalTime cutoff) {}

  /** A day without delivery, with the owner's note and the placed and confirmed orders due on it. */
  public record Blackout(LocalDate date, String label, long openOrders) {}

  /** The owner's delivery calendar: cut-offs by weekday, and days without delivery from today on. */
  public record DeliveryCalendar(List<DayCutoff> cutoffs, List<Blackout> blackouts) {}

  public record SettingsPreview(LocalDate deliveryDate, LocalTime cutoff, String timeZone) {}

  /** One of a business's own units: its name, and whether it takes fractions (ADR 0017). */
  public record Unit(long id, String name, boolean fractional, boolean active) {}

  /** A product; its price is null when it comes in several variants, each with its own. */
  public record Product(
      long id,
      String name,
      String unit,
      long unitId,
      boolean fractional,
      BigDecimal price,
      boolean active,
      BigDecimal minOrderQuantity,
      boolean stockTracked,
      boolean lotsTracked,
      List<Variant> variants,
      List<SellingUnit> sellingUnits) {}

  /** A size or kind a product comes in; its label is empty while it is the only one. */
  public record Variant(long id, long productId, String label, boolean active) {}

  /** The stock of a product's variants, tracked or not, in its base unit. */
  public record ProductStock(
      long productId,
      String productName,
      boolean tracked,
      boolean lotsTracked,
      String unitName,
      boolean fractional,
      List<StockRow> variants) {}

  /**
   * The stock of one variant, whose id it has, at one branch, in its product's base unit: what is
   * on hand, what of it is in no lot, which may be below 0, what of it is expired, what open orders
   * hold of it and what is left to sell. It is active when its product is in use too. The reorder
   * point is null for none.
   */
  public record StockRow(
      long id,
      long branchId,
      long productId,
      String productName,
      String variantLabel,
      String unitName,
      boolean active,
      boolean lotsTracked,
      BigDecimal onHand,
      BigDecimal withoutLot,
      BigDecimal expired,
      BigDecimal committed,
      BigDecimal available,
      BigDecimal reorderPoint,
      boolean low,
      BigDecimal onOrder) {}

  /**
   * What a variant is made of, in its product's base unit: a batch makes the yield, null for no
   * recipe. The names and units are today's.
   */
  public record Recipe(
      long productId,
      long variantId,
      String productName,
      String variantLabel,
      String unitName,
      boolean fractional,
      boolean tracked,
      boolean lotsTracked,
      BigDecimal yield,
      List<RecipeLine> lines) {
    /** The recipe alone, with nothing said of the stock of what it makes. */
    public Recipe(
        long productId,
        long variantId,
        String productName,
        String variantLabel,
        String unitName,
        boolean fractional,
        BigDecimal yield,
        List<RecipeLine> lines) {
      this(
          productId,
          variantId,
          productName,
          variantLabel,
          unitName,
          fractional,
          false,
          false,
          yield,
          lines);
    }
  }

  /**
   * How much of an ingredient a batch takes. It is active when its product is in use too. What is
   * on hand and what of that is expired are null when it is not tracked, or while two branches are
   * open.
   */
  public record RecipeLine(
      long ingredientVariantId,
      long productId,
      String productName,
      String variantLabel,
      String unitName,
      boolean fractional,
      BigDecimal quantity,
      boolean active,
      boolean tracked,
      BigDecimal onHand,
      BigDecimal expired) {
    /** The line alone, with nothing said of the ingredient's stock. */
    public RecipeLine(
        long ingredientVariantId,
        long productId,
        String productName,
        String variantLabel,
        String unitName,
        boolean fractional,
        BigDecimal quantity,
        boolean active) {
      this(
          ingredientVariantId,
          productId,
          productName,
          variantLabel,
          unitName,
          fractional,
          quantity,
          active,
          false,
          null,
          null);
    }
  }

  /**
   * One change of a variant's stock, with who made it: their name now, or null for none, and
   * whether they are the owner. The order, and the reseller it is of, are of a delivery and of
   * nothing else, and the run is of what was made and used; the lot is null for goods in none.
   */
  public record StockMovement(
      long id,
      long branchId,
      Instant at,
      StockRules.Reason reason,
      BigDecimal change,
      BigDecimal onHandAfter,
      String note,
      Long orderId,
      Long orderNumber,
      String resellerName,
      Long lotId,
      String lotCode,
      LocalDate lotExpiresOn,
      Long productionRunId,
      Long purchaseOrderId,
      Long purchaseOrderNumber,
      String supplierName,
      Long transferId,
      Long otherBranchId,
      String actorName,
      Role actorRole) {}

  /** An open order that holds a variant, with how much of it in the base unit. */
  public record OpenOrder(
      long orderId,
      long number,
      long branchId,
      String resellerName,
      LocalDate deliveryDate,
      OrderRules.Status status,
      BigDecimal baseQuantity) {}

  /** How many open orders hold a variant, and the first of them by delivery date. */
  public record OpenOrders(long count, List<OpenOrder> items) {}

  /** What a movement made by hand left of a variant, and the movement. */
  public record StockChange(StockRow level, StockMovement movement) {}

  /**
   * Goods of a variant with one code, empty for none, and one expiry date, null for none: how much
   * of it there is, whether it is expired, and how many days it is good after today.
   */
  public record Lot(
      long id,
      long variantId,
      long branchId,
      String code,
      LocalDate expiresOn,
      BigDecimal onHand,
      boolean expired,
      Integer daysLeft) {}

  public record Lots(List<Lot> items) {}

  /**
   * A lot, as {@link Lot} has it, with what it is of, in whose base unit it is counted, and when it
   * was first made.
   */
  public record LotDetail(
      long id,
      long variantId,
      long branchId,
      String code,
      LocalDate expiresOn,
      BigDecimal onHand,
      boolean expired,
      Integer daysLeft,
      long productId,
      String productName,
      String variantLabel,
      String unitName,
      Instant createdAt) {}

  /**
   * The lots that are expired or will be within so many days, and the variants of products tracked
   * by lot with goods in no lot, whose date nobody knows: the first of each, and how many in all.
   */
  public record ExpiringLots(
      int days,
      long count,
      List<LotDetail> items,
      long withoutLotCount,
      List<StockRow> withoutLot) {}

  /**
   * How much of a variant an order was delivered from one lot, in its product's base unit; the lot,
   * its code and its date are null for what was in no lot.
   */
  public record OrderLot(
      long variantId,
      String productName,
      String variantLabel,
      String unitName,
      Long lotId,
      String code,
      LocalDate expiresOn,
      BigDecimal quantity) {}

  public record OrderLots(List<OrderLot> items) {}

  /** What a movement of a lot made by hand left of its variant and of the lot, and the movement. */
  public record LotChange(StockRow level, Lot lot, StockMovement movement) {}

  /** A unit a product is sold by, with how many of its base unit it contains and its own price. */
  public record SellingUnit(
      long id,
      long variantId,
      String variantLabel,
      long unitId,
      String unit,
      boolean fractional,
      int contains,
      BigDecimal price,
      boolean active) {}

  public record PriceTier(long id, String name, boolean active) {}

  /** A variant's prices on a tier: its base unit's, and those of the bigger units it is sold by. */
  public record TierProductPrice(
      long productId,
      String productName,
      long variantId,
      String variantLabel,
      long sellingUnitId,
      String unit,
      BigDecimal basePrice,
      BigDecimal tierPrice,
      List<TierSellingUnitPrice> sellingUnits) {}

  public record TierSellingUnitPrice(
      long sellingUnitId, String unit, int contains, BigDecimal basePrice, BigDecimal tierPrice) {}

  public record TierPrices(long id, String name, boolean active, List<TierProductPrice> products) {}

  /**
   * A variant to make for a date, what of that was made for it and what is left, whether it is made
   * by a recipe, and what is on hand of it: null when it is not tracked, or while two branches are
   * open. All but the quantity is null, and no recipe makes it, when its lines are in a unit its
   * product no longer has.
   */
  public record ProductionLine(
      long productId,
      String productName,
      long variantId,
      String variantLabel,
      String unit,
      BigDecimal quantity,
      BigDecimal made,
      BigDecimal left,
      long orderCount,
      boolean recipe,
      BigDecimal onHand,
      BigDecimal expired) {}

  /**
   * What everything to make takes of an ingredient, and how much of that is not there: on hand,
   * expired and short are null when it is not tracked, or while two branches are open.
   */
  public record ProductionIngredient(
      long variantId,
      long productId,
      String productName,
      String variantLabel,
      String unit,
      BigDecimal needed,
      BigDecimal onHand,
      BigDecimal expired,
      BigDecimal shortBy) {}

  public record ProductionRun(
      LocalDate date,
      List<ProductionLine> lines,
      List<ProductionIngredient> ingredients,
      long unconfirmedCount) {}

  /**
   * What was made of a variant, by whom, for which day if any, and what went in, under the names of
   * then. The yield is what a batch of its recipe made then, null for none. The code and the date
   * are those typed for the lot it entered, whatever that is called now.
   */
  public record ProductionRecord(
      long id,
      long branchId,
      Instant at,
      LocalDate forDate,
      long variantId,
      String productName,
      String variantLabel,
      String unitName,
      BigDecimal produced,
      String actorName,
      Role actorRole,
      BigDecimal yield,
      String lotCode,
      LocalDate expiresOn,
      List<ProductionRecordLine> lines) {}

  /** What a list says of a run: what was made and by whom, not what went in. */
  public record ProductionRecordRow(
      long id,
      long branchId,
      Instant at,
      LocalDate forDate,
      long variantId,
      String productName,
      String variantLabel,
      String unitName,
      BigDecimal produced,
      String actorName,
      Role actorRole) {}

  /** What the recipe asked for of an ingredient, and what was used of it. */
  public record ProductionRecordLine(
      long ingredientVariantId,
      String productName,
      String variantLabel,
      String unitName,
      BigDecimal planned,
      BigDecimal used) {}

  /** A delivered order as a statement of account lists it. */
  public record StatementOrder(
      long id, long number, LocalDate deliveryDate, BigDecimal total, boolean paid) {}

  /**
   * A reseller's statement of account for a period (plan PI8): their delivered orders by delivery
   * date then number, what they come to, and when the statement was made. It has no number.
   */
  public record Statement(
      long resellerId,
      String resellerName,
      String resellerMobile,
      LocalDate from,
      LocalDate to,
      Instant generatedAt,
      List<StatementOrder> orders,
      BigDecimal delivered,
      BigDecimal paid,
      BigDecimal unpaid) {}

  /**
   * The order link is text: {@code Resellers} owns the public URL it is built on. What the reseller
   * owes and has left over is given by the list, and is null in every other answer.
   */
  public record Reseller(
      long id,
      String name,
      String mobile,
      ResellerStatus status,
      String token,
      String orderLink,
      Instant linkExpiresAt,
      Instant lastOrderAt,
      Long priceTierId,
      List<Integer> deliveryDays,
      long branchId,
      BigDecimal owed,
      BigDecimal credit) {}

  /** A unit a reseller may order a product by, at the reseller's price. */
  public record CatalogSellingUnit(
      long id,
      long variantId,
      String variantLabel,
      String unit,
      boolean fractional,
      int contains,
      BigDecimal price) {}

  /** A product a reseller may order. The minimum and what is ordered are in its base unit. */
  public record CatalogProduct(
      long id,
      String name,
      String unit,
      boolean fractional,
      BigDecimal minOrderQuantity,
      BigDecimal orderedQuantity,
      List<CatalogSellingUnit> sellingUnits) {}

  public record OrderLine(
      long sellingUnitId,
      long productId,
      String productName,
      String variantLabel,
      String unit,
      boolean fractional,
      BigDecimal quantity,
      BigDecimal price,
      BigDecimal total) {}

  public record OrderItem(
      String productName, String variantLabel, String unit, BigDecimal quantity) {}

  public record OrderSummary(
      long id,
      long number,
      long branchId,
      long resellerId,
      String resellerName,
      Instant placedAt,
      LocalDate deliveryDate,
      OrderRules.Status status,
      BigDecimal total,
      boolean paid,
      BigDecimal amountPaid,
      BigDecimal amountDue,
      PaymentRules.State paymentStatus,
      String note,
      List<OrderItem> items) {}

  /** How many orders have a status, and what they come to. */
  public record StatusCount(long count, BigDecimal total) {}

  /** The orders of one delivery date, or of all, by status; the earliest date still to do or null. */
  public record OrderCounts(
      StatusCount placed,
      StatusCount confirmed,
      StatusCount delivered,
      StatusCount cancelled,
      LocalDate earliestOpenDeliveryDate) {}

  public record RecentOrder(
      long id,
      long number,
      LocalDate deliveryDate,
      BigDecimal total,
      OrderRules.Status status,
      Instant placedAt) {}

  public record OrderEvent(
      Instant at,
      OrderRules.Status fromStatus,
      OrderRules.Status toStatus,
      boolean paid,
      OrderRules.Actor actorType,
      String actorName,
      Role actorRole) {}

  public record Order(
      long id,
      long resellerId,
      String resellerName,
      long number,
      Instant placedAt,
      LocalDate deliveryDate,
      OrderRules.Status status,
      BigDecimal total,
      String note,
      boolean paid,
      Instant confirmedAt,
      Instant deliveredAt,
      Instant cancelledAt,
      Instant paidAt,
      List<OrderLine> lines,
      List<OrderEvent> events) {}

  public record Catalog(
      String businessName,
      String resellerName,
      LocalDate deliveryDate,
      LocalTime cutoff,
      boolean orderingOpen,
      Instant opensAt,
      Instant closesAt,
      List<CatalogProduct> products,
      List<RecentOrder> recentOrders) {}

  public record QuoteLine(
      long sellingUnitId,
      long productId,
      String productName,
      String variantLabel,
      String unit,
      boolean fractional,
      BigDecimal quantity,
      BigDecimal price,
      BigDecimal total) {}

  /** The quotes of a business by status, as read on a day: a sent quote past its day is expired. */
  public record QuoteCounts(
      long draft, long sent, long accepted, long declined, long expired, long cancelled) {}

  public record QuoteSummary(
      long id,
      long number,
      long resellerId,
      String resellerName,
      Instant createdAt,
      LocalDate deliveryDate,
      LocalDate expiresOn,
      QuoteRules.Status status,
      BigDecimal total) {}

  /** The status is the one a reader sees: a sent quote past its last day is already expired. */
  public record Quote(
      long id,
      long resellerId,
      String resellerName,
      long number,
      Instant createdAt,
      LocalDate deliveryDate,
      LocalDate expiresOn,
      QuoteRules.Status status,
      BigDecimal total,
      String note,
      Long acceptedOrderId,
      Instant sentAt,
      Instant acceptedAt,
      Instant declinedAt,
      Instant cancelledAt,
      List<QuoteLine> lines) {}

  public record DiscrepancyLine(
      long sellingUnitId,
      long productId,
      String productName,
      String variantLabel,
      String unit,
      boolean fractional,
      BigDecimal orderedQuantity,
      BigDecimal receivedQuantity,
      BigDecimal price,
      BigDecimal shortfallTotal) {}

  public record Discrepancy(
      long id,
      long orderId,
      long orderNumber,
      OrderRules.Actor filedBy,
      Instant filedAt,
      DiscrepancyRules.Status status,
      String note,
      String resolutionNote,
      OrderRules.Actor resolvedBy,
      Instant resolvedAt,
      BigDecimal shortfallTotal,
      List<DiscrepancyLine> lines) {}

  public record DiscrepancySummary(
      long id,
      long orderId,
      long orderNumber,
      long resellerId,
      String resellerName,
      OrderRules.Actor filedBy,
      DiscrepancyRules.Status status,
      BigDecimal shortfallTotal,
      Instant filedAt) {}

  /**
   * One audit log entry as the owner reads it: who, when, what, the names it refers to as they are
   * now (null for none, or a record gone), and the fields it changed.
   */
  public record AuditEntry(
      long id,
      Instant at,
      Audit.Action action,
      String actorName,
      Role actorRole,
      String productName,
      String tierName,
      String resellerName,
      Long quoteNumber,
      String staffName,
      Long invitationId,
      String unitName,
      String sellingUnitUnit,
      String variantLabel,
      String supplierName,
      Long purchaseOrderNumber,
      Long branchId,
      List<AuditChange> changes) {}

  public record AuditChange(Audit.Field field, String from, String to) {}

  /** What a file import created. */
  public record ImportSummary(int created) {}
}
