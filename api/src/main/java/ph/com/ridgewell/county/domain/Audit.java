package ph.com.ridgewell.county.domain;

/** The audit log's words. Stub: the next commit gives them their meaning. */
public final class Audit {
  private Audit() {}

  public enum Area implements Wire {
    CATALOG,
    RESELLERS,
    SETTINGS,
    STAFF,
    QUOTES
  }

  public enum Kind {
    PRODUCT,
    TIER_PRICE,
    PRICE_TIER,
    RESELLER,
    QUOTE,
    INVITATION,
    STAFF,
    BUSINESS
  }

  public enum Action implements Wire {
    PRODUCT_CREATED,
    PRODUCT_UPDATED,
    PRICE_TIER_CREATED,
    PRICE_TIER_UPDATED,
    TIER_PRICE_SET,
    TIER_PRICE_CLEARED,
    RESELLER_TIER_CHANGED,
    RESELLER_CREATED,
    RESELLER_UPDATED,
    RESELLER_BLOCKED,
    RESELLER_UNBLOCKED,
    RESELLER_LINK_REISSUED,
    SETTINGS_CHANGED,
    ORDER_WINDOW_CHANGED,
    STAFF_INVITED,
    STAFF_INVITATION_CANCELLED,
    STAFF_JOINED,
    STAFF_REMOVED,
    QUOTE_CREATED,
    QUOTE_SENT,
    QUOTE_CANCELLED;

    public Area area() {
      throw new UnsupportedOperationException();
    }

    public Kind kind() {
      throw new UnsupportedOperationException();
    }

    public void check(Target target) {
      throw new UnsupportedOperationException();
    }
  }

  public enum Field implements Wire {
    NAME,
    UNIT,
    PRICE,
    ACTIVE,
    MIN_ORDER_QUANTITY,
    PRICE_TIER,
    CUTOFF,
    DELIVERY_DAYS,
    ORDER_WINDOW_START,
    ORDER_WINDOW_END,
    RESTRICTED_DAYS,
    RESELLER_NAME,
    RESELLER_MOBILE
  }

  public record Change(Field field, String from, String to) {
    public Change {
      throw new UnsupportedOperationException();
    }

    public static Change changed(Field field) {
      throw new UnsupportedOperationException();
    }
  }

  public record Target(
      Kind kind,
      Long productId,
      Long priceTierId,
      Long resellerId,
      Long quoteId,
      Long staffUserId,
      Long invitationId) {
    public static Target product(long id) {
      throw new UnsupportedOperationException();
    }

    public static Target tierPrice(long productId, long priceTierId) {
      throw new UnsupportedOperationException();
    }

    public static Target priceTier(long id) {
      throw new UnsupportedOperationException();
    }

    public static Target reseller(long id) {
      throw new UnsupportedOperationException();
    }

    public static Target quote(long id) {
      throw new UnsupportedOperationException();
    }

    public static Target invitation(long id) {
      throw new UnsupportedOperationException();
    }

    public static Target staff(long userId) {
      throw new UnsupportedOperationException();
    }

    public static Target business() {
      throw new UnsupportedOperationException();
    }
  }
}
