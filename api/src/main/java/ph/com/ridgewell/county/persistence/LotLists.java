package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.domain.TracedLot;

/** What the business reads of its lots (ADR 0025). The tenant comes from the verified subject. */
@ApplicationScoped
public class LotLists {
  private static final String WITH_STOCK =
      "select t, s.branchId from StockLot t"
          + " join StockLevel s on s.tenantId = t.tenantId and s.id = t.levelId"
          + " where t.tenantId = :tenant and s.variantId = :variant and t.onHand > 0";

  private static final String FIRST_EXPIRING =
      " order by t.expiresOn asc nulls last, t.id";

  private static final int MAX_EXPIRING = 100;
  private static final int MAX_WITHOUT_LOT = 50;

  private static final String OF_LOTS =
      " from StockLot t"
          + " join StockLevel s on s.tenantId = t.tenantId and s.id = t.levelId"
          + " join ProductVariant v on v.tenantId = s.tenantId and v.id = s.variantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " join Unit u on u.tenantId = p.tenantId and u.id = p.unitId"
          + " where t.tenantId = :tenant";

  private static final String LOTS = "select t, v, p, u.name, s.branchId" + OF_LOTS;

  private static final String EXPIRING = " and t.onHand > 0 and t.expiresOn <= :until";

  // The database compares the code, as it does for the lots of one level.
  private static final String ALSO_AT =
      "select s.branchId, t.id, t.onHand"
          + OF_LOTS
          + " and s.variantId = :variant and lower(t.code) = lower(:code)"
          + " and t.expiresOn is not distinct from :expiresOn and s.branchId <> :branch"
          + " order by s.branchId";

  private static final String WITHOUT_LOT =
      " from StockLevel s"
          + " join ProductVariant v on v.tenantId = s.tenantId and v.id = s.variantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " where s.tenantId = :tenant and p.stockTracked = true and p.lotsTracked = true"
          + " and s.onHand <> coalesce((select sum(t.onHand) from StockLot t where t.tenantId ="
          + " s.tenantId and t.levelId = s.id and t.onHand > 0), 0)";

  private static final String DELIVERED =
      "select v, p.name, u.name, t, m.change from StockMovement m"
          + " join ProductVariant v on v.tenantId = m.tenantId and v.id = m.variantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " join Unit u on u.tenantId = p.tenantId and u.id = p.unitId"
          + " left join StockLot t on t.tenantId = m.tenantId and t.id = m.lotId"
          + " where m.tenantId = :tenant and m.orderId = :order and m.reason = :reason"
          + " order by m.id";

  @Inject Branches branches;
  @Inject Clock clock;
  @Inject StockLists levels;
  @Inject Tenants tenants;

  /**
   * The lots of a variant that hold stock, at the branch named or at every open one, the first to
   * expire first and the undated last.
   */
  @Transactional
  public List<Results.Lot> ofVariant(
      String subject, long variantId, Requests.NamedBranch named) {
    long tenant = tenants.caller(subject).tenantId();
    var of = branches.list(tenant, named);
    ProductVariant.productOf(tenant, variantId).orElseThrow(Refusal::notFound);
    var today = Quotes.today(Times.now(clock));
    var lots =
        read(WITH_STOCK + of.on("s.branchId") + FIRST_EXPIRING, Object[].class, tenant, of)
            .setParameter("variant", variantId);
    return lots.getResultStream()
        .map(row -> row((StockLot) row[0], variantId, (Long) row[1], today))
        .toList();
  }

  /**
   * The lots with stock that are expired or will be within so many days, the first to expire first,
   * and the levels of variants tracked by lot with goods in no lot, by product, variant and branch:
   * at the branch named or at every open one.
   */
  @Transactional
  public Results.ExpiringLots expiring(String subject, Requests.NamedBranch named, int days) {
    long tenant = tenants.caller(subject).tenantId();
    var of = branches.list(tenant, named);
    String expiring = EXPIRING + of.on("s.branchId");
    String withoutALot = WITHOUT_LOT + of.on("s.branchId");
    var today = Quotes.today(Times.now(clock));
    var until = today.plusDays(days);
    var lots =
        read(LOTS + expiring + " order by t.expiresOn, t.id", Object[].class, tenant, of)
            .setParameter("until", until)
            .setMaxResults(MAX_EXPIRING)
            .getResultList();
    var withoutLot =
        read(
                "select s.id" + withoutALot + " order by p.id, v.id, s.branchId",
                Long.class,
                tenant,
                of)
            .setMaxResults(MAX_WITHOUT_LOT)
            .getResultList();
    return new Results.ExpiringLots(
        days,
        read("select count(t)" + OF_LOTS + expiring, Long.class, tenant, of)
            .setParameter("until", until)
            .getSingleResult(),
        lots.stream().map(row -> detail(row, today)).toList(),
        read("select count(s)" + withoutALot, Long.class, tenant, of).getSingleResult(),
        levels.levels(tenant, withoutLot));
  }

  private static <T> TypedQuery<T> read(String query, Class<T> result, long tenant) {
    return StockLot.getEntityManager().createQuery(query, result).setParameter("tenant", tenant);
  }

  /** The same of a query that says of which branches it is. */
  private static <T> TypedQuery<T> read(String query, Class<T> result, long tenant, OfBranch of) {
    var read = read(query, result, tenant);
    of.bind(read);
    return read;
  }

  private static Results.LotDetail detail(Object[] row, LocalDate today) {
    var stored = (StockLot) row[0];
    var variant = (ProductVariant) row[1];
    var product = (Product) row[2];
    var lot = row(stored, variant.id, (Long) row[4], today);
    return new Results.LotDetail(
        lot.id(),
        lot.variantId(),
        lot.branchId(),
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

  /** A lot of the business, one with nothing left too, and where else its goods are or were. */
  @Transactional
  public TracedLot lot(String subject, long lotId) {
    long tenant = tenants.caller(subject).tenantId();
    var today = Quotes.today(Times.now(clock));
    var lot =
        read(LOTS + " and t.id = :lot", Object[].class, tenant)
            .setParameter("lot", lotId)
            .getResultStream()
            .findFirst()
            .map(row -> detail(row, today))
            .orElseThrow(Refusal::notFound);
    return new TracedLot(lot, alsoAt(tenant, lot));
  }

  private static List<TracedLot.AlsoAt> alsoAt(long tenant, Results.LotDetail lot) {
    return read(ALSO_AT, TracedLot.AlsoAt.class, tenant)
        .setParameter("variant", lot.variantId())
        .setParameter("code", lot.code())
        .setParameter("expiresOn", lot.expiresOn())
        .setParameter("branch", lot.branchId())
        .getResultList();
  }

  /** What an order was delivered from: each lot, and what was in none, as they were taken. */
  @Transactional
  public List<Results.OrderLot> ofOrder(String subject, long orderId) {
    long tenant = tenants.caller(subject).tenantId();
    SalesOrder.inTenant(tenant, orderId, null, LockModeType.NONE).orElseThrow(Refusal::notFound);
    return read(DELIVERED, Object[].class, tenant)
        .setParameter("order", orderId)
        .setParameter("reason", StockRules.Reason.DELIVERED.wire())
        .getResultStream()
        .map(LotLists::delivered)
        .toList();
  }

  private static Results.OrderLot delivered(Object[] row) {
    var variant = (ProductVariant) row[0];
    var lot = (StockLot) row[3];
    return new Results.OrderLot(
        variant.id,
        (String) row[1],
        variant.label,
        (String) row[2],
        lot == null ? null : lot.id,
        lot == null ? null : lot.code,
        lot == null ? null : lot.expiresOn,
        ((BigDecimal) row[4]).negate());
  }

  /** What a lot of a variant at a branch says on this day. */
  static Results.Lot row(StockLot lot, long variantId, long branchId, LocalDate today) {
    return new Results.Lot(
        lot.id,
        variantId,
        branchId,
        lot.code,
        lot.expiresOn,
        lot.onHand,
        LotRules.expired(lot.expiresOn, today),
        LotRules.daysLeft(lot.expiresOn, today));
  }
}
