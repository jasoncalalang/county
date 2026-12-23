package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.util.List;

/** Stub: the next commit gives these their meaning. */
public final class AuditChanges {
  private AuditChanges() {}

  public static List<Audit.Change> created(Results.Product product) {
    throw new UnsupportedOperationException();
  }

  public static List<Audit.Change> product(Results.Product before, Results.Product after) {
    throw new UnsupportedOperationException();
  }

  public static List<Audit.Change> created(Results.PriceTier tier) {
    throw new UnsupportedOperationException();
  }

  public static List<Audit.Change> priceTier(Results.PriceTier before, Results.PriceTier after) {
    throw new UnsupportedOperationException();
  }

  public static List<Audit.Change> tierPrice(BigDecimal before, BigDecimal after) {
    throw new UnsupportedOperationException();
  }

  public static List<Audit.Change> resellerTier(String before, String after) {
    throw new UnsupportedOperationException();
  }

  public static List<Audit.Change> reseller(Results.Reseller before, Results.Reseller after) {
    throw new UnsupportedOperationException();
  }

  public static List<Audit.Change> settings(Results.Business before, Results.Business after) {
    throw new UnsupportedOperationException();
  }

  public static List<Audit.Change> orderWindow(Results.Business before, Results.Business after) {
    throw new UnsupportedOperationException();
  }
}
