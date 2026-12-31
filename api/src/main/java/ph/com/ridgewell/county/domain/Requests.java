package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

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

  /**
   * A product's name, unit, price and minimum order per delivery date. {@code active} and {@code
   * minOrderQuantity} are null when the caller left them unset: the stored value is kept.
   */
  public record Product(
      String name,
      long unitId,
      BigDecimal price,
      Boolean active,
      BigDecimal minOrderQuantity) {}

  /** A product that is not for sale: its name and unit, and nothing a reseller would see. */
  public record NotForSale(String name, long unitId) {}

  /** A product's new name, unit, minimum and whether it is in use; its prices are its selling units'. */
  public record ProductEdit(
      String name, long unitId, Boolean active, BigDecimal minOrderQuantity) {}

  /** One more variant of a product: its label, and the price of the product's base unit of it. */
  public record NewVariant(String label, BigDecimal price) {}

  /** A variant's label, empty for none, and whether it is in use. */
  public record Variant(String label, boolean active) {}

  /** A bigger unit to sell a variant by: how many of its base unit it holds, and its price. */
  public record SellingUnit(long variantId, long unitId, int contains, BigDecimal price) {}

  /** A selling unit's new price, and whether it is in use; null keeps what is stored. */
  public record SellingUnitEdit(BigDecimal price, Boolean active) {}

  /**
   * What was counted of a variant when its product's stock starts to be tracked, and what the
   * person was shown as promised of it.
   */
  public record OpeningCount(
      long variantId, NamedBranch branch, BigDecimal counted, BigDecimal expectedCommitted) {}

  /**
   * The branch a request names, or none for the business's first. For one release: the dashboard
   * of the release before names none, and once a business can have two every stock write has to.
   */
  public record NamedBranch(Optional<Long> id) {}

  /** Stock moved by hand: the reason as it was sent, a quantity above 0 and a note, null for none. */
  public record Adjustment(String reason, BigDecimal quantity, String note, UUID idempotencyKey) {}

  /**
   * Goods in, into the lot of a code and a date, one of them null for none: the reason as it was
   * sent, a quantity above 0 and a note, null for none.
   */
  public record LotReceipt(
      String reason,
      BigDecimal quantity,
      String code,
      LocalDate expiresOn,
      String note,
      UUID idempotencyKey) {}

  /**
   * Goods on hand put into the lot of a code and a date, one of them null for none: a quantity
   * above 0 and a note, null for none.
   */
  public record LotSort(
      BigDecimal quantity, String code, LocalDate expiresOn, String note, UUID idempotencyKey) {}

  /** The right code and the right date of a lot, one of them null for none. */
  public record LotCorrection(String code, LocalDate expiresOn) {}

  /** A counted total, with what was shown as on hand, and a note, null for none. */
  public record StockCount(
      BigDecimal counted, BigDecimal expectedOnHand, String note, UUID idempotencyKey) {}

  /** A reseller's name and mobile number, the number still as it was typed. */
  public record Reseller(String name, String mobile) {}

  /** What a variant is made of: a batch makes the yield from these lines. */
  public record Recipe(BigDecimal yield, List<RecipeLine> lines) {}

  /** How much of an ingredient a batch takes. */
  public record RecipeLine(long ingredientVariantId, BigDecimal quantity) {}

  /**
   * How much of a variant was made, what went into it, the day it was for, null for none, and what
   * names the lot it is in, both null when it is in none.
   */
  public record ProductionRecord(
      NamedBranch branch,
      long variantId,
      BigDecimal produced,
      LocalDate forDate,
      String lotCode,
      LocalDate expiresOn,
      List<UsedIngredient> lines,
      UUID idempotencyKey) {}

  /** How much of an ingredient went in. */
  public record UsedIngredient(long ingredientVariantId, BigDecimal used) {}

  /** How many of a selling unit an order or a quote has. */
  public record Line(long sellingUnitId, BigDecimal quantity) {}

  /** How many of a selling unit of a delivered order were received. */
  public record ReceivedLine(long sellingUnitId, BigDecimal receivedQuantity) {}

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
