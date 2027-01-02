package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Audit.Change;
import ph.com.ridgewell.county.domain.Audit.Field;

/** Which stored values a save changed, as the audit log records them. */
class AuditChangesTest {
  private static Results.Product product(
      String name, String unit, String price, boolean active, String minimum) {
    return new Results.Product(
        7, name, unit, "pack".equals(unit) ? 1 : 2, "kg".equals(unit), new BigDecimal(price), active, new BigDecimal(minimum), false, false, List.of(), List.of());
  }

  private static final Results.Product HAMONADO = product("Hamonado", "pack", "120.00", true, "0");

  @Test
  void aCreatedProductRecordsItsFiveValuesFromNothing() {
    assertEquals(
        List.of(
            new Change(Field.NAME, null, "Longganisa"),
            new Change(Field.UNIT, null, "kg"),
            new Change(Field.PRICE, null, "95.50"),
            new Change(Field.ACTIVE, null, "false"),
            new Change(Field.MIN_ORDER_QUANTITY, null, "1.5")),
        AuditChanges.created(product("Longganisa", "kg", "95.5", false, "1.500")));
  }

  @Test
  void aProductSaveRecordsOnlyTheFieldsThatDiffer() {
    assertEquals(
        List.of(new Change(Field.PRICE, "120.00", "135.00")),
        AuditChanges.product(HAMONADO, product("Hamonado", "pack", "135", true, "0")));
    assertEquals(
        List.of(
            new Change(Field.NAME, "Hamonado", "Hamonado Special"),
            new Change(Field.UNIT, "pack", "kg"),
            new Change(Field.ACTIVE, "true", "false"),
            new Change(Field.MIN_ORDER_QUANTITY, "0", "1.5")),
        AuditChanges.product(
            HAMONADO, product("Hamonado Special", "kg", "120.00", false, "1.5")));
  }

  @Test
  void anEqualProductGivesNoChangeWhateverTheScaleOfItsNumbers() {
    assertEquals(List.of(), AuditChanges.product(HAMONADO, HAMONADO));
    assertEquals(
        List.of(),
        AuditChanges.product(
            product("Tocino", "kg", "120.00", true, "1.5"),
            product("Tocino", "kg", "120", true, "1.500")));
  }

  private static Results.Product siomai(String name, long unitId, boolean fractional) {
    return new Results.Product(
        7, name, "Tray", unitId, fractional, new BigDecimal("120"), true, BigDecimal.ZERO, false, false, List.of(), List.of());
  }

  @Test
  void aMoveBetweenTwoUnitsOfOneNameIsRecordedAndKeepingTheUnitIsNot() {
    assertEquals(
        List.of(
            new Change(Field.NAME, "Siomai", "Siomai Special"),
            new Change(Field.UNIT, "Tray", "Tray")),
        AuditChanges.product(siomai("Siomai", 4, false), siomai("Siomai Special", 5, true)));
    assertEquals(
        List.of(), AuditChanges.product(siomai("Siomai", 4, false), siomai("Siomai", 4, false)));
  }

  @Test
  void aCreatedUnitRecordsItsNameWhetherItTakesFractionsAndActiveFromNothing() {
    assertEquals(
        List.of(
            new Change(Field.NAME, null, "Tray"),
            new Change(Field.FRACTIONAL, null, "false"),
            new Change(Field.ACTIVE, null, "true")),
        AuditChanges.created(new Results.Unit(4, "Tray", false, true)));
  }

  @Test
  void aUnitSaveRecordsOnlyTheFieldsThatDiffer() {
    var tray = new Results.Unit(4, "Tray", false, true);
    assertEquals(
        List.of(new Change(Field.NAME, "Tray", "Crate")),
        AuditChanges.unit(tray, new Results.Unit(4, "Crate", false, true)));
    assertEquals(
        List.of(new Change(Field.ACTIVE, "true", "false")),
        AuditChanges.unit(tray, new Results.Unit(4, "Tray", false, false)));
    assertEquals(List.of(), AuditChanges.unit(tray, tray));
  }

  private static Results.Business business(
      String name,
      String cutoff,
      List<Integer> deliveryDays,
      String start,
      String end,
      List<Integer> restrictedDays) {
    return new Results.Business(
        1,
        name,
        LocalTime.parse(cutoff),
        deliveryDays,
        start == null ? null : LocalTime.parse(start),
        end == null ? null : LocalTime.parse(end),
        restrictedDays);
  }

  private static final Results.Business SHOP =
      business("Ridgewell", "16:00", List.of(1, 2, 3), null, null, List.of());

  @Test
  void aSettingsSaveRecordsTheNameCutoffAndDeliveryDaysThatDiffer() {
    assertEquals(
        List.of(
            new Change(Field.NAME, "Ridgewell", "Ridgewell Foods"),
            new Change(Field.CUTOFF, "16:00", "09:30"),
            new Change(Field.DELIVERY_DAYS, "1,2,3", "1,5,7")),
        AuditChanges.settings(
            SHOP, business("Ridgewell Foods", "09:30", List.of(7, 1, 5), null, null, List.of())));
    assertEquals(
        List.of(new Change(Field.CUTOFF, "16:00", "15:00")),
        AuditChanges.settings(
            SHOP, business("Ridgewell", "15:00", List.of(3, 2, 1), "08:00", "12:00", List.of(7))));
  }

  @Test
  void anEqualSettingsSaveGivesNoChangeWhateverTheOrderOfTheDays() {
    assertEquals(
        List.of(),
        AuditChanges.settings(
            SHOP, business("Ridgewell", "16:00", List.of(3, 1, 2), null, null, List.of())));
  }

  // PUT /settings takes a cut-off with seconds and GET /settings answers them (HH:mm:ss), so a
  // move of seconds alone is a stored change and is recorded to the second; a whole minute keeps
  // its HH:mm text.
  @Test
  void aCutoffMovedBySecondsIsRecordedToTheSecond() {
    assertEquals(
        List.of(new Change(Field.CUTOFF, "16:00", "16:00:59")),
        AuditChanges.settings(
            SHOP, business("Ridgewell", "16:00:59", List.of(1, 2, 3), null, null, List.of())));
    assertEquals(
        List.of(new Change(Field.CUTOFF, "16:00:30", "16:05:10")),
        AuditChanges.settings(
            business("Ridgewell", "16:00:30", List.of(1, 2, 3), null, null, List.of()),
            business("Ridgewell", "16:05:10", List.of(1, 2, 3), null, null, List.of())));
  }

  // The API answers a time to the second, and the database keeps microseconds where Java keeps
  // nanoseconds: below a second is not what the log records.
  @Test
  void aCutoffMovedByLessThanASecondGivesNoChange() {
    assertEquals(
        List.of(),
        AuditChanges.settings(
            business("Ridgewell", "16:00:59", List.of(1, 2, 3), null, null, List.of()),
            business("Ridgewell", "16:00:59.5", List.of(1, 2, 3), null, null, List.of())));
  }

  @Test
  void anOrderWindowSaveRecordsTheHoursAndClosedDaysThatDiffer() {
    assertEquals(
        List.of(
            new Change(Field.ORDER_WINDOW_START, null, "08:00"),
            new Change(Field.ORDER_WINDOW_END, null, "12:30"),
            new Change(Field.RESTRICTED_DAYS, null, "6,7")),
        AuditChanges.orderWindow(
            SHOP, business("Ridgewell", "16:00", List.of(1, 2, 3), "08:00", "12:30", List.of(7, 6))));
    var open = business("Ridgewell", "16:00", List.of(1, 2, 3), "08:00", "12:30", List.of(7));
    assertEquals(
        List.of(
            new Change(Field.ORDER_WINDOW_START, "08:00", null),
            new Change(Field.ORDER_WINDOW_END, "12:30", null),
            new Change(Field.RESTRICTED_DAYS, "7", null)),
        AuditChanges.orderWindow(open, SHOP));
    assertEquals(
        List.of(new Change(Field.ORDER_WINDOW_END, "12:30", "13:00")),
        AuditChanges.orderWindow(
            open, business("Other", "09:00", List.of(1), "08:00", "13:00", List.of(7))));
  }

  @Test
  void anEqualOrderWindowGivesNoChange() {
    var open = business("Ridgewell", "16:00", List.of(1, 2, 3), "08:00", "12:30", List.of(6, 7));
    assertEquals(
        List.of(),
        AuditChanges.orderWindow(
            open, business("Ridgewell", "16:00", List.of(1, 2, 3), "08:00", "12:30", List.of(7, 6))));
    assertEquals(List.of(), AuditChanges.orderWindow(SHOP, SHOP));
  }

  private static Results.Reseller reseller(String name, String mobile) {
    return reseller(name, mobile, List.of());
  }

  private static Results.Reseller reseller(String name, String mobile, List<Integer> days) {
    return new Results.Reseller(
        3,
        name,
        mobile,
        ResellerStatus.INVITED,
        "tokentokentokentoken22",
        "https://county.example/order/tokentokentokentoken22",
        Instant.parse("2027-03-01T00:00:00Z"),
        null,
        null,
        days,
        1,
        false,
        null,
        null);
  }

  @Test
  void aResellersChangedNameAndMobileAreRecordedWithNoValue() {
    var rosa = reseller("Rosa", "+639171234567");
    assertEquals(
        List.of(Change.changed(Field.RESELLER_NAME), Change.changed(Field.RESELLER_MOBILE)),
        AuditChanges.reseller(rosa, reseller("Rosa Cruz", "+639181234567")));
    assertEquals(
        List.of(Change.changed(Field.RESELLER_NAME)),
        AuditChanges.reseller(rosa, reseller("Rosa Cruz", "+639171234567")));
    assertEquals(
        List.of(Change.changed(Field.RESELLER_MOBILE)),
        AuditChanges.reseller(rosa, reseller("Rosa", "+639181234567")));
    assertEquals(List.of(), AuditChanges.reseller(rosa, reseller("Rosa", "+639171234567")));
  }

  @Test
  void aPriceTierSaveRecordsTheNameAndActiveThatDiffer() {
    var gold = new Results.PriceTier(4, "Gold", true);
    assertEquals(
        List.of(new Change(Field.NAME, "Gold", "Platinum"), new Change(Field.ACTIVE, "true", "false")),
        AuditChanges.priceTier(gold, new Results.PriceTier(4, "Platinum", false)));
    assertEquals(List.of(), AuditChanges.priceTier(gold, new Results.PriceTier(4, "Gold", true)));
    assertEquals(
        List.of(new Change(Field.NAME, null, "Gold"), new Change(Field.ACTIVE, null, "true")),
        AuditChanges.created(gold));
  }

  @Test
  void aTierPriceRecordsItsPriceFromAndToNothing() {
    assertEquals(
        List.of(new Change(Field.PRICE, null, "100.00")),
        AuditChanges.tierPrice(null, new BigDecimal("100")));
    assertEquals(
        List.of(new Change(Field.PRICE, "100.00", "95.00")),
        AuditChanges.tierPrice(new BigDecimal("100.00"), new BigDecimal("95")));
    assertEquals(
        List.of(new Change(Field.PRICE, "95.00", null)),
        AuditChanges.tierPrice(new BigDecimal("95.00"), null));
    assertEquals(
        List.of(), AuditChanges.tierPrice(new BigDecimal("95.00"), new BigDecimal("95")));
    assertEquals(List.of(), AuditChanges.tierPrice(null, null));
  }

  // Plan PI12, U1: the target is the variant, so the two values say which of its lots it was.
  @Test
  void aCorrectedLotRecordsItsCodeAndItsDateWhicheverOfThemChanged() {
    var a1 = new LotRules.Identity("A1", LocalDate.of(2028, 2, 14));
    assertEquals(
        List.of(
            new Change(Field.LOT_CODE, "A1", "A1"),
            new Change(Field.LOT_EXPIRY, "2028-02-14", "2027-02-14")),
        AuditChanges.lot(a1, new LotRules.Identity("A1", LocalDate.of(2027, 2, 14))));
    assertEquals(
        List.of(
            new Change(Field.LOT_CODE, "", "a1"), new Change(Field.LOT_EXPIRY, "2028-02-14", "")),
        AuditChanges.lot(
            new LotRules.Identity("", LocalDate.of(2028, 2, 14)),
            new LotRules.Identity("a1", null)));
    assertEquals(
        List.of(), AuditChanges.lot(a1, new LotRules.Identity("A1", LocalDate.of(2028, 2, 14))));
  }

  @Test
  void aResellersTierRecordsTheTierNamesWithNothingForBasePrices() {
    assertEquals(
        List.of(new Change(Field.PRICE_TIER, null, "Gold")),
        AuditChanges.resellerTier(null, null, 1L, "Gold"));
    assertEquals(
        List.of(new Change(Field.PRICE_TIER, "Gold", "Silver")),
        AuditChanges.resellerTier(1L, "Gold", 2L, "Silver"));
    assertEquals(
        List.of(new Change(Field.PRICE_TIER, "Gold", null)),
        AuditChanges.resellerTier(1L, "Gold", null, null));
    assertEquals(List.of(), AuditChanges.resellerTier(1L, "Gold", 1L, "Gold"));
    assertEquals(List.of(), AuditChanges.resellerTier(null, null, null, null));
  }

  @Test
  void aMoveBetweenTwoTiersOfTheSameNameIsRecordedWithTheirNames() {
    assertEquals(
        List.of(new Change(Field.PRICE_TIER, "Gold", "Gold")),
        AuditChanges.resellerTier(1L, "Gold", 2L, "Gold"));
  }

  private static Results.DeliveryCalendar cutoffs(Results.DayCutoff... cutoffs) {
    return new Results.DeliveryCalendar(List.of(cutoffs), List.of());
  }

  private static Results.DayCutoff cutoff(int day, String time) {
    return new Results.DayCutoff(day, LocalTime.parse(time));
  }

  @Test
  void theCutoffsByWeekdayAreRecordedAsOneValueInWeekdayOrderAndNothingForNone() {
    var none = cutoffs();
    var friSat = cutoffs(cutoff(6, "12:00"), cutoff(5, "12:00"));
    assertEquals(
        List.of(new Change(Field.DAY_CUTOFFS, null, "5=12:00,6=12:00")),
        AuditChanges.dayCutoffs(none, friSat));
    assertEquals(
        List.of(new Change(Field.DAY_CUTOFFS, "5=12:00,6=12:00", null)),
        AuditChanges.dayCutoffs(friSat, none));
    assertEquals(
        List.of(new Change(Field.DAY_CUTOFFS, "5=12:00,6=12:00", "5=11:30,6=12:00")),
        AuditChanges.dayCutoffs(friSat, cutoffs(cutoff(5, "11:30"), cutoff(6, "12:00"))));
  }

  @Test
  void equalCutoffsGiveNoChangeWhateverTheirOrderOrTheDaysWithoutDelivery() {
    var friSat = cutoffs(cutoff(5, "12:00"), cutoff(6, "12:00"));
    var closed =
        new Results.DeliveryCalendar(
            List.of(cutoff(6, "12:00"), cutoff(5, "12:00")),
            List.of(new Results.Blackout(LocalDate.of(2026, 11, 17), "", 0)));
    assertEquals(List.of(), AuditChanges.dayCutoffs(friSat, closed));
    assertEquals(List.of(), AuditChanges.dayCutoffs(cutoffs(), cutoffs()));
  }

  @Test
  void sevenCutoffsFitARecordedValue() {
    var seven =
        cutoffs(
            cutoff(1, "23:59"),
            cutoff(2, "23:59"),
            cutoff(3, "23:59"),
            cutoff(4, "23:59"),
            cutoff(5, "23:59"),
            cutoff(6, "23:59"),
            cutoff(7, "23:59"));
    assertEquals(
        "1=23:59,2=23:59,3=23:59,4=23:59,5=23:59,6=23:59,7=23:59",
        AuditChanges.dayCutoffs(cutoffs(), seven).getFirst().to());
  }

  @Test
  void aDayWithoutDeliveryIsRecordedByItsDateFromAndToNothing() {
    var tuesday = LocalDate.of(2026, 11, 17);
    assertEquals(
        List.of(new Change(Field.BLACKOUT_DATE, null, "2026-11-17")),
        AuditChanges.blackoutSet(tuesday));
    assertEquals(
        List.of(new Change(Field.BLACKOUT_DATE, "2026-11-17", null)),
        AuditChanges.blackoutRemoved(tuesday));
  }

  @Test
  void aResellersDeliveryDaysAreRecordedAscendingAndNothingForNone() {
    var none = reseller("Rosa", "+639171234567", List.of());
    var tueFri = reseller("Rosa", "+639171234567", List.of(5, 2));
    assertEquals(
        List.of(new Change(Field.DELIVERY_DAYS, null, "2,5")), AuditChanges.resellerDays(none, tueFri));
    assertEquals(
        List.of(new Change(Field.DELIVERY_DAYS, "2,5", null)), AuditChanges.resellerDays(tueFri, none));
    assertEquals(
        List.of(),
        AuditChanges.resellerDays(tueFri, reseller("Rosa Cruz", "+639181234567", List.of(2, 5))));
    assertEquals(List.of(), AuditChanges.resellerDays(none, none));
  }

  private static Results.SellingUnit crate(String price, boolean active) {
    return new Results.SellingUnit(
        9, 3, "500 g", 5, "Case", false, 24, new BigDecimal(price), active);
  }

  @Test
  void aNewSellingUnitRecordsItsUnitWhatItContainsItsPriceAndThatItIsInUse() {
    assertEquals(
        List.of(
            new Change(Field.UNIT, null, "Case"),
            new Change(Field.CONTAINS, null, "24"),
            new Change(Field.PRICE, null, "2400.00"),
            new Change(Field.ACTIVE, null, "true")),
        AuditChanges.created(crate("2400", true)));
  }

  @Test
  void aSavedSellingUnitRecordsOnlyTheFieldsThatDiffer() {
    var before = crate("2400", true);
    assertEquals(List.of(), AuditChanges.sellingUnit(before, crate("2400.00", true)));
    assertEquals(
        List.of(
            new Change(Field.PRICE, "2400.00", "2500.00"),
            new Change(Field.ACTIVE, "true", "false")),
        AuditChanges.sellingUnit(before, crate("2500", false)));
  }

  private static Results.Variant variant(String label, boolean active) {
    return new Results.Variant(3, 7, label, active);
  }

  @Test
  void aNewVariantRecordsItsLabelItsPriceAndThatItIsInUse() {
    assertEquals(
        List.of(
            new Change(Field.LABEL, null, "500 g"),
            new Change(Field.PRICE, null, "220.00"),
            new Change(Field.ACTIVE, null, "true")),
        AuditChanges.created(variant("500 g", true), new BigDecimal("220")));
  }

  @Test
  void aSavedVariantRecordsOnlyTheFieldsThatDiffer() {
    var before = variant("500 g", true);
    assertEquals(List.of(), AuditChanges.variant(before, variant("500 g", true)));
    assertEquals(
        List.of(new Change(Field.LABEL, "500 g", "Half kilo")),
        AuditChanges.variant(before, variant("Half kilo", true)));
    assertEquals(
        List.of(new Change(Field.LABEL, "500 g", ""), new Change(Field.ACTIVE, "true", "false")),
        AuditChanges.variant(before, variant("", false)));
  }

  /** A recipe that makes this much, null for none, from ingredients as {@code "variant quantity"}. */
  private static Results.Recipe recipe(String yield, String... lines) {
    return new Results.Recipe(
        7,
        3,
        "Tocino",
        "250 g",
        "Pack",
        false,
        yield == null ? null : new BigDecimal(yield),
        java.util.Arrays.stream(lines)
            .map(line -> line.split(" "))
            .map(
                line ->
                    new Results.RecipeLine(
                        Long.parseLong(line[0]),
                        8,
                        "Pork",
                        "",
                        "Kilo",
                        true,
                        new BigDecimal(line[1]),
                        true))
            .toList());
  }

  // Plan PI13, A21
  @Test
  void aSavedRecipeRecordsItsYieldAndOnlyThatItsIngredientsChanged() {
    var none = recipe(null);
    var saved = recipe("48", "4 10", "5 1.5");
    var ingredients = Change.changed(Field.RECIPE_INGREDIENTS);
    assertEquals(
        List.of(new Change(Field.RECIPE_YIELD, null, "48"), ingredients),
        AuditChanges.recipe(none, saved));
    assertEquals(
        List.of(new Change(Field.RECIPE_YIELD, "48", null), ingredients),
        AuditChanges.recipe(saved, none));
    assertEquals(
        List.of(new Change(Field.RECIPE_YIELD, "48", "50")),
        AuditChanges.recipe(saved, recipe("50.000", "4 10", "5 1.5")));
    for (var other :
        List.of(recipe("48", "4 11", "5 1.5"), recipe("48", "4 10"), recipe("48", "4 10", "6 1.5")))
      assertEquals(List.of(ingredients), AuditChanges.recipe(saved, other));
    assertEquals(
        List.of(), AuditChanges.recipe(saved, recipe("48.000", "5 1.500", "4 10.000")));
    assertEquals(List.of(), AuditChanges.recipe(none, none));
  }

  private static Purchases.Supplier supplier(
      String name, String contact, String mobile, String email, String address, String note,
      boolean active) {
    return new Purchases.Supplier(5, name, contact, mobile, email, address, note, active);
  }

  // Plan PI14, S6
  @Test
  void aSuppliersNameAndContactAreRecordedAsChangedAndWhetherItIsActiveWithItsValues() {
    var acme = supplier("Acme", "Maria", "+639175550101", "a@acme.example", "Pasig", "", true);
    var contact = List.of(Change.changed(Field.SUPPLIER_CONTACT));
    assertEquals(List.of(), AuditChanges.supplier(acme, acme));
    assertEquals(
        List.of(Change.changed(Field.SUPPLIER_NAME)),
        AuditChanges.supplier(
            acme,
            supplier("Acme Flour", "Maria", "+639175550101", "a@acme.example", "Pasig", "", true)));
    for (var changed :
        List.of(
            supplier("Acme", "Jun", "+639175550101", "a@acme.example", "Pasig", "", true),
            supplier("Acme", "Maria", null, "a@acme.example", "Pasig", "", true),
            supplier("Acme", "Maria", "+639175550101", null, "Pasig", "", true),
            supplier("Acme", "Maria", "+639175550101", "a@acme.example", "Pasay", "", true),
            supplier("Acme", "Maria", "+639175550101", "a@acme.example", "Pasig", "x", true)))
      assertEquals(contact, AuditChanges.supplier(acme, changed));
    assertEquals(
        List.of(
            Change.changed(Field.SUPPLIER_NAME),
            Change.changed(Field.SUPPLIER_CONTACT),
            new Change(Field.ACTIVE, "true", "false")),
        AuditChanges.supplier(acme, supplier("Bayan", "", null, null, "", "", false)));
  }

  // Plan PI17, A-C3: recorded also when one test key follows another, since the account may differ.
  @Test
  void aPayMongoAccountIsRecordedByItsModeBeforeAndAfterAlsoWhenTheTwoAreTheSame() {
    var mode = Field.ONLINE_PAYMENTS_MODE;
    assertEquals(
        List.of(new Change(mode, null, "test")),
        AuditChanges.onlinePayments(null, OnlineRules.Mode.TEST));
    assertEquals(
        List.of(new Change(mode, "test", "live")),
        AuditChanges.onlinePayments(OnlineRules.Mode.TEST, OnlineRules.Mode.LIVE));
    assertEquals(
        List.of(new Change(mode, "test", "test")),
        AuditChanges.onlinePayments(OnlineRules.Mode.TEST, OnlineRules.Mode.TEST));
    assertEquals(
        List.of(new Change(mode, "live", null)),
        AuditChanges.onlinePayments(OnlineRules.Mode.LIVE, null));
  }

  // Plan PI19, C-C1
  @Test
  void aSemaphoreAccountIsRecordedByItsSenderNameWhenThatChanges() {
    var name = Field.SMS_SENDER_NAME;
    assertEquals(List.of(new Change(name, null, "ROSA")), AuditChanges.smsSenderName(null, "ROSA"));
    assertEquals(
        List.of(new Change(name, "ROSA", "NENA")), AuditChanges.smsSenderName("ROSA", "NENA"));
    assertEquals(List.of(new Change(name, "ROSA", null)), AuditChanges.smsSenderName("ROSA", null));
    assertEquals(List.of(), AuditChanges.smsSenderName("ROSA", "ROSA"));
    assertEquals(List.of(), AuditChanges.smsSenderName(null, null));
  }
}
