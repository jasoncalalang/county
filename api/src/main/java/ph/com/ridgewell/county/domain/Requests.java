package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.util.Set;

/**
 * What a caller asks a service to do, once the {@code api} package has validated it. Plain values:
 * a service never sees the request types of the wire.
 */
public final class Requests {
  private Requests() {}

  /**
   * A business's name, cut-off and delivery days. The cut-off is still text: the service reads it
   * after its tenant checks, so a bad cut-off is reported at the same point as before.
   */
  public record Settings(String name, String cutoff, Set<Integer> deliveryDays) {}

  /**
   * A business's ordering hours and closed weekdays (1 Monday to 7 Sunday). The times are still
   * text, read by the service after its tenant check; both null means no hours.
   */
  public record OrderWindow(String start, String end, Set<Integer> restrictedDays) {}

  /**
   * A weekday's own cut-off: the day 1 Monday to 7 Sunday, and the time as {@code HH:mm}, which the
   * {@code api} package has already checked.
   */
  public record DayCutoff(int day, String cutoff) {}

  /** A new unit: its name, and whether it takes fractions, which nothing changes afterwards. */
  public record Unit(String name, boolean fractional) {}

  /** A unit's new name, and whether it is in use; null keeps what is stored. */
  public record UnitEdit(String name, Boolean active) {}

  /** How a product names its unit: by id, or by the code of one a business starts with. */
  public sealed interface UnitChoice {
    record ById(long id) implements UnitChoice {}

    /** The form from before units had ids; PI10 removes it. */
    record ByCode(String code) implements UnitChoice {}
  }

  /**
   * A product's name, unit, price and minimum order per delivery date. {@code active} and {@code
   * minOrderQuantity} are null when the caller left them unset: the stored value is kept.
   */
  public record Product(
      String name,
      UnitChoice unit,
      BigDecimal price,
      Boolean active,
      BigDecimal minOrderQuantity) {}

  /** One more variant of a product: its label, and the price of the product's base unit of it. */
  public record NewVariant(String label, BigDecimal price) {}

  /** A variant's label, empty for none, and whether it is in use. */
  public record Variant(String label, boolean active) {}

  /** A bigger unit to sell a variant by: how many of its base unit it holds, and its price. */
  public record SellingUnit(long variantId, long unitId, int contains, BigDecimal price) {}

  /** A selling unit's new price, and whether it is in use; null keeps what is stored. */
  public record SellingUnitEdit(BigDecimal price, Boolean active) {}

  /** A reseller's name and mobile number, the number still as it was typed. */
  public record Reseller(String name, String mobile) {}

  /** What a line names; a refusal of it is given on the field that named it. */
  public sealed interface LineItem {
    String field();

    record OfSellingUnit(long id) implements LineItem {
      @Override
      public String field() {
        return "sellingUnitId";
      }
    }

    /** The product's base unit: the form from before selling units had ids; PI10 removes it. */
    record BaseOf(long productId) implements LineItem {
      @Override
      public String field() {
        return "productId";
      }
    }
  }

  /** A quantity of an item on an order or a quote, counted in the item's own unit. */
  public record Line(LineItem item, BigDecimal quantity) {}

  /** What was received of one item of a delivered order, counted in the item's own unit. */
  public record ReceivedLine(LineItem item, BigDecimal receivedQuantity) {}

  /**
   * The claims of the request's verified ID token that can claim a staff invitation: {@code email},
   * {@code email_verified} exactly as the token carried it (the JSON value, so the text "true" is
   * not true), {@code hd}, the Workspace domain, and {@code name}. Each is null when the token has
   * none or it is not text.
   */
  public record TokenEmail(String email, Object emailVerified, String hostedDomain, String name) {
    /** A token with no name claim. */
    public TokenEmail(String email, Object emailVerified, String hostedDomain) {
      this(email, emailVerified, hostedDomain, null);
    }
  }
}
