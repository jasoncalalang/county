package ph.com.ridgewell.county.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * The audit log's words (plan PI6): what was done, in which area, to which kind of record, and
 * which stored values changed. Each is a {@link Wire} enum: the stored and sent text is its
 * lower-case name. Nothing here holds personal data: a reseller's name and mobile are recorded as
 * changed, never as values, and so is what is known of a supplier.
 */
public final class Audit {
  private Audit() {}

  /** Most a recorded value may hold, in characters, as the column counts them. */
  public static final int MAX_VALUE = 80;

  /** The parts of the dashboard an entry belongs to, as the log's filter names them. */
  public enum Area implements Wire {
    CATALOG,
    RESELLERS,
    SETTINGS,
    STAFF,
    QUOTES,
    PURCHASING
  }

  /** The kind of record an entry refers to. */
  public enum Kind {
    PRODUCT,
    TIER_PRICE,
    UNIT,
    SELLING_UNIT,
    VARIANT,
    PRICE_TIER,
    RESELLER,
    QUOTE,
    INVITATION,
    STAFF,
    BUSINESS,
    SUPPLIER,
    PURCHASE_ORDER,
    BRANCH
  }

  /** What was done: one constant per recorded kind of change. */
  public enum Action implements Wire {
    PRODUCT_CREATED(Area.CATALOG, Kind.PRODUCT),
    PRODUCT_UPDATED(Area.CATALOG, Kind.PRODUCT),
    PRICE_TIER_CREATED(Area.CATALOG, Kind.PRICE_TIER),
    PRICE_TIER_UPDATED(Area.CATALOG, Kind.PRICE_TIER),
    TIER_PRICE_SET(Area.CATALOG, Kind.TIER_PRICE),
    TIER_PRICE_CLEARED(Area.CATALOG, Kind.TIER_PRICE),
    UNIT_CREATED(Area.CATALOG, Kind.UNIT),
    UNIT_UPDATED(Area.CATALOG, Kind.UNIT),
    SELLING_UNIT_CREATED(Area.CATALOG, Kind.SELLING_UNIT),
    SELLING_UNIT_UPDATED(Area.CATALOG, Kind.SELLING_UNIT),
    VARIANT_CREATED(Area.CATALOG, Kind.VARIANT),
    VARIANT_UPDATED(Area.CATALOG, Kind.VARIANT),
    STOCK_TRACKING_STARTED(Area.CATALOG, Kind.PRODUCT),
    STOCK_TRACKING_STOPPED(Area.CATALOG, Kind.PRODUCT),
    LOT_TRACKING_STARTED(Area.CATALOG, Kind.PRODUCT),
    LOT_TRACKING_STOPPED(Area.CATALOG, Kind.PRODUCT),
    LOT_CORRECTED(Area.CATALOG, Kind.VARIANT),
    REORDER_POINT_CHANGED(Area.CATALOG, Kind.VARIANT),
    RECIPE_SAVED(Area.CATALOG, Kind.VARIANT),
    RECIPE_REMOVED(Area.CATALOG, Kind.VARIANT),
    RESELLER_TIER_CHANGED(Area.RESELLERS, Kind.RESELLER),
    RESELLER_BRANCH_CHANGED(Area.RESELLERS, Kind.RESELLER),
    RESELLER_CREATED(Area.RESELLERS, Kind.RESELLER),
    RESELLER_UPDATED(Area.RESELLERS, Kind.RESELLER),
    RESELLER_BLOCKED(Area.RESELLERS, Kind.RESELLER),
    RESELLER_UNBLOCKED(Area.RESELLERS, Kind.RESELLER),
    RESELLER_LINK_REISSUED(Area.RESELLERS, Kind.RESELLER),
    RESELLER_DELIVERY_DAYS_CHANGED(Area.RESELLERS, Kind.RESELLER),
    RESELLER_SMS_STARTED(Area.RESELLERS, Kind.RESELLER),
    RESELLER_SMS_STOPPED(Area.RESELLERS, Kind.RESELLER),
    SETTINGS_CHANGED(Area.SETTINGS, Kind.BUSINESS),
    ORDER_WINDOW_CHANGED(Area.SETTINGS, Kind.BUSINESS),
    DAY_CUTOFFS_CHANGED(Area.SETTINGS, Kind.BUSINESS),
    DELIVERY_BLACKOUT_SET(Area.SETTINGS, Kind.BUSINESS),
    DELIVERY_BLACKOUT_REMOVED(Area.SETTINGS, Kind.BUSINESS),
    BRANCH_CREATED(Area.SETTINGS, Kind.BRANCH),
    BRANCH_UPDATED(Area.SETTINGS, Kind.BRANCH),
    BRANCH_CLOSED(Area.SETTINGS, Kind.BRANCH),
    ONLINE_PAYMENTS_CONNECTED(Area.SETTINGS, Kind.BUSINESS),
    ONLINE_PAYMENTS_DISCONNECTED(Area.SETTINGS, Kind.BUSINESS),
    SMS_CONNECTED(Area.SETTINGS, Kind.BUSINESS),
    SMS_DISCONNECTED(Area.SETTINGS, Kind.BUSINESS),
    STAFF_INVITED(Area.STAFF, Kind.INVITATION),
    STAFF_INVITATION_CANCELLED(Area.STAFF, Kind.INVITATION),
    STAFF_JOINED(Area.STAFF, Kind.INVITATION),
    STAFF_REMOVED(Area.STAFF, Kind.STAFF),
    QUOTE_CREATED(Area.QUOTES, Kind.QUOTE),
    QUOTE_SENT(Area.QUOTES, Kind.QUOTE),
    QUOTE_CANCELLED(Area.QUOTES, Kind.QUOTE),
    SUPPLIER_CREATED(Area.PURCHASING, Kind.SUPPLIER),
    SUPPLIER_UPDATED(Area.PURCHASING, Kind.SUPPLIER),
    PURCHASE_ORDER_CREATED(Area.PURCHASING, Kind.PURCHASE_ORDER),
    PURCHASE_ORDER_ORDERED(Area.PURCHASING, Kind.PURCHASE_ORDER),
    PURCHASE_ORDER_CLOSED(Area.PURCHASING, Kind.PURCHASE_ORDER),
    PURCHASE_ORDER_CANCELLED(Area.PURCHASING, Kind.PURCHASE_ORDER),
    PURCHASE_ORDER_UPDATED(Area.PURCHASING, Kind.PURCHASE_ORDER);

    private final Area area;
    private final Kind kind;

    Action(Area area, Kind kind) {
      this.area = area;
      this.kind = kind;
    }

    public Area area() {
      return area;
    }

    public Kind kind() {
      return kind;
    }

    /** Refuses a target of another kind than the one this action refers to. */
    public void check(Target target) {
      if (target.kind() != kind)
        throw new IllegalArgumentException(name() + " refers to a " + kind + ", not a " + target.kind());
    }
  }

  /** A stored value an entry records the change of. */
  public enum Field implements Wire {
    NAME,
    /** What a variant of a product is called beside the product's name. */
    LABEL,
    UNIT,
    /** Whether a unit takes fractions; set when it is made and never changed. */
    FRACTIONAL,
    /** How many of the product's base unit a selling unit holds; never changed. */
    CONTAINS,
    PRICE,
    ACTIVE,
    MIN_ORDER_QUANTITY,
    PRICE_TIER,
    /** The branch a reseller is at, by its name. */
    BRANCH,
    CUTOFF,
    DELIVERY_DAYS,
    ORDER_WINDOW_START,
    ORDER_WINDOW_END,
    RESTRICTED_DAYS,
    /** The cut-offs of the weekdays that have their own, as {@code 5=12:00,6=12:00}. */
    DAY_CUTOFFS,
    /** A day without delivery, as {@code 2026-11-17}; its note is never recorded. */
    BLACKOUT_DATE,
    REORDER_POINT,
    /** What a lot is called off the pack: in every correction, empty for none. */
    LOT_CODE,
    /** A lot's last day, as {@code 2027-02-14}: in every correction, empty for none. */
    LOT_EXPIRY,
    /** What a batch of a recipe makes. */
    RECIPE_YIELD,
    /** What goes into a recipe: recorded as changed, since 30 lines are no value to read. */
    RECIPE_INGREDIENTS,
    /** A reseller's name: personal data, recorded as changed with no value. */
    RESELLER_NAME,
    /** A reseller's mobile number: personal data, recorded as changed with no value. */
    RESELLER_MOBILE,
    /** What a supplier is called: the business's own, recorded as changed with no value. */
    SUPPLIER_NAME,
    /**
     * How a supplier is reached, or what is noted of it: personal data, recorded as changed with no
     * value and without which of them it was.
     */
    SUPPLIER_CONTACT,
    /** What kind of PayMongo account is connected, {@code test} or {@code live}, and never its key. */
    ONLINE_PAYMENTS_MODE,
    /** The sender name that texts to resellers carry, null for the account's own; never the key. */
    SMS_SENDER_NAME;

    private static final Set<Field> WITHOUT_VALUE =
        EnumSet.of(
            RESELLER_NAME, RESELLER_MOBILE, RECIPE_INGREDIENTS, SUPPLIER_NAME, SUPPLIER_CONTACT);

    /** Whether the change of this field is recorded with its values. */
    public boolean carriesValue() {
      return !WITHOUT_VALUE.contains(this);
    }
  }

  /**
   * One changed field, as text: what it was and what it became, null for nothing. A field that
   * carries no value has neither; one that does has at least one.
   */
  public record Change(Field field, String from, String to) {
    public Change {
      if (field.carriesValue() == (from == null && to == null))
        throw new IllegalArgumentException(
            field.carriesValue() ? field + " is recorded with a value" : field + " carries no value");
      requireShort(from);
      requireShort(to);
    }

    /** A field that changed and whose values are not recorded. */
    public static Change changed(Field field) {
      return new Change(field, null, null);
    }

    private static void requireShort(String value) {
      if (value != null && value.codePointCount(0, value.length()) > MAX_VALUE)
        throw new IllegalArgumentException("A recorded value is at most " + MAX_VALUE + " characters");
    }
  }

  /** The record an entry refers to: the ids of its kind, and null for every other. */
  public record Target(
      Kind kind,
      Long productId,
      Long priceTierId,
      Long resellerId,
      Long quoteId,
      Long staffUserId,
      Long invitationId,
      Long unitId,
      Long sellingUnitId,
      Long variantId,
      Long supplierId,
      Long purchaseOrderId,
      Long branchId) {
    public static Target product(long id) {
      return new Target(
          Kind.PRODUCT, id, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** A selling unit's price under a tier. */
    public static Target tierPrice(long productId, long sellingUnitId, long priceTierId) {
      return new Target(
          Kind.TIER_PRICE, productId, priceTierId, null, null, null, null, null, sellingUnitId,
          null, null, null, null);
    }

    public static Target priceTier(long id) {
      return new Target(
          Kind.PRICE_TIER, null, id, null, null, null, null, null, null, null, null, null, null);
    }

    public static Target unit(long id) {
      return new Target(
          Kind.UNIT, null, null, null, null, null, null, id, null, null, null, null, null);
    }

    /** A unit a product is sold by. */
    public static Target sellingUnit(long productId, long id) {
      return new Target(
          Kind.SELLING_UNIT, productId, null, null, null, null, null, null, id, null, null, null,
          null);
    }

    /** One of the sizes or kinds a product comes in. */
    public static Target variant(long productId, long id) {
      return new Target(
          Kind.VARIANT, productId, null, null, null, null, null, null, null, id, null, null, null);
    }

    public static Target reseller(long id) {
      return new Target(
          Kind.RESELLER, null, null, id, null, null, null, null, null, null, null, null, null);
    }

    public static Target quote(long id) {
      return new Target(
          Kind.QUOTE, null, null, null, id, null, null, null, null, null, null, null, null);
    }

    public static Target invitation(long id) {
      return new Target(
          Kind.INVITATION, null, null, null, null, null, id, null, null, null, null, null, null);
    }

    /** A staff member, by their user id. */
    public static Target staff(long userId) {
      return new Target(
          Kind.STAFF, null, null, null, null, userId, null, null, null, null, null, null, null);
    }

    public static Target supplier(long id) {
      return new Target(
          Kind.SUPPLIER, null, null, null, null, null, null, null, null, null, id, null, null);
    }

    /** What the business orders of a supplier. */
    public static Target purchaseOrder(long id) {
      return new Target(
          Kind.PURCHASE_ORDER, null, null, null, null, null, null, null, null, null, null, id,
          null);
    }

    /** One of the places the business delivers from. */
    public static Target branch(long id) {
      return new Target(
          Kind.BRANCH, null, null, null, null, null, null, null, null, null, null, null, id);
    }

    /** The business itself, whose id every entry already carries. */
    public static Target business() {
      return new Target(
          Kind.BUSINESS, null, null, null, null, null, null, null, null, null, null, null, null);
    }
  }
}
