package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.TypedQuery;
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

  private static final int MAX_EXPIRING = 100;
  private static final int MAX_WITHOUT_LOT = 50;

  private static final String OF_LOTS =
      " from StockLot t"
          + " join StockLevel s on s.tenantId = t.tenantId and s.id = t.levelId"
          + " join ProductVariant v on v.tenantId = s.tenantId and v.id = s.variantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " join Unit u on u.tenantId = p.tenantId and u.id = p.unitId"
          + " where t.tenantId = :tenant";

  private static final String LOTS = "select t, v, p, u.name" + OF_LOTS;

  private static final String EXPIRING = " and t.onHand > 0 and t.expiresOn <= :until";

  private static final String WITHOUT_LOT =
      " from StockLevel s"
          + " join ProductVariant v on v.tenantId = s.tenantId and v.id = s.variantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " where s.tenantId = :tenant and p.stockTracked = true and p.lotsTracked = true"
          + " and s.onHand <> coalesce((select sum(t.onHand) from StockLot t where t.tenantId ="
          + " s.tenantId and t.levelId = s.id and t.onHand > 0), 0)";

  @Inject Clock clock;
  @Inject StockLists levels;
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

  /**
   * The lots with stock that are expired or will be within so many days, the first to expire first,
   * and the variants tracked by lot with goods in no lot, by product then variant.
   */
  @Transactional
  public Results.ExpiringLots expiring(String subject, int days) {
    long tenant = tenants.caller(subject).tenantId();
    var today = Quotes.today(Times.now(clock));
    var until = today.plusDays(days);
    var lots =
        read(LOTS + EXPIRING + " order by t.expiresOn, t.id", Object[].class, tenant)
            .setParameter("until", until)
            .setMaxResults(MAX_EXPIRING)
            .getResultList();
    var withoutLot =
        read("select v.id" + WITHOUT_LOT + " order by p.id, v.id", Long.class, tenant)
            .setMaxResults(MAX_WITHOUT_LOT)
            .getResultList();
    return new Results.ExpiringLots(
        days,
        read("select count(t)" + OF_LOTS + EXPIRING, Long.class, tenant)
            .setParameter("until", until)
            .getSingleResult(),
        lots.stream().map(row -> detail(row, today)).toList(),
        read("select count(v)" + WITHOUT_LOT, Long.class, tenant).getSingleResult(),
        levels.variants(tenant, withoutLot));
  }

  private static <T> TypedQuery<T> read(String query, Class<T> result, long tenant) {
    return StockLot.getEntityManager().createQuery(query, result).setParameter("tenant", tenant);
  }

  private static Results.LotDetail detail(Object[] row, LocalDate today) {
    var stored = (StockLot) row[0];
    var variant = (ProductVariant) row[1];
    var product = (Product) row[2];
    var lot = row(stored, variant.id, today);
    return new Results.LotDetail(
        lot.id(),
        lot.variantId(),
        lot.code(),
        lot.expiresOn(),
        lot.onHand(),
        lot.expired(),
        lot.daysLeft(),
        product.id,
        product.name,
        variant.label,
        (String) row[3],
        stored.createdAt);
  }

  /** A lot of the business, one with nothing left too. */
  @Transactional
  public Results.LotDetail lot(String subject, long lotId) {
    long tenant = tenants.caller(subject).tenantId();
    var today = Quotes.today(Times.now(clock));
    return read(LOTS + " and t.id = :lot", Object[].class, tenant)
        .setParameter("lot", lotId)
        .getResultStream()
        .findFirst()
        .map(row -> detail(row, today))
        .orElseThrow(Refusal::notFound);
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
