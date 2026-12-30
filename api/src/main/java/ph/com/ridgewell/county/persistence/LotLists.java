package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;

/** What the business reads of its lots (ADR 0025). The tenant comes from the verified subject. */
@ApplicationScoped
public class LotLists {
  private static final String WITH_STOCK =
      "select t from StockLot t"
          + " join StockLevel s on s.tenantId = t.tenantId and s.id = t.levelId"
          + " where t.tenantId = :tenant and s.variantId = :variant and t.onHand > 0"
          + " order by t.expiresOn asc nulls last, t.id";

  @Inject Clock clock;
  @Inject Tenants tenants;

  /** The lots of a variant that hold stock, the first to expire first and the undated last. */
  @Transactional
  public List<Results.Lot> ofVariant(String subject, long variantId) {
    long tenant = tenants.caller(subject).tenantId();
    ProductVariant.productOf(tenant, variantId).orElseThrow(Refusal::notFound);
    var today = Quotes.today(Times.now(clock));
    return StockLot.getEntityManager()
        .createQuery(WITH_STOCK, StockLot.class)
        .setParameter("tenant", tenant)
        .setParameter("variant", variantId)
        .getResultList()
        .stream()
        .map(lot -> row(lot, variantId, today))
        .toList();
  }

  /** What a lot of a variant says on this day. */
  static Results.Lot row(StockLot lot, long variantId, LocalDate today) {
    return new Results.Lot(
        lot.id,
        variantId,
        lot.code,
        lot.expiresOn,
        lot.onHand,
        LotRules.expired(lot.expiresOn, today),
        LotRules.daysLeft(lot.expiresOn, today));
  }
}
