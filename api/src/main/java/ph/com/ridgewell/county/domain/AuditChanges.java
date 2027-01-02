package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which stored values a save changed, as the audit log records them: one function per kind of
 * save, over what the service returns before and after it. Only fields that differ are listed, in
 * a fixed order, and equal values give none, except a reseller's tier and a product's unit, which
 * are decided by id and so may record the same name before and after, and a lot's code and date,
 * which are recorded together. Values are text as the
 * API writes them: money with two decimals, a quantity without trailing zeros,
 * {@code true}/{@code false}, a time as {@code HH:mm} or, with seconds, {@code HH:mm:ss}, weekdays
 * as {@code 1,2,3} ascending; nothing is null.
 */
public final class AuditChanges {
  private AuditChanges() {}

  public static List<Audit.Change> created(Results.Product product) {
    return diff(nothing(), values(product));
  }

  /** The ids decide whether the unit changed, since a retired unit and an active one may share a name. */
  public static List<Audit.Change> product(Results.Product before, Results.Product after) {
    var moved = EnumSet.noneOf(Audit.Field.class);
    if (before.unitId() != after.unitId()) moved.add(Audit.Field.UNIT);
    return diff(values(before), values(after), moved);
  }

  public static List<Audit.Change> created(Results.PriceTier tier) {
    return diff(nothing(), values(tier));
  }

  public static List<Audit.Change> priceTier(Results.PriceTier before, Results.PriceTier after) {
    return diff(values(before), values(after));
  }

  public static List<Audit.Change> created(Results.Unit unit) {
    return diff(nothing(), values(unit));
  }

  public static List<Audit.Change> unit(Results.Unit before, Results.Unit after) {
    return diff(values(before), values(after));
  }

  public static List<Audit.Change> created(Results.SellingUnit sellingUnit) {
    return diff(nothing(), values(sellingUnit));
  }

  public static List<Audit.Change> sellingUnit(
      Results.SellingUnit before, Results.SellingUnit after) {
    return diff(values(before), values(after));
  }

  /** A new variant, with the price its base selling unit starts at. */
  public static List<Audit.Change> created(Results.Variant variant, BigDecimal price) {
    var values = values(variant);
    values.put(Audit.Field.PRICE, money(price));
    return diff(nothing(), values);
  }

  public static List<Audit.Change> variant(Results.Variant before, Results.Variant after) {
    return diff(values(before), values(after));
  }

  /** A tier price before and after; null is no tier price, so the product's base price. */
  public static List<Audit.Change> tierPrice(BigDecimal before, BigDecimal after) {
    return diff(one(Audit.Field.PRICE, money(before)), one(Audit.Field.PRICE, money(after)));
  }

  /** A variant's reorder point before and after; null is none. */
  public static List<Audit.Change> reorderPoint(BigDecimal before, BigDecimal after) {
    return diff(
        one(Audit.Field.REORDER_POINT, quantity(before)),
        one(Audit.Field.REORDER_POINT, quantity(after)));
  }

  /**
   * The code and the date of a lot before and after, empty for none. Both are recorded when either
   * changed: the entry is of the variant, and only they say which of its lots it was.
   */
  public static List<Audit.Change> lot(LotRules.Identity before, LotRules.Identity after) {
    if (before.equals(after)) return List.of();
    return diff(
        values(before), values(after), EnumSet.of(Audit.Field.LOT_CODE, Audit.Field.LOT_EXPIRY));
  }

  /** A recipe before and after, one of them of nothing for none: what goes in is not recorded. */
  public static List<Audit.Change> recipe(Results.Recipe before, Results.Recipe after) {
    var changes =
        new ArrayList<>(
            diff(
                one(Audit.Field.RECIPE_YIELD, quantity(before.yield())),
                one(Audit.Field.RECIPE_YIELD, quantity(after.yield()))));
    if (!ingredients(before).equals(ingredients(after)))
      changes.add(Audit.Change.changed(Audit.Field.RECIPE_INGREDIENTS));
    return changes;
  }

  private static Map<Long, String> ingredients(Results.Recipe recipe) {
    return recipe.lines().stream()
        .collect(
            Collectors.toMap(
                Results.RecipeLine::ingredientVariantId, line -> quantity(line.quantity())));
  }

  /**
   * A reseller's tier before and after, by id and name; a null id and name is no tier, so base
   * prices. The ids decide whether it changed, since an inactive tier and an active one may share
   * a name; the names are what is recorded.
   */
  public static List<Audit.Change> resellerTier(
      Long beforeId, String before, Long afterId, String after) {
    if (Objects.equals(beforeId, afterId)) return List.of();
    return List.of(new Audit.Change(Audit.Field.PRICE_TIER, before, after));
  }

  /** The branch a reseller was at and the one they are at now, by name. */
  public static List<Audit.Change> resellerBranch(String before, String after) {
    return List.of(new Audit.Change(Audit.Field.BRANCH, before, after));
  }

  /** A reseller's name and mobile are personal data: recorded as changed, never with a value. */
  public static List<Audit.Change> reseller(Results.Reseller before, Results.Reseller after) {
    List<Audit.Change> changes = new ArrayList<>();
    if (!before.name().equals(after.name())) changes.add(Audit.Change.changed(Audit.Field.RESELLER_NAME));
    if (!before.mobile().equals(after.mobile()))
      changes.add(Audit.Change.changed(Audit.Field.RESELLER_MOBILE));
    return changes;
  }

  /**
   * What a supplier is called and how it is reached are recorded as changed, never with a value;
   * whether it is active is.
   */
  public static List<Audit.Change> supplier(Purchases.Supplier before, Purchases.Supplier after) {
    List<Audit.Change> changes = new ArrayList<>();
    if (!before.name().equals(after.name()))
      changes.add(Audit.Change.changed(Audit.Field.SUPPLIER_NAME));
    if (!contact(before).equals(contact(after)))
      changes.add(Audit.Change.changed(Audit.Field.SUPPLIER_CONTACT));
    changes.addAll(
        diff(
            one(Audit.Field.ACTIVE, flag(before.active())),
            one(Audit.Field.ACTIVE, flag(after.active()))));
    return changes;
  }

  /** Everything of a supplier but its name and whether it is active; null for a mobile it lacks. */
  private static List<String> contact(Purchases.Supplier s) {
    return Arrays.asList(s.contactName(), s.mobile(), s.email(), s.address(), s.note());
  }

  /** A reseller's own delivery days before and after, weekdays ascending, nothing for none. */
  public static List<Audit.Change> resellerDays(Results.Reseller before, Results.Reseller after) {
    return diff(
        one(Audit.Field.DELIVERY_DAYS, days(before.deliveryDays())),
        one(Audit.Field.DELIVERY_DAYS, days(after.deliveryDays())));
  }

  public static List<Audit.Change> settings(Results.Business before, Results.Business after) {
    return diff(settingsValues(before), settingsValues(after));
  }

  /** A new branch, with the calendar it starts with. */
  public static List<Audit.Change> created(BranchResult branch) {
    return diff(nothing(), values(branch));
  }

  public static List<Audit.Change> branch(BranchResult before, BranchResult after) {
    return diff(values(before), values(after));
  }

  public static List<Audit.Change> orderWindow(Results.Business before, Results.Business after) {
    return diff(windowValues(before), windowValues(after));
  }

  /** The weekday cut-offs before and after a save; the days without delivery are not compared. */
  public static List<Audit.Change> dayCutoffs(
      Results.DeliveryCalendar before, Results.DeliveryCalendar after) {
    return diff(
        one(Audit.Field.DAY_CUTOFFS, cutoffs(before.cutoffs())),
        one(Audit.Field.DAY_CUTOFFS, cutoffs(after.cutoffs())));
  }

  /** A day without delivery added: its date, from nothing. */
  public static List<Audit.Change> blackoutSet(LocalDate date) {
    return diff(nothing(), one(Audit.Field.BLACKOUT_DATE, date.toString()));
  }

  /** A day without delivery removed: its date, to nothing. */
  public static List<Audit.Change> blackoutRemoved(LocalDate date) {
    return diff(one(Audit.Field.BLACKOUT_DATE, date.toString()), nothing());
  }

  /** The PayMongo account a business had and has, by its mode; null is none. */
  public static List<Audit.Change> onlinePayments(OnlineRules.Mode before, OnlineRules.Mode after) {
    return List.of(
        new Audit.Change(Audit.Field.ONLINE_PAYMENTS_MODE, text(before), text(after)));
  }

  /** The sender name that texts had and have; null is none of the business's own. */
  public static List<Audit.Change> smsSenderName(String before, String after) {
    return diff(
        one(Audit.Field.SMS_SENDER_NAME, before), one(Audit.Field.SMS_SENDER_NAME, after));
  }

  private static String text(OnlineRules.Mode mode) {
    return mode == null ? null : mode.wire();
  }

  private static Map<Audit.Field, String> values(Results.Product p) {
    var values = nothing();
    values.put(Audit.Field.NAME, p.name());
    values.put(Audit.Field.UNIT, p.unit());
    if (p.price() != null && !SellingUnitRules.unpriced(p.price()))
      values.put(Audit.Field.PRICE, money(p.price()));
    values.put(Audit.Field.ACTIVE, flag(p.active()));
    values.put(Audit.Field.MIN_ORDER_QUANTITY, quantity(p.minOrderQuantity()));
    return values;
  }

  private static Map<Audit.Field, String> values(Results.Unit u) {
    var values = nothing();
    values.put(Audit.Field.NAME, u.name());
    values.put(Audit.Field.FRACTIONAL, flag(u.fractional()));
    values.put(Audit.Field.ACTIVE, flag(u.active()));
    return values;
  }

  private static Map<Audit.Field, String> values(Results.SellingUnit s) {
    var values = nothing();
    values.put(Audit.Field.UNIT, s.unit());
    values.put(Audit.Field.CONTAINS, Integer.toString(s.contains()));
    values.put(Audit.Field.PRICE, money(s.price()));
    values.put(Audit.Field.ACTIVE, flag(s.active()));
    return values;
  }

  private static Map<Audit.Field, String> values(Results.Variant v) {
    var values = nothing();
    values.put(Audit.Field.LABEL, v.label());
    values.put(Audit.Field.ACTIVE, flag(v.active()));
    return values;
  }

  private static Map<Audit.Field, String> values(LotRules.Identity lot) {
    var values = nothing();
    values.put(Audit.Field.LOT_CODE, lot.code());
    values.put(
        Audit.Field.LOT_EXPIRY, lot.expiresOn() == null ? "" : lot.expiresOn().toString());
    return values;
  }

  private static Map<Audit.Field, String> values(Results.PriceTier t) {
    var values = nothing();
    values.put(Audit.Field.NAME, t.name());
    values.put(Audit.Field.ACTIVE, flag(t.active()));
    return values;
  }

  private static Map<Audit.Field, String> settingsValues(Results.Business b) {
    return calendarValues(b.name(), b.cutoff(), b.deliveryDays());
  }

  private static Map<Audit.Field, String> values(BranchResult b) {
    return calendarValues(b.name(), b.cutoff(), b.deliveryDays());
  }

  private static Map<Audit.Field, String> calendarValues(
      String name, LocalTime cutoff, List<Integer> deliveryDays) {
    var values = nothing();
    values.put(Audit.Field.NAME, name);
    values.put(Audit.Field.CUTOFF, time(cutoff));
    values.put(Audit.Field.DELIVERY_DAYS, days(deliveryDays));
    return values;
  }

  private static Map<Audit.Field, String> windowValues(Results.Business b) {
    var values = nothing();
    values.put(Audit.Field.ORDER_WINDOW_START, time(b.orderWindowStart()));
    values.put(Audit.Field.ORDER_WINDOW_END, time(b.orderWindowEnd()));
    values.put(Audit.Field.RESTRICTED_DAYS, days(b.restrictedDays()));
    return values;
  }

  /** No values: what a created record is compared from. */
  private static Map<Audit.Field, String> nothing() {
    return new EnumMap<>(Audit.Field.class);
  }

  private static Map<Audit.Field, String> one(Audit.Field field, String value) {
    var values = nothing();
    values.put(field, value);
    return values;
  }

  /** The fields whose text differs, in the order the fields are declared; a missing one is null. */
  private static List<Audit.Change> diff(
      Map<Audit.Field, String> before, Map<Audit.Field, String> after) {
    return diff(before, after, EnumSet.noneOf(Audit.Field.class));
  }

  /** As {@link #diff(Map, Map)}, and also the fields known to have changed under an equal text. */
  private static List<Audit.Change> diff(
      Map<Audit.Field, String> before, Map<Audit.Field, String> after, Set<Audit.Field> changed) {
    List<Audit.Change> changes = new ArrayList<>();
    for (Audit.Field field : Audit.Field.values()) {
      String from = before.get(field);
      String to = after.get(field);
      if (changed.contains(field) || !Objects.equals(from, to))
        changes.add(new Audit.Change(field, from, to));
    }
    return changes;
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

  /** To the second, as the API answers a time; {@code HH:mm} when the seconds are zero. */
  private static String time(LocalTime time) {
    return time == null ? null : time.truncatedTo(ChronoUnit.SECONDS).toString();
  }

  /** Weekday cut-offs as {@code 5=12:00,6=12:00}, weekdays ascending, or nothing for none. */
  private static String cutoffs(List<Results.DayCutoff> cutoffs) {
    if (cutoffs.isEmpty()) return null;
    return cutoffs.stream()
        .sorted(Comparator.comparingInt(Results.DayCutoff::day))
        .map(c -> c.day() + "=" + time(c.cutoff()))
        .collect(Collectors.joining(","));
  }

  /** Weekdays ascending, or nothing for none. */
  private static String days(List<Integer> days) {
    if (days.isEmpty()) return null;
    return days.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
  }
}
