package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * A business whose ham comes in two variants, both counted in packs: 250 g at 120.00 and 500 g at
 * 220.00. It has a unit Case nothing is sold by yet, and rice in one variant without a label. Rosa
 * buys at the prices of the tier Gold, which starts with none; Ben is on no tier.
 */
record SizeShop(
    DiscrepancyFixtures.Shop base,
    long small,
    long large,
    long smallPack,
    long largePack,
    long kg,
    long crate,
    long gold) {

  static SizeShop make(Connection c, String subject) throws SQLException {
    var base = DiscrepancyFixtures.shop(c, subject);
    for (long other : new long[] {base.saffron(), base.truffle()})
      TestSql.execute(c, "UPDATE product SET active = false WHERE id = ?", other);
    long gold = SellingUnitFixtures.tier(c, base.tenant(), "Gold");
    CaseShop.putOnTier(c, base.rosa(), gold);
    long small = CatalogFixtures.firstVariant(c, base.ham());
    TestSql.execute(c, "UPDATE product_variant SET label = '250 g' WHERE id = ?", small);
    long large = CatalogFixtures.variant(c, base.ham(), "500 g", "220");
    return new SizeShop(
        base,
        small,
        large,
        SellingUnitFixtures.baseOf(c, small),
        SellingUnitFixtures.baseOf(c, large),
        SellingUnitFixtures.base(c, base.rice()),
        UnitFixtures.unit(c, base.tenant(), "Case", false),
        gold);
  }

  long tenant() {
    return base.tenant();
  }

  long ham() {
    return base.ham();
  }

  long rice() {
    return base.rice();
  }

  String rosa() {
    return base.rosaToken();
  }

  String ben() {
    return base.benToken();
  }
}
