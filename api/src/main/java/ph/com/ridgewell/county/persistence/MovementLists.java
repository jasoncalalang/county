package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.Arrays;
import java.util.List;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.domain.Wire;

/** What the business reads of what moved its stock (ADR 0023), with who made it and of what. */
@ApplicationScoped
public class MovementLists {
  @Inject StockLists levels;
  @Inject StockLots lots;
  @Inject Tenants tenants;

  // The order, its reseller, the people and the lot are joined for what they are called now.
  private static final String MOVEMENTS =
      "select m, o.number, u.displayName, b.ownerUserId, t, r.name from StockMovement m"
          + " join Business b on b.id = m.tenantId"
          + " join AppUser u on u.id = m.actorUserId"
          + " left join SalesOrder o on o.tenantId = m.tenantId and o.id = m.orderId"
          + " left join Reseller r on r.tenantId = o.tenantId and r.id = o.resellerId"
          + " left join StockLot t on t.tenantId = m.tenantId and t.id = m.lotId"
          + " where m.tenantId = :tenant";

  /** Left out otherwise: a reason of a later release, which this one may be rolled back from. */
  private static final List<String> KNOWN =
      Arrays.stream(StockRules.Reason.values()).map(StockRules.Reason::wire).toList();

  /** A page of what changed the stock of a variant, newest first, whether it is tracked now or not. */
  @Transactional
  public Results.Page<Results.StockMovement, Paging.MovementKey> page(
      String subject, long variantId, Paging.Request<Paging.MovementKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    ProductVariant.productOf(tenant, variantId).orElseThrow(Refusal::notFound);
    return page(tenant, " and m.variantId = :of", variantId, request);
  }

  /** The same of one lot: how it came, and who received of it. A lot with nothing left too. */
  @Transactional
  public Results.Page<Results.StockMovement, Paging.MovementKey> pageOfLot(
      String subject, long lotId, Paging.Request<Paging.MovementKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    lots.variantOf(tenant, lotId).orElseThrow(Refusal::notFound);
    return page(tenant, " and t.id = :of", lotId, request);
  }

  /** A page of the movements that meet a condition of the code's own on one id. */
  private static Results.Page<Results.StockMovement, Paging.MovementKey> page(
      long tenant, String condition, long of, Paging.Request<Paging.MovementKey> request) {
    var after = request.after();
    var query =
        StockMovement.getEntityManager()
            .createQuery(
                MOVEMENTS
                    + condition
                    + " and m.reason in :known"
                    + (after.isPresent() ? " and m.id < :keyId" : "")
                    + " order by m.id desc",
                Object[].class)
            .setParameter("tenant", tenant)
            .setParameter("of", of)
            .setParameter("known", KNOWN)
            .setMaxResults(request.limit() + 1);
    after.ifPresent(key -> query.setParameter("keyId", key.id()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> page.stream().map(MovementLists::movement).toList(),
        last -> new Paging.MovementKey(((StockMovement) last[0]).id));
  }

  /** What a movement of this transaction left of its variant, and the movement. */
  Results.StockChange change(StockMovement movement) {
    return new Results.StockChange(
        levels.variant(movement.tenantId, movement.variantId),
        movement(
            StockMovement.getEntityManager()
                .createQuery(MOVEMENTS + " and m.id = :movement", Object[].class)
                .setParameter("tenant", movement.tenantId)
                .setParameter("movement", movement.id)
                .getSingleResult()));
  }

  private static Results.StockMovement movement(Object[] row) {
    var m = (StockMovement) row[0];
    var lot = (StockLot) row[4];
    return new Results.StockMovement(
        m.id,
        m.at,
        Wire.parse(StockRules.Reason.class, m.reason),
        m.change,
        m.onHandAfter,
        m.note,
        m.orderId,
        (Long) row[1],
        (String) row[5],
        m.lotId,
        lot == null ? null : lot.code,
        lot == null ? null : lot.expiresOn,
        m.productionRunId,
        (String) row[2],
        m.actorUserId == (Long) row[3] ? Role.OWNER : Role.STAFF);
  }
}
