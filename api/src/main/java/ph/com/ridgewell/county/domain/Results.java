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

  public record User(long id, String displayName, String email) {}

  public record Me(String subject, User user, Business tenant) {}

  public record Business(long id, String name, LocalTime cutoff, List<Integer> deliveryDays) {}

  public record SettingsPreview(LocalDate deliveryDate, String timeZone) {}

  public record Product(long id, String name, String unit, BigDecimal price, boolean active) {}

  public record PriceTier(long id, String name, boolean active) {}

  public record TierProductPrice(
      long productId, String productName, String unit, BigDecimal basePrice, BigDecimal tierPrice) {}

  public record TierPrices(long id, String name, boolean active, List<TierProductPrice> products) {}

  public record ProductionLine(
      long productId, String productName, String unit, BigDecimal quantity, long orderCount) {}

  public record ProductionRun(LocalDate date, List<ProductionLine> lines, long unconfirmedCount) {}

  /** The order link is text: {@code Resellers} owns the public URL it is built on. */
  public record Reseller(
      long id,
      String name,
      String mobile,
      ResellerStatus status,
      String token,
      String orderLink,
      Instant linkExpiresAt,
      Instant lastOrderAt,
      Long priceTierId) {}
}
