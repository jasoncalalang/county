package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Which stored values a save changed, as the audit log records them: one function per kind of
 * save, over what the service returns before and after it. Only fields that differ are listed, in
 * a fixed order, and equal values give none. Values are text as the API writes them: money with two
 * decimals, a quantity without trailing zeros, {@code true}/{@code false}, {@code HH:mm}, weekdays
 * as {@code 1,2,3} ascending; nothing is null.
 */
public final class AuditChanges {
  private AuditChanges() {}

  public static List<Audit.Change> created(Results.Product product) {
    return product(null, product);
  }

  public static List<Audit.Change> product(Results.Product before, Results.Product after) {
    var changes = new Changes();
    changes.add(Audit.Field.NAME, before == null ? null : before.name(), after.name());
    changes.add(Audit.Field.UNIT, before == null ? null : before.unit(), after.unit());
    changes.add(Audit.Field.PRICE, money(before == null ? null : before.price()), money(after.price()));
    changes.add(Audit.Field.ACTIVE, before == null ? null : flag(before.active()), flag(after.active()));
    changes.add(
        Audit.Field.MIN_ORDER_QUANTITY,
        quantity(before == null ? null : before.minOrderQuantity()),
        quantity(after.minOrderQuantity()));
    return changes.list;
  }

  public static List<Audit.Change> created(Results.PriceTier tier) {
    return priceTier(null, tier);
  }

  public static List<Audit.Change> priceTier(Results.PriceTier before, Results.PriceTier after) {
    var changes = new Changes();
    changes.add(Audit.Field.NAME, before == null ? null : before.name(), after.name());
    changes.add(Audit.Field.ACTIVE, before == null ? null : flag(before.active()), flag(after.active()));
    return changes.list;
  }

  /** A tier price before and after; null is no tier price, so the product's base price. */
  public static List<Audit.Change> tierPrice(BigDecimal before, BigDecimal after) {
    var changes = new Changes();
    changes.add(Audit.Field.PRICE, money(before), money(after));
    return changes.list;
  }

  /** The names of a reseller's tier before and after; null is no tier, so base prices. */
  public static List<Audit.Change> resellerTier(String before, String after) {
    var changes = new Changes();
    changes.add(Audit.Field.PRICE_TIER, before, after);
    return changes.list;
  }

  /** A reseller's name and mobile are personal data: recorded as changed, never with a value. */
  public static List<Audit.Change> reseller(Results.Reseller before, Results.Reseller after) {
    List<Audit.Change> changes = new ArrayList<>();
    if (!before.name().equals(after.name())) changes.add(Audit.Change.changed(Audit.Field.RESELLER_NAME));
    if (!before.mobile().equals(after.mobile()))
      changes.add(Audit.Change.changed(Audit.Field.RESELLER_MOBILE));
    return changes;
  }

  public static List<Audit.Change> settings(Results.Business before, Results.Business after) {
    var changes = new Changes();
    changes.add(Audit.Field.NAME, before.name(), after.name());
    changes.add(Audit.Field.CUTOFF, time(before.cutoff()), time(after.cutoff()));
    changes.add(Audit.Field.DELIVERY_DAYS, days(before.deliveryDays()), days(after.deliveryDays()));
    return changes.list;
  }

  public static List<Audit.Change> orderWindow(Results.Business before, Results.Business after) {
    var changes = new Changes();
    changes.add(
        Audit.Field.ORDER_WINDOW_START, time(before.orderWindowStart()), time(after.orderWindowStart()));
    changes.add(
        Audit.Field.ORDER_WINDOW_END, time(before.orderWindowEnd()), time(after.orderWindowEnd()));
    changes.add(
        Audit.Field.RESTRICTED_DAYS, days(before.restrictedDays()), days(after.restrictedDays()));
    return changes.list;
  }

  /** The changes of one save, in the order the fields are compared. */
  private static final class Changes {
    private final List<Audit.Change> list = new ArrayList<>();

    void add(Audit.Field field, String from, String to) {
      if (!Objects.equals(from, to)) list.add(new Audit.Change(field, from, to));
    }
  }

  private static String money(BigDecimal amount) {
    return amount == null ? null : amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
  }

  private static String quantity(BigDecimal quantity) {
    return quantity == null ? null : Quantity.wire(quantity).toPlainString();
  }

  private static String flag(boolean value) {
    return Boolean.toString(value);
  }

  private static String time(LocalTime time) {
    return time == null ? null : String.format("%02d:%02d", time.getHour(), time.getMinute());
  }

  /** Weekdays ascending, or nothing for none. */
  private static String days(List<Integer> days) {
    if (days.isEmpty()) return null;
    return days.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
  }
}
