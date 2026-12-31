package ph.com.ridgewell.county.api;

import java.math.BigDecimal;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** Explicit wire contracts: entities are never serialized by resource methods. */
public final class Views {
  private Views() {}

  /** One page of a list. A null cursor is the end of the list. */
  public record Page<T>(
      List<T> items,
      @Schema(
              nullable = true,
              description = "The after value that asks for the next page; null at the end")
          String nextCursor) {}

  @Schema(name = "UserView")
  public record User(
      long id,
      @Schema(nullable = true) String displayName,
      @Schema(nullable = true) String email) {}

  @Schema(name = "MeView")
  public record Me(
      String subject,
      User user,
      @Schema(nullable = true) Business tenant,
      @Schema(
              enumeration = {"owner", "staff"},
              nullable = true,
              description = "What the caller is in that business; null with no business")
          String role) {}

  @Schema(name = "StaffMemberView")
  public record StaffMember(
      long id,
      @Schema(nullable = true) String displayName,
      @Schema(nullable = true) String email,
      @Schema(format = "date-time") String joinedAt) {}

  @Schema(name = "StaffInvitationView")
  public record StaffInvitation(
      long id,
      String email,
      @Schema(format = "date-time") String invitedAt,
      @Schema(format = "date-time") String expiresAt) {}

  @Schema(name = "StaffView")
  public record Staff(List<StaffMember> staff, List<StaffInvitation> invitations) {}

  @Schema(name = "OpenInvitationView")
  public record OpenInvitation(
      long id,
      String businessName,
      @Schema(format = "date-time") String invitedAt,
      @Schema(format = "date-time") String expiresAt) {}

  @Schema(name = "BusinessView")
  public record Business(
      long id,
      String name,
      @Schema(format = "time") String cutoff,
      List<Integer> deliveryDays,
      @Schema(format = "time", nullable = true, description = "When ordering opens each day")
          String orderWindowStart,
      @Schema(format = "time", nullable = true, description = "When ordering closes each day")
          String orderWindowEnd,
      @Schema(description = "Weekdays, 1 Monday to 7 Sunday, on which orders are not taken")
          List<Integer> restrictedDays) {}

  @Schema(name = "UnitView", description = "One of the business's own units")
  public record Unit(
      long id,
      String name,
      @Schema(description = "Whether a quantity may have decimals; set once, when the unit is made")
          boolean fractional,
      @Schema(description = "A retired unit cannot be picked for a product") boolean active) {}

  @Schema(name = "ProductView")
  public record Product(
      long id,
      String name,
      String unit,
      long unitId,
      boolean fractional,
      @Schema(
              nullable = true,
              description =
                  "The price of its base unit, 0 while that never had one; null when it comes in"
                      + " several variants")
          BigDecimal price,
      boolean active,
      @Schema(description = "Least a reseller must order per delivery date; 0 means none")
          BigDecimal minOrderQuantity,
      @Schema(description = "Whether its stock is counted") boolean stockTracked,
      @Schema(description = "Whether goods in must name a lot") boolean lotsTracked,
      @Schema(description = "The sizes or kinds it comes in, retired ones too, by id")
          List<Variant> variants,
      @Schema(
              description =
                  "The units its variants are sold by: of each its base unit, then the bigger ones"
                      + " in the order they were added")
          List<SellingUnit> sellingUnits) {}

  @Schema(name = "VariantView", description = "A size or kind a product comes in")
  public record Variant(
      long id,
      long productId,
      @Schema(description = "Empty while it is the product's only one") String label,
      @Schema(description = "A retired one cannot be ordered") boolean active) {}

  @Schema(
      name = "ProductStockView",
      description = "The stock of a product's variants, tracked or not, in its base unit")
  public record ProductStock(
      long productId,
      String productName,
      boolean tracked,
      @Schema(description = "Whether goods in must name a lot") boolean lotsTracked,
      String unitName,
      @Schema(description = "Whether a quantity may have decimals") boolean fractional,
      @Schema(description = "Retired ones too, by id") List<StockRow> variants) {}

  @Schema(name = "RecipeView", description = "What a variant is made of")
  public record Recipe(
      long productId,
      long variantId,
      String productName,
      @Schema(description = "Empty for none") String variantLabel,
      String unitName,
      @Schema(description = "Whether the yield may have decimals") boolean fractional,
      @Schema(description = "Whether its stock is tracked") boolean tracked,
      @Schema(description = "Whether what is made of it must name a lot") boolean lotsTracked,
      @Schema(nullable = true, description = "What a batch makes, in unitName; null for no recipe")
          BigDecimal yield,
      @Schema(description = "By product, then by variant") List<RecipeLine> lines) {}

  @Schema(name = "RecipeLineView", description = "An ingredient and how much of it a batch takes")
  public record RecipeLine(
      long ingredientVariantId,
      long productId,
      String productName,
      @Schema(description = "Empty for none") String variantLabel,
      String unitName,
      @Schema(description = "Whether the quantity may have decimals") boolean fractional,
      @Schema(description = "In unitName") BigDecimal quantity,
      @Schema(description = "Whether the variant and its product are both in use") boolean active,
      @Schema(description = "Whether its stock is tracked") boolean tracked,
      @Schema(nullable = true, description = UNKNOWN_STOCK) BigDecimal onHand,
      @Schema(nullable = true, description = "How much of what is on hand is expired; null with it")
          BigDecimal expired) {}

  @Schema(
      name = "StockRowView",
      description = "The stock of one variant at one branch, in its product's base unit")
  public record StockRow(
      @Schema(description = "The variant's id") long id,
      @Schema(description = "Where this stock is") long branchId,
      long productId,
      String productName,
      @Schema(description = "Empty for none") String variantLabel,
      String unitName,
      @Schema(description = "Whether the variant and its product are both in use") boolean active,
      @Schema(description = "Whether goods in must name a lot") boolean lotsTracked,
      @Schema(description = "Below 0 after a delivery of more than was counted") BigDecimal onHand,
      @Schema(
              description =
                  "On hand less what is in its lots; below 0 when more left than the lots held")
          BigDecimal withoutLot,
      @Schema(description = "What is in lots whose last day was before today, in Manila")
          BigDecimal expired,
      @Schema(description = "What placed and confirmed orders hold") BigDecimal committed,
      @Schema(
              description =
                  "On hand less expired and committed; below 0 when more is promised than can be"
                      + " sold")
          BigDecimal available,
      @Schema(nullable = true, description = "Order again at this much available; null for none")
          BigDecimal reorderPoint,
      @Schema(
              description =
                  "Whether what is available is at the reorder point or below it, for a tracked"
                      + " variant in use")
          boolean low,
      @Schema(
              description =
                  "What is still to come on ordered purchase orders; it is not available yet")
          BigDecimal onOrder) {}

  @Schema(name = "StockMovementView", description = "One change of a variant's stock")
  public record StockMovement(
      long id,
      @Schema(description = "Where the stock was moved") long branchId,
      @Schema(format = "date-time") String at,
      @Schema(
              enumeration = {
                "opening",
                "count",
                "received",
                "returned",
                "damaged",
                "spoiled",
                "lost",
                "own_use",
                "delivered",
                "lotted",
                "produced",
                "used",
                "transfer_out",
                "transfer_in"
              })
          String reason,
      @Schema(description = "Below 0 for stock that left") BigDecimal change,
      BigDecimal onHandAfter,
      @Schema(description = "Empty for none") String note,
      @Schema(nullable = true, description = "The order delivered; null for any other reason")
          Long orderId,
      @Schema(nullable = true) Long orderNumber,
      @Schema(nullable = true, description = "Who that order was of, as they are called now")
          String resellerName,
      @Schema(nullable = true, description = "The lot it was of; null for goods in no lot")
          Long lotId,
      @Schema(nullable = true, description = "That lot's code, empty for none") String lotCode,
      @Schema(format = "date", nullable = true, description = "That lot's expiry date, if any")
          String lotExpiresOn,
      @Schema(
              nullable = true,
              description = "What was made, or what it was used to make; null for any other reason")
          Long productionRunId,
      @Schema(
              nullable = true,
              description = "The purchase order it was received of; null for any other movement")
          Long purchaseOrderId,
      @Schema(nullable = true) Long purchaseOrderNumber,
      @Schema(nullable = true, description = "Its supplier, as they were called when it was ordered")
          String supplierName,
      @Schema(nullable = true, description = "The transfer it was part of; null for any other reason")
          Long transferId,
      @Schema(nullable = true, description = "Where that transfer went, or came from")
          Long otherBranchId,
      @Schema(nullable = true, description = "The name now of who made it") String actorName,
      @Schema(enumeration = {"owner", "staff"}) String actorRole) {}

  @Schema(name = "OpenOrderView", description = "A placed or confirmed order that holds a variant")
  public record OpenOrder(
      long orderId,
      long number,
      @Schema(description = "Where it is delivered from") long branchId,
      String resellerName,
      @Schema(format = "date") String deliveryDate,
      @Schema(enumeration = {"placed", "confirmed"}) String status,
      @Schema(description = "How much of the variant it holds, in the base unit")
          BigDecimal baseQuantity) {}

  @Schema(name = "OpenOrdersView")
  public record OpenOrders(
      @Schema(description = "How many hold the variant") long count,
      @Schema(description = "The first 50, by delivery date then number") List<OpenOrder> items) {}

  @Schema(name = "StockChangeView", description = "What a movement left, and the movement")
  public record StockChange(StockRow level, StockMovement movement) {}

  @Schema(name = "LotView", description = "Goods of a variant with one code and one expiry date")
  public record Lot(
      long id,
      long variantId,
      @Schema(description = "Where it is") long branchId,
      @Schema(description = "As typed off the pack, empty for none") String code,
      @Schema(format = "date", nullable = true, description = "The last day it is good; null for none")
          String expiresOn,
      @Schema(description = "In the product's base unit") BigDecimal onHand,
      @Schema(description = "Whether its last day was before today, in Manila") boolean expired,
      @Schema(
              nullable = true,
              description = "Days it is good after today; below 0 once expired, null for no date")
          Integer daysLeft) {}

  @Schema(name = "LotsView")
  public record Lots(
      @Schema(description = "Those with stock, the first to expire first and the undated last")
          List<Lot> items) {}

  @Schema(name = "LotDetailView", description = "A lot, with the variant it is of")
  public record LotDetail(
      long id,
      long variantId,
      @Schema(description = "Where it is") long branchId,
      @Schema(description = "As typed off the pack, empty for none") String code,
      @Schema(format = "date", nullable = true, description = "The last day it is good; null for none")
          String expiresOn,
      @Schema(description = "In the product's base unit") BigDecimal onHand,
      @Schema(description = "Whether its last day was before today, in Manila") boolean expired,
      @Schema(
              nullable = true,
              description = "Days it is good after today; below 0 once expired, null for no date")
          Integer daysLeft,
      long productId,
      String productName,
      @Schema(description = "Empty for none") String variantLabel,
      String unitName,
      @Schema(format = "date-time") String createdAt) {}

  @Schema(name = "ExpiringLotsView")
  public record ExpiringLots(
      @Schema(description = "How many days ahead it looks") int days,
      @Schema(description = "How many lots there are, shown here or not") long count,
      @Schema(
              description =
                  "The lots with stock that are expired or will be within the days, the first to"
                      + " expire first: at most 100")
          List<LotDetail> items,
      @Schema(description = "How many there are with goods in no lot, shown here or not")
          long withoutLotCount,
      @Schema(
              description =
                  "The variants of products tracked by lot whose goods in no lot are above or"
                      + " below 0: at most 50")
          List<StockRow> withoutLot) {}

  @Schema(name = "OrderLotView", description = "What an order was delivered of a variant from one lot")
  public record OrderLot(
      long variantId,
      String productName,
      @Schema(description = "Empty for none") String variantLabel,
      String unitName,
      @Schema(nullable = true, description = "Null for goods in no lot") Long lotId,
      @Schema(nullable = true, description = "That lot's code, empty for none") String code,
      @Schema(format = "date", nullable = true, description = "That lot's expiry date, if any")
          String expiresOn,
      @Schema(description = "In the product's base unit") BigDecimal quantity) {}

  @Schema(name = "OrderLotsView")
  public record OrderLots(
      @Schema(
              description =
                  "In the order they were taken; none for an order that is not delivered or whose"
                      + " products were not tracked then")
          List<OrderLot> items) {}

  @Schema(
      name = "LotChangeView",
      description = "What a movement left of the variant and of the lot, and the movement")
  public record LotChange(StockRow level, Lot lot, StockMovement movement) {}

  @Schema(name = "SellingUnitView", description = "A unit a product is sold by")
  public record SellingUnit(
      long id,
      @Schema(description = "The variant of the product that is sold by it") long variantId,
      @Schema(description = "That variant's label, empty for none") String variantLabel,
      long unitId,
      String unit,
      boolean fractional,
      @Schema(description = "How many of the product's base unit it holds; 1 for the base unit")
          int contains,
      @Schema(description = "0 while it has never had a price; such a unit is not active")
          BigDecimal price,
      @Schema(description = "A retired one cannot be ordered") boolean active) {}

  @Schema(name = "CatalogSellingUnitView")
  public record CatalogSellingUnit(
      long id,
      long variantId,
      @Schema(description = "That variant's label, empty for none") String variantLabel,
      String unit,
      boolean fractional,
      @Schema(description = "How many of the product's base unit it contains; 1 for that unit")
          int contains,
      @Schema(description = "The reseller's price for one") BigDecimal price) {}

  @Schema(name = "CatalogProductView")
  public record CatalogProduct(
      long id,
      String name,
      @Schema(description = "The base unit's name; both quantities are counted in it") String unit,
      boolean fractional,
      @Schema(description = "Least the reseller must order per delivery date; 0 means none")
          BigDecimal minOrderQuantity,
      @Schema(
              description =
                  "What the reseller has already ordered of this product for the delivery date,"
                      + " without cancelled orders")
          BigDecimal orderedQuantity,
      @Schema(description = "What it may be ordered by, the base unit first; retired ones are left out")
          List<CatalogSellingUnit> sellingUnits) {}

  @Schema(name = "ResellerView")
  public record Reseller(
      long id,
      String name,
      String mobile,
      @Schema(enumeration = {"invited", "active", "blocked"}) String status,
      String token,
      String orderLink,
      @Schema(format = "date-time") String linkExpiresAt,
      @Schema(format = "date-time", nullable = true) String lastOrderAt,
      @Schema(nullable = true) Long priceTierId,
      @Schema(description = "The days this reseller takes deliveries, ascending; none follows the business's")
          List<Integer> deliveryDays,
      @Schema(description = "The branch the reseller orders from") long branchId,
      @Schema(
              nullable = true,
              description =
                  "What is still to be paid of their delivered orders; null but in the list")
          BigDecimal owed,
      @Schema(
              nullable = true,
              description = "What they paid that is for no order; null but in the list")
          BigDecimal credit) {}

  @Schema(name = "PriceTierView")
  public record PriceTier(long id, String name, boolean active) {}

  @Schema(
      name = "TierProductPriceView",
      description = "A variant's prices on a tier: its base unit's, and those of its bigger units")
  public record TierProductPrice(
      long productId,
      String productName,
      long variantId,
      @Schema(description = "That variant's label, empty for none") String variantLabel,
      @Schema(description = "The variant's base unit") long sellingUnitId,
      String unit,
      @Schema(description = "0 while it has never had a price; its tier price is then null")
          BigDecimal basePrice,
      @Schema(nullable = true) BigDecimal tierPrice,
      @Schema(description = "The bigger units it is sold by, in the order they were added")
          List<TierSellingUnitPrice> sellingUnits) {}

  @Schema(name = "TierSellingUnitPriceView", description = "A bigger unit's prices on a tier")
  public record TierSellingUnitPrice(
      long sellingUnitId,
      String unit,
      @Schema(description = "How many of the product's base unit it holds") int contains,
      BigDecimal basePrice,
      @Schema(nullable = true) BigDecimal tierPrice) {}

  @Schema(name = "TierPricesView")
  public record TierPrices(long id, String name, boolean active, List<TierProductPrice> products) {}

  private static final String UNKNOWN_STOCK =
      "Null when its stock is not tracked, or while the business has two open branches";

  private static final String CAPTURED_LABEL =
      "The label the product's variant had when it was ordered or offered, empty for none";

  private static final String PAID = "That nothing is owed for it; false for a cancelled order";

  @Schema(name = "OrderLineView")
  public record OrderLine(
      long sellingUnitId,
      long productId,
      String productName,
      @Schema(description = CAPTURED_LABEL) String variantLabel,
      String unit,
      boolean fractional,
      @Schema(description = "Up to three decimals, without trailing zeros") BigDecimal quantity,
      BigDecimal price,
      BigDecimal total) {}

  @Schema(name = "OrderItemView", description = "One line of an order, as the order list shows it")
  public record OrderItem(
      String productName,
      @Schema(description = CAPTURED_LABEL) String variantLabel,
      String unit,
      BigDecimal quantity) {}

  @Schema(name = "OrderSummaryView")
  public record OrderSummary(
      long id,
      long number,
      @Schema(description = "Where it was placed, and is delivered from") long branchId,
      long resellerId,
      String resellerName,
      @Schema(format = "date-time") String placedAt,
      @Schema(format = "date") String deliveryDate,
      @Schema(enumeration = {"placed", "confirmed", "delivered", "cancelled"}) String status,
      BigDecimal total,
      @Schema(description = PAID) boolean paid,
      BigDecimal amountPaid,
      BigDecimal amountDue,
      @Schema(enumeration = {"unpaid", "part_paid", "paid"}) String paymentStatus,
      String note,
      @Schema(description = "Lines in the order they were entered") List<OrderItem> items) {}

  @Schema(name = "StatusCountView", description = "The orders that have one status")
  public record StatusCount(
      @Schema(description = "How many orders have the status") long count,
      @Schema(description = "What they come to, in pesos") BigDecimal total) {}

  @Schema(
      name = "OrderCountsView",
      description = "The orders of one delivery date, or of every date, by status")
  public record OrderCounts(
      StatusCount placed,
      StatusCount confirmed,
      StatusCount delivered,
      StatusCount cancelled,
      @Schema(
              format = "date",
              nullable = true,
              description =
                  "The earliest delivery date of a placed or confirmed order among those counted;"
                      + " null when there is none")
          String earliestOpenDeliveryDate) {}

  @Schema(name = "RecentOrderView")
  public record RecentOrder(
      long id,
      long number,
      @Schema(format = "date") String deliveryDate,
      BigDecimal total,
      @Schema(enumeration = {"placed", "confirmed", "delivered", "cancelled"}) String status,
      @Schema(format = "date-time") String placedAt) {}

  @Schema(name = "OrderEventView")
  public record OrderEvent(
      @Schema(format = "date-time") String at,
      @Schema(enumeration = {"placed", "confirmed", "delivered", "cancelled"}) String fromStatus,
      @Schema(enumeration = {"placed", "confirmed", "delivered", "cancelled"}) String toStatus,
      boolean paid,
      @Schema(enumeration = {"owner", "reseller"}) String actorType,
      @Schema(nullable = true) String actorName,
      @Schema(
              enumeration = {"owner", "staff"},
              nullable = true,
              description = "The role of the person who acted; null for a reseller and on a link")
          String actorRole) {}

  @Schema(name = "OrderView")
  public record Order(
      long id,
      long resellerId,
      String resellerName,
      long number,
      @Schema(format = "date-time") String placedAt,
      @Schema(format = "date") String deliveryDate,
      @Schema(enumeration = {"placed", "confirmed", "delivered", "cancelled"}) String status,
      BigDecimal total,
      String note,
      @Schema(description = PAID) boolean paid,
      @Schema(format = "date-time", nullable = true) String confirmedAt,
      @Schema(format = "date-time", nullable = true) String deliveredAt,
      @Schema(format = "date-time", nullable = true) String cancelledAt,
      @Schema(format = "date-time", nullable = true) String paidAt,
      List<OrderLine> lines,
      @Schema(description = "What was done to the order, oldest first") List<OrderEvent> events) {}

  @Schema(name = "CatalogView")
  public record Catalog(
      String businessName,
      String resellerName,
      @Schema(format = "date") String deliveryDate,
      @Schema(format = "time", description = "The cut-off that applies today") String cutoff,
      @Schema(description = "Whether an order placed now is accepted") boolean orderingOpen,
      @Schema(
              format = "date-time",
              nullable = true,
              description = "When ordering next opens; null while it is open")
          String opensAt,
      @Schema(
              format = "date-time",
              nullable = true,
              description = "When ordering closes today; null while closed or with no hours")
          String closesAt,
      List<CatalogProduct> products,
      List<RecentOrder> recentOrders) {}

  @Schema(name = "SettingsPreviewView")
  public record SettingsPreview(
      @Schema(
              format = "date",
              description = "Delivery date of an order placed now with these settings")
          String deliveryDate,
      @Schema(format = "time", description = "The cut-off that applies today with these settings")
          String cutoff,
      @Schema(description = "IANA timezone the cut-off is compared in") String timeZone) {}

  @Schema(name = "DayCutoffView", description = "A weekday's own cut-off, 1 Monday to 7 Sunday")
  public record DayCutoff(int day, @Schema(format = "time") String cutoff) {}

  @Schema(name = "BlackoutView", description = "A day without delivery")
  public record Blackout(
      @Schema(format = "date") String date,
      @Schema(description = "The owner's note; never shown to a reseller") String label,
      @Schema(description = "Placed and confirmed orders still due on this date") long openOrders) {}

  @Schema(name = "DeliveryCalendarView")
  public record DeliveryCalendar(
      @Schema(description = "Weekdays with their own cut-off, by weekday") List<DayCutoff> cutoffs,
      @Schema(description = "Days without delivery from today on, by date") List<Blackout> blackouts) {}

  @Schema(
      name = "ProductionRecordView",
      description = "What was made of a variant and what went in, under the names of then")
  public record ProductionRecord(
      long id,
      @Schema(description = "Where it was made") long branchId,
      @Schema(format = "date-time") String at,
      @Schema(format = "date", nullable = true, description = "The day it was made for, if any")
          String forDate,
      long variantId,
      String productName,
      @Schema(description = "Empty for none") String variantLabel,
      String unitName,
      @Schema(description = "In unitName") BigDecimal produced,
      @Schema(nullable = true, description = "The name now of who made it") String actorName,
      @Schema(enumeration = {"owner", "staff"}) String actorRole,
      @Schema(nullable = true, description = "What a batch of its recipe made then; null for none")
          BigDecimal yield,
      @Schema(description = "The code of its lot as typed then; empty for none") String lotCode,
      @Schema(format = "date", nullable = true, description = "The expiry date typed then, if any")
          String expiresOn,
      @Schema(description = "By variant") List<ProductionRecordLine> lines) {}

  @Schema(
      name = "ProductionRecordRowView",
      description = "What was made of a variant, under the names of then, without what went in")
  public record ProductionRecordRow(
      long id,
      @Schema(description = "Where it was made") long branchId,
      @Schema(format = "date-time") String at,
      @Schema(format = "date", nullable = true, description = "The day it was made for, if any")
          String forDate,
      long variantId,
      String productName,
      @Schema(description = "Empty for none") String variantLabel,
      String unitName,
      @Schema(description = "In unitName") BigDecimal produced,
      @Schema(nullable = true, description = "The name now of who made it") String actorName,
      @Schema(enumeration = {"owner", "staff"}) String actorRole) {}

  @Schema(
      name = "ProductionRecordLineView",
      description = "An ingredient of what was made, in its own base unit")
  public record ProductionRecordLine(
      long ingredientVariantId,
      String productName,
      @Schema(description = "Empty for none") String variantLabel,
      String unitName,
      @Schema(description = "What the recipe asked for; 0 for an ingredient it lacked")
          BigDecimal planned,
      BigDecimal used) {}

  @Schema(name = "ProductionLineView")
  public record ProductionLine(
      long productId,
      String productName,
      long variantId,
      @Schema(description = "That variant's label, empty for none") String variantLabel,
      String unit,
      @Schema(description = "Sum of the confirmed lines, up to three decimals") BigDecimal quantity,
      @Schema(
              nullable = true,
              description =
                  "What was recorded as made for the date; null for lines in a unit the product no"
                      + " longer has")
          BigDecimal made,
      @Schema(nullable = true, description = "The rest, never below 0; null with it")
          BigDecimal left,
      long orderCount,
      @Schema(description = "Whether a recipe of this variant says what goes in") boolean recipe,
      @Schema(
              nullable = true,
              description =
                  UNKNOWN_STOCK + ", or for lines in a unit the product no longer has")
          BigDecimal onHand,
      @Schema(nullable = true, description = "How much of what is on hand is expired; null with it")
          BigDecimal expired) {}

  @Schema(
      name = "ProductionIngredientView",
      description = "What everything left to make takes of an ingredient, by the recipes of today")
  public record ProductionIngredient(
      long variantId,
      long productId,
      String productName,
      @Schema(description = "Empty for none") String variantLabel,
      String unit,
      @Schema(description = "Up to three decimals, or up to the next whole number for a whole unit")
          BigDecimal needed,
      @Schema(nullable = true, description = UNKNOWN_STOCK) BigDecimal onHand,
      @Schema(nullable = true, description = "How much of what is on hand is expired; null with it")
          BigDecimal expired,
      @Schema(
              nullable = true,
              description = "Needed less what is on hand and not expired, never below 0; null with it")
          BigDecimal shortBy) {}

  @Schema(name = "ProductionRunView")
  public record ProductionRun(
      @Schema(format = "date") String date,
      List<ProductionLine> lines,
      @Schema(description = "By product, then by variant; an ingredient that is itself made is one")
          List<ProductionIngredient> ingredients,
      long unconfirmedCount) {}

  @Schema(name = "StatementOrderView", description = "A delivered order on a statement")
  public record StatementOrder(
      long id,
      long number,
      @Schema(format = "date") String deliveryDate,
      BigDecimal total,
      boolean paid) {}

  @Schema(
      name = "StatementView",
      description = "A reseller's statement of account: their delivered orders of a period")
  public record Statement(
      long resellerId,
      String resellerName,
      String resellerMobile,
      @Schema(format = "date") String from,
      @Schema(format = "date") String to,
      @Schema(format = "date-time", description = "When the statement was made")
          String generatedAt,
      @Schema(description = "Delivered orders by delivery date, then number")
          List<StatementOrder> orders,
      @Schema(description = "What the delivered orders come to") BigDecimal delivered,
      @Schema(description = "The part whose orders are marked paid") BigDecimal paid,
      @Schema(description = "The rest") BigDecimal unpaid) {}

  @Schema(name = "QuoteLineView")
  public record QuoteLine(
      long sellingUnitId,
      long productId,
      String productName,
      @Schema(description = CAPTURED_LABEL) String variantLabel,
      String unit,
      boolean fractional,
      @Schema(description = "Up to three decimals, without trailing zeros") BigDecimal quantity,
      BigDecimal price,
      BigDecimal total) {}

  @Schema(
      name = "QuoteCountsView",
      description =
          "How many quotes have each status; a sent quote past its last day counts as expired")
  public record QuoteCounts(
      long draft, long sent, long accepted, long declined, long expired, long cancelled) {}

  @Schema(name = "QuoteSummaryView")
  public record QuoteSummary(
      long id,
      long number,
      long resellerId,
      String resellerName,
      @Schema(format = "date-time") String createdAt,
      @Schema(format = "date") String deliveryDate,
      @Schema(format = "date") String expiresOn,
      @Schema(enumeration = {"draft", "sent", "accepted", "declined", "expired", "cancelled"})
          String status,
      BigDecimal total) {}

  @Schema(name = "QuoteView")
  public record Quote(
      long id,
      long resellerId,
      String resellerName,
      long number,
      @Schema(format = "date-time") String createdAt,
      @Schema(
              format = "date",
              description =
                  "Delivery date of an order placed when the quote was created. Accepting places"
                      + " an order whose delivery date is computed at acceptance.")
          String deliveryDate,
      @Schema(format = "date", description = "Last day the reseller can accept") String expiresOn,
      @Schema(
              enumeration = {"draft", "sent", "accepted", "declined", "expired", "cancelled"},
              description = "A sent quote reads as expired once its last day has passed")
          String status,
      BigDecimal total,
      String note,
      @Schema(nullable = true) Long acceptedOrderId,
      @Schema(format = "date-time", nullable = true) String sentAt,
      @Schema(format = "date-time", nullable = true) String acceptedAt,
      @Schema(format = "date-time", nullable = true) String declinedAt,
      @Schema(format = "date-time", nullable = true) String cancelledAt,
      List<QuoteLine> lines) {}

  @Schema(name = "DiscrepancyLineView")
  public record DiscrepancyLine(
      long sellingUnitId,
      long productId,
      String productName,
      @Schema(description = CAPTURED_LABEL) String variantLabel,
      String unit,
      boolean fractional,
      BigDecimal orderedQuantity,
      BigDecimal receivedQuantity,
      BigDecimal price,
      BigDecimal shortfallTotal) {}

  @Schema(name = "DiscrepancyView")
  public record Discrepancy(
      long id,
      long orderId,
      long orderNumber,
      @Schema(enumeration = {"owner", "reseller"}) String filedBy,
      @Schema(format = "date-time") String filedAt,
      @Schema(enumeration = {"open", "approved", "declined"}) String status,
      String note,
      String resolutionNote,
      @Schema(enumeration = {"owner", "reseller"}, nullable = true) String resolvedBy,
      @Schema(format = "date-time", nullable = true) String resolvedAt,
      BigDecimal shortfallTotal,
      List<DiscrepancyLine> lines) {}

  @Schema(name = "DiscrepancySummaryView", description = "One report as the owner's list shows it")
  public record DiscrepancySummary(
      long id,
      long orderId,
      long orderNumber,
      long resellerId,
      String resellerName,
      @Schema(enumeration = {"owner", "reseller"}) String filedBy,
      @Schema(enumeration = {"open", "approved", "declined"}) String status,
      BigDecimal shortfallTotal,
      @Schema(format = "date-time") String filedAt) {}

  @Schema(
      name = "AuditEntryView",
      description =
          "Who changed what and when. The names are the records' names now; null for none")
  public record AuditEntry(
      long id,
      @Schema(format = "date-time") String at,
      @Schema(
              enumeration = {
                "product_created",
                "product_updated",
                "price_tier_created",
                "price_tier_updated",
                "tier_price_set",
                "tier_price_cleared",
                "unit_created",
                "unit_updated",
                "selling_unit_created",
                "selling_unit_updated",
                "variant_created",
                "variant_updated",
                "stock_tracking_started",
                "stock_tracking_stopped",
                "lot_tracking_started",
                "lot_tracking_stopped",
                "lot_corrected",
                "reorder_point_changed",
                "recipe_saved",
                "recipe_removed",
                "reseller_tier_changed",
                "reseller_branch_changed",
                "reseller_created",
                "reseller_updated",
                "reseller_blocked",
                "reseller_unblocked",
                "reseller_link_reissued",
                "reseller_delivery_days_changed",
                "settings_changed",
                "order_window_changed",
                "day_cutoffs_changed",
                "delivery_blackout_set",
                "delivery_blackout_removed",
                "branch_created",
                "branch_updated",
                "branch_closed",
                "staff_invited",
                "staff_invitation_cancelled",
                "staff_joined",
                "staff_removed",
                "quote_created",
                "quote_sent",
                "quote_cancelled",
                "supplier_created",
                "supplier_updated",
                "purchase_order_created",
                "purchase_order_ordered",
                "purchase_order_closed",
                "purchase_order_cancelled",
                "purchase_order_updated"
              })
          String action,
      @Schema(nullable = true) String actorName,
      @Schema(enumeration = {"owner", "staff"}) String actorRole,
      @Schema(nullable = true) String productName,
      @Schema(nullable = true) String tierName,
      @Schema(nullable = true) String resellerName,
      @Schema(nullable = true) Long quoteNumber,
      @Schema(nullable = true) String staffName,
      @Schema(nullable = true) Long invitationId,
      @Schema(nullable = true) String unitName,
      @Schema(nullable = true, description = "The unit of the product's selling unit")
          String sellingUnitUnit,
      @Schema(nullable = true, description = "The label of the product's variant, empty for none")
          String variantLabel,
      @Schema(nullable = true, description = "What the supplier is called now") String supplierName,
      @Schema(nullable = true) Long purchaseOrderNumber,
      @Schema(
              nullable = true,
              description =
                  "The branch it was done to or at; null for none, and for settings of the first")
          Long branchId,
      List<AuditChange> changes) {}

  @Schema(
      name = "AuditChangeView",
      description =
          "A field the change set: what it was and what it became, null for nothing; a reseller's"
              + " name and mobile number, what goes into a recipe, and what a supplier is called and"
              + " how it is reached never carry a value")
  public record AuditChange(
      @Schema(
              enumeration = {
                "name",
                "label",
                "unit",
                "fractional",
                "contains",
                "price",
                "active",
                "min_order_quantity",
                "price_tier",
                "branch",
                "cutoff",
                "delivery_days",
                "order_window_start",
                "order_window_end",
                "restricted_days",
                "day_cutoffs",
                "blackout_date",
                "reorder_point",
                "lot_code",
                "lot_expiry",
                "recipe_yield",
                "recipe_ingredients",
                "reseller_name",
                "reseller_mobile",
                "supplier_name",
                "supplier_contact"
              })
          String field,
      @Schema(nullable = true) String from,
      @Schema(nullable = true) String to) {}

  @Schema(name = "ImportView", description = "How many rows a file import created")
  public record ImportSummary(int created) {}
}
