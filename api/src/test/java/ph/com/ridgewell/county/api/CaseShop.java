package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * A business that sells ham by the pack at 120.00 and by the Case of 24 at 2,400.00, and rice by
 * the kg alone. Rosa buys at the prices of the tier Gold, which starts with none; Ben is on no tier.
 */
record CaseShop(DiscrepancyFixtures.Shop base, long pack, long crate, long kg, long gold) {

  static CaseShop make(Connection c, String subject) throws SQLException {
    var base = DiscrepancyFixtures.shop(c, subject);
    for (long other : new long[] {base.saffron(), base.truffle()})
      TestSql.execute(c, "UPDATE product SET active = false WHERE id = ?", other);
    long gold = SellingUnitFixtures.tier(c, base.tenant(), "Gold");
    putOnTier(c, base.rosa(), gold);
    long unit = UnitFixtures.unit(c, base.tenant(), "Case", false);
    return new CaseShop(
        base,
        SellingUnitFixtures.base(c, base.ham()),
        SellingUnitFixtures.bigger(c, base.ham(), unit, 24, "2400"),
        SellingUnitFixtures.base(c, base.rice()),
        gold);
  }

  static void putOnTier(Connection c, long reseller, long tier) throws SQLException {
    TestSql.execute(c, "UPDATE reseller SET price_tier_id = ? WHERE id = ?", tier, reseller);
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
