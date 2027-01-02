package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Audit.Action;
import ph.com.ridgewell.county.domain.Audit.Area;
import ph.com.ridgewell.county.domain.Audit.Change;
import ph.com.ridgewell.county.domain.Audit.Field;
import ph.com.ridgewell.county.domain.Audit.Kind;
import ph.com.ridgewell.county.domain.Audit.Target;

/** The audit log's words: its actions, areas and fields, and what an entry may refer to and hold. */
class AuditTest {
  @Test
  void everyActionHasAnAreaAndTheKindOfRecordItRefersTo() {
    Map<Area, Integer> perArea = new EnumMap<>(Area.class);
    for (Action action : Action.values()) {
      assertNotNull(action.area(), action.name());
      assertNotNull(action.kind(), action.name());
      perArea.merge(action.area(), 1, Integer::sum);
    }
    assertEquals(56, Action.values().length);
    assertEquals(
        Map.of(
            Area.CATALOG, 20,
            Area.RESELLERS, 10,
            Area.SETTINGS, 12,
            Area.STAFF, 4,
            Area.QUOTES, 3,
            Area.PURCHASING, 7),
        perArea);
  }

  @Test
  void theActionsReferToTheRecordsOfThePlansTable() {
    assertEquals(Kind.PRODUCT, Action.PRODUCT_CREATED.kind());
    assertEquals(Kind.PRODUCT, Action.PRODUCT_UPDATED.kind());
    assertEquals(Kind.PRICE_TIER, Action.PRICE_TIER_UPDATED.kind());
    assertEquals(Kind.TIER_PRICE, Action.TIER_PRICE_SET.kind());
    assertEquals(Kind.TIER_PRICE, Action.TIER_PRICE_CLEARED.kind());
    assertEquals(Kind.UNIT, Action.UNIT_CREATED.kind());
    assertEquals(Kind.UNIT, Action.UNIT_UPDATED.kind());
    assertEquals(Area.CATALOG, Action.SELLING_UNIT_CREATED.area());
    assertEquals(Kind.SELLING_UNIT, Action.SELLING_UNIT_CREATED.kind());
    assertEquals(Area.CATALOG, Action.SELLING_UNIT_UPDATED.area());
    assertEquals(Kind.SELLING_UNIT, Action.SELLING_UNIT_UPDATED.kind());
    assertEquals(Area.CATALOG, Action.VARIANT_CREATED.area());
    assertEquals(Kind.VARIANT, Action.VARIANT_CREATED.kind());
    assertEquals(Area.CATALOG, Action.VARIANT_UPDATED.area());
    assertEquals(Kind.VARIANT, Action.VARIANT_UPDATED.kind());
    assertEquals(Area.CATALOG, Action.STOCK_TRACKING_STARTED.area());
    assertEquals(Kind.PRODUCT, Action.STOCK_TRACKING_STARTED.kind());
    assertEquals(Area.CATALOG, Action.STOCK_TRACKING_STOPPED.area());
    assertEquals(Kind.PRODUCT, Action.STOCK_TRACKING_STOPPED.kind());
    assertEquals(Area.CATALOG, Action.LOT_TRACKING_STARTED.area());
    assertEquals(Kind.PRODUCT, Action.LOT_TRACKING_STARTED.kind());
    assertEquals(Area.CATALOG, Action.LOT_TRACKING_STOPPED.area());
    assertEquals(Kind.PRODUCT, Action.LOT_TRACKING_STOPPED.kind());
    assertEquals(Area.CATALOG, Action.LOT_CORRECTED.area());
    assertEquals(Kind.VARIANT, Action.LOT_CORRECTED.kind());
    assertEquals(Area.CATALOG, Action.REORDER_POINT_CHANGED.area());
    assertEquals(Kind.VARIANT, Action.REORDER_POINT_CHANGED.kind());
    assertEquals(Area.CATALOG, Action.RECIPE_SAVED.area());
    assertEquals(Kind.VARIANT, Action.RECIPE_SAVED.kind());
    assertEquals(Area.CATALOG, Action.RECIPE_REMOVED.area());
    assertEquals(Kind.VARIANT, Action.RECIPE_REMOVED.kind());
    assertEquals(Area.RESELLERS, Action.RESELLER_TIER_CHANGED.area());
    assertEquals(Kind.RESELLER, Action.RESELLER_TIER_CHANGED.kind());
    assertEquals(Area.RESELLERS, Action.RESELLER_BRANCH_CHANGED.area());
    assertEquals(Kind.RESELLER, Action.RESELLER_BRANCH_CHANGED.kind());
    assertEquals(Kind.RESELLER, Action.RESELLER_LINK_REISSUED.kind());
    assertEquals(Area.RESELLERS, Action.RESELLER_DELIVERY_DAYS_CHANGED.area());
    assertEquals(Kind.RESELLER, Action.RESELLER_DELIVERY_DAYS_CHANGED.kind());
    assertEquals(Area.RESELLERS, Action.RESELLER_SMS_STARTED.area());
    assertEquals(Kind.RESELLER, Action.RESELLER_SMS_STARTED.kind());
    assertEquals(Area.RESELLERS, Action.RESELLER_SMS_STOPPED.area());
    assertEquals(Kind.RESELLER, Action.RESELLER_SMS_STOPPED.kind());
    assertEquals(Kind.BUSINESS, Action.SETTINGS_CHANGED.kind());
    assertEquals(Kind.BUSINESS, Action.ORDER_WINDOW_CHANGED.kind());
    assertEquals(Area.SETTINGS, Action.DAY_CUTOFFS_CHANGED.area());
    assertEquals(Kind.BUSINESS, Action.DAY_CUTOFFS_CHANGED.kind());
    assertEquals(Area.SETTINGS, Action.DELIVERY_BLACKOUT_SET.area());
    assertEquals(Kind.BUSINESS, Action.DELIVERY_BLACKOUT_SET.kind());
    assertEquals(Area.SETTINGS, Action.DELIVERY_BLACKOUT_REMOVED.area());
    assertEquals(Kind.BUSINESS, Action.DELIVERY_BLACKOUT_REMOVED.kind());
    assertEquals(Area.SETTINGS, Action.BRANCH_CREATED.area());
    assertEquals(Kind.BRANCH, Action.BRANCH_CREATED.kind());
    assertEquals(Area.SETTINGS, Action.BRANCH_UPDATED.area());
    assertEquals(Kind.BRANCH, Action.BRANCH_UPDATED.kind());
    assertEquals(Area.SETTINGS, Action.BRANCH_CLOSED.area());
    assertEquals(Kind.BRANCH, Action.BRANCH_CLOSED.kind());
    assertEquals(Area.SETTINGS, Action.ONLINE_PAYMENTS_CONNECTED.area());
    assertEquals(Kind.BUSINESS, Action.ONLINE_PAYMENTS_CONNECTED.kind());
    assertEquals(Area.SETTINGS, Action.ONLINE_PAYMENTS_DISCONNECTED.area());
    assertEquals(Kind.BUSINESS, Action.ONLINE_PAYMENTS_DISCONNECTED.kind());
    assertEquals(Area.SETTINGS, Action.SMS_CONNECTED.area());
    assertEquals(Kind.BUSINESS, Action.SMS_CONNECTED.kind());
    assertEquals(Area.SETTINGS, Action.SMS_DISCONNECTED.area());
    assertEquals(Kind.BUSINESS, Action.SMS_DISCONNECTED.kind());
    assertEquals(Kind.INVITATION, Action.STAFF_INVITED.kind());
    assertEquals(Kind.INVITATION, Action.STAFF_INVITATION_CANCELLED.kind());
    assertEquals(Kind.INVITATION, Action.STAFF_JOINED.kind());
    assertEquals(Kind.STAFF, Action.STAFF_REMOVED.kind());
    assertEquals(Kind.QUOTE, Action.QUOTE_SENT.kind());
    assertEquals(Area.PURCHASING, Action.SUPPLIER_CREATED.area());
    assertEquals(Kind.SUPPLIER, Action.SUPPLIER_CREATED.kind());
    assertEquals(Area.PURCHASING, Action.SUPPLIER_UPDATED.area());
    assertEquals(Kind.SUPPLIER, Action.SUPPLIER_UPDATED.kind());
    assertEquals(Area.PURCHASING, Action.PURCHASE_ORDER_CREATED.area());
    assertEquals(Kind.PURCHASE_ORDER, Action.PURCHASE_ORDER_CREATED.kind());
    assertEquals(Area.PURCHASING, Action.PURCHASE_ORDER_ORDERED.area());
    assertEquals(Kind.PURCHASE_ORDER, Action.PURCHASE_ORDER_ORDERED.kind());
    assertEquals(Area.PURCHASING, Action.PURCHASE_ORDER_CLOSED.area());
    assertEquals(Kind.PURCHASE_ORDER, Action.PURCHASE_ORDER_CLOSED.kind());
    assertEquals(Area.PURCHASING, Action.PURCHASE_ORDER_CANCELLED.area());
    assertEquals(Kind.PURCHASE_ORDER, Action.PURCHASE_ORDER_CANCELLED.kind());
    assertEquals(Area.PURCHASING, Action.PURCHASE_ORDER_UPDATED.area());
    assertEquals(Kind.PURCHASE_ORDER, Action.PURCHASE_ORDER_UPDATED.kind());
  }

  @Test
  void theWireTextOfAnActionAreaAndFieldIsItsLowerCaseName() {
    for (Action action : Action.values())
      assertEquals(action.name().toLowerCase(Locale.ROOT), action.wire());
    for (Area area : Area.values()) assertEquals(area.name().toLowerCase(Locale.ROOT), area.wire());
    for (Field field : Field.values())
      assertEquals(field.name().toLowerCase(Locale.ROOT), field.wire());
    assertEquals("staff_invitation_cancelled", Action.STAFF_INVITATION_CANCELLED.wire());
    assertEquals("min_order_quantity", Field.MIN_ORDER_QUANTITY.wire());
  }

  @Test
  void eachTargetHoldsTheIdsOfItsKindAndNoOther() {
    var tierPrice = Target.tierPrice(3, 14, 4);
    assertEquals(Kind.TIER_PRICE, tierPrice.kind());
    assertEquals(3L, tierPrice.productId());
    assertEquals(14L, tierPrice.sellingUnitId());
    assertEquals(4L, tierPrice.priceTierId());
    assertNull(tierPrice.resellerId());
    assertEquals(Kind.PRODUCT, Target.product(5).kind());
    assertEquals(5L, Target.product(5).productId());
    assertEquals(6L, Target.priceTier(6).priceTierId());
    assertEquals(7L, Target.reseller(7).resellerId());
    assertEquals(8L, Target.quote(8).quoteId());
    assertEquals(9L, Target.invitation(9).invitationId());
    assertEquals(10L, Target.staff(10).staffUserId());
    var unit = Target.unit(11);
    assertEquals(Kind.UNIT, unit.kind());
    assertEquals(11L, unit.unitId());
    assertNull(unit.productId());
    assertNull(tierPrice.unitId());
    var sellingUnit = Target.sellingUnit(12, 13);
    assertEquals(Kind.SELLING_UNIT, sellingUnit.kind());
    assertEquals(12L, sellingUnit.productId());
    assertEquals(13L, sellingUnit.sellingUnitId());
    assertNull(sellingUnit.unitId());
    assertNull(unit.sellingUnitId());
    var variant = Target.variant(12, 15);
    assertEquals(
        new Target(Kind.VARIANT, 12L, null, null, null, null, null, null, null, 15L, null, null, null),
        variant);
    assertNull(sellingUnit.variantId());
    assertNull(tierPrice.variantId());
    var supplier = Target.supplier(16);
    assertEquals(Kind.SUPPLIER, supplier.kind());
    assertEquals(16L, supplier.supplierId());
    assertNull(supplier.purchaseOrderId());
    var purchaseOrder = Target.purchaseOrder(17);
    assertEquals(Kind.PURCHASE_ORDER, purchaseOrder.kind());
    assertEquals(17L, purchaseOrder.purchaseOrderId());
    assertNull(purchaseOrder.supplierId());
    var business = Target.business();
    assertEquals(Kind.BUSINESS, business.kind());
    assertNull(business.unitId());
    assertNull(business.productId());
    assertNull(business.priceTierId());
    assertNull(business.resellerId());
    assertNull(business.quoteId());
    assertNull(business.staffUserId());
    assertNull(business.invitationId());
  }

  // Plan PI15
  @Test
  void aBranchIsATargetOfItsOwn() {
    var branch = assertDoesNotThrow(() -> Target.branch(18));
    assertEquals(Kind.BRANCH, branch.kind());
    assertEquals(18L, branch.branchId());
    assertNull(branch.productId());
    assertNull(Target.business().branchId());
    assertDoesNotThrow(() -> Action.BRANCH_CREATED.check(branch));
    assertThrows(
        IllegalArgumentException.class, () -> Action.BRANCH_CREATED.check(Target.business()));
  }

  @Test
  void anActionRefusesATargetOfAnotherKind() {
    assertDoesNotThrow(() -> Action.PRODUCT_UPDATED.check(Target.product(1)));
    assertDoesNotThrow(() -> Action.TIER_PRICE_SET.check(Target.tierPrice(1, 3, 2)));
    assertDoesNotThrow(() -> Action.SETTINGS_CHANGED.check(Target.business()));
    assertThrows(
        IllegalArgumentException.class, () -> Action.PRODUCT_UPDATED.check(Target.reseller(1)));
    assertThrows(
        IllegalArgumentException.class, () -> Action.TIER_PRICE_SET.check(Target.product(1)));
    assertDoesNotThrow(() -> Action.UNIT_CREATED.check(Target.unit(1)));
    assertThrows(
        IllegalArgumentException.class, () -> Action.UNIT_CREATED.check(Target.product(1)));
    assertThrows(
        IllegalArgumentException.class, () -> Action.VARIANT_CREATED.check(Target.product(1)));
    assertThrows(
        IllegalArgumentException.class,
        () -> Action.VARIANT_CREATED.check(Target.sellingUnit(1, 2)));
    assertDoesNotThrow(() -> Action.VARIANT_CREATED.check(Target.variant(1, 2)));
    assertThrows(
        IllegalArgumentException.class, () -> Action.STAFF_REMOVED.check(Target.invitation(1)));
    assertThrows(
        IllegalArgumentException.class, () -> Action.ORDER_WINDOW_CHANGED.check(Target.quote(1)));
  }

  @Test
  void aResellersNameAndMobileAreRecordedAsChangedAndCannotCarryAValue() {
    var name = Change.changed(Field.RESELLER_NAME);
    assertEquals(Field.RESELLER_NAME, name.field());
    assertNull(name.from());
    assertNull(name.to());
    assertNull(Change.changed(Field.RESELLER_MOBILE).to());
    assertThrows(
        IllegalArgumentException.class,
        () -> new Change(Field.RESELLER_NAME, "Rosa", "Rosa Cruz"));
    assertThrows(IllegalArgumentException.class, () -> new Change(Field.RESELLER_NAME, null, "Rosa"));
    assertThrows(
        IllegalArgumentException.class, () -> new Change(Field.RESELLER_MOBILE, "+639171234567", null));
  }

  // Plan PI13, A21
  @Test
  void whatGoesIntoARecipeIsRecordedAsChangedWithNoValueAndItsYieldWithOne() {
    assertEquals(
        new Change(Field.RECIPE_INGREDIENTS, null, null), Change.changed(Field.RECIPE_INGREDIENTS));
    assertThrows(
        IllegalArgumentException.class, () -> new Change(Field.RECIPE_INGREDIENTS, null, "Pork"));
    assertEquals("48", new Change(Field.RECIPE_YIELD, null, "48").to());
    assertThrows(IllegalArgumentException.class, () -> Change.changed(Field.RECIPE_YIELD));
  }

  @Test
  void aFieldThatCarriesAValueIsNotRecordedAsChangedWithoutOne() {
    assertThrows(IllegalArgumentException.class, () -> Change.changed(Field.PRICE));
    assertThrows(IllegalArgumentException.class, () -> new Change(Field.PRICE, null, null));
    assertDoesNotThrow(() -> new Change(Field.PRICE, null, "120.00"));
    assertDoesNotThrow(() -> new Change(Field.PRICE, "120.00", null));
  }

  @Test
  void aValueIsAtMostEightyCharacters() {
    String eighty = "a".repeat(80);
    assertDoesNotThrow(() -> new Change(Field.NAME, eighty, eighty));
    // Eighty characters that Java counts as 160: the database counts characters, as here.
    String wide = "\uD83C\uDF5E".repeat(80);
    assertDoesNotThrow(() -> new Change(Field.NAME, wide, null));
    assertThrows(IllegalArgumentException.class, () -> new Change(Field.NAME, eighty + "b", "x"));
    assertThrows(IllegalArgumentException.class, () -> new Change(Field.NAME, "x", eighty + "b"));
  }

  // Plan PI14, S6
  @Test
  void whatASupplierIsCalledAndHowItIsReachedAreRecordedAsChangedWithNoValue() {
    for (Field field : new Field[] {Field.SUPPLIER_NAME, Field.SUPPLIER_CONTACT}) {
      assertEquals(new Change(field, null, null), Change.changed(field));
      assertThrows(IllegalArgumentException.class, () -> new Change(field, "Acme", "Bayan"));
    }
  }
}
