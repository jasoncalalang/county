package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.domain.Wire;

/** What the business reads of what moved its stock (ADR 0023), with who made it and of what. */
@ApplicationScoped
public class MovementLists {
  @Inject Branches branches;
  @Inject StockLists levels;
  @Inject StockLots lots;
  @Inject ReceivingLists receiving;
  @Inject Tenants tenants;

  // The order, its reseller, the people and the lot are joined for what they are called now.
  private static final String MOVEMENTS =
      "select m, o.number, u.displayName, b.ownerUserId, t, r.name, x from StockMovement m"
          + " join Business b on b.id = m.tenantId"
          + " join AppUser u on u.id = m.actorUserId"
          + " left join SalesOrder o on o.tenantId = m.tenantId and o.id = m.orderId"
          + " left join Reseller r on r.tenantId = o.tenantId and r.id = o.resellerId"
          + " left join StockLot t on t.tenantId = m.tenantId and t.id = m.lotId"
          + " left join StockTransfer x on x.tenantId = m.tenantId and x.id = m.transferId"
          + " where m.tenantId = :tenant";

  /** Left out otherwise: a reason of a later release, which this one may be rolled back from. */
  private static final List<String> KNOWN =
      Arrays.stream(StockRules.Reason.values()).map(StockRules.Reason::wire).toList();

  /**
   * A page of what changed the stock of a variant, at the branch named or at every open one, newest
   * first, whether it is tracked now or not.
   */
  @Transactional
  public Results.Page<Results.StockMovement, Paging.MovementKey> page(
      String subject,
      long variantId,
      Requests.NamedBranch named,
      Paging.Request<Paging.MovementKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    ProductVariant.productOf(tenant, variantId).orElseThrow(Refusal::notFound);
    var at = branches.list(tenant, named);
    return page(tenant, " and m.variantId = :of" + at.on("m.branchId"), variantId, at, request);
  }

  /** The same of one lot: how it came, and who received of it. A lot with nothing left too. */
  @Transactional
  public Results.Page<Results.StockMovement, Paging.MovementKey> pageOfLot(
      String subject, long lotId, Paging.Request<Paging.MovementKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    lots.placeOf(tenant, lotId).orElseThrow(Refusal::notFound);
    return page(tenant, " and t.id = :of", lotId, OfBranch.EVERY, request);
  }

  /** A page of the movements that meet a condition of the code's own on one id. */
  private Results.Page<Results.StockMovement, Paging.MovementKey> page(
      long tenant,
      String condition,
      long of,
      OfBranch at,
      Paging.Request<Paging.MovementKey> request) {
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
    at.bind(query);
    after.ifPresent(key -> query.setParameter("keyId", key.id()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> movements(tenant, page),
        last -> new Paging.MovementKey(((StockMovement) last[0]).id));
  }

  /** The movements read, those of a receipt with the purchase order they came with. */
  private List<Results.StockMovement> movements(long tenant, List<Object[]> read) {
    var receipts =
        read.stream()
            .map(row -> ((StockMovement) row[0]).purchaseReceiptId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    var sources = receiving.sources(tenant, receipts);
    return read.stream()
        .map(row -> movement(row, sources.get(((StockMovement) row[0]).purchaseReceiptId)))
        .toList();
  }

  /** What a movement by hand of this transaction left of its level, and the movement. */
  Results.StockChange change(StockMovement movement) {
    return new Results.StockChange(
        levels.of(movement),
        movement(
            StockMovement.getEntityManager()
                .createQuery(MOVEMENTS + " and m.id = :movement", Object[].class)
                .setParameter("tenant", movement.tenantId)
                .setParameter("movement", movement.id)
                .getSingleResult(),
            null));
  }

  /** One movement; the source is null for what did not come with a purchase order. */
  private static Results.StockMovement movement(Object[] row, Purchases.Source source) {
    var m = (StockMovement) row[0];
    var lot = (StockLot) row[4];
    var transfer = (StockTransfer) row[6];
    return new Results.StockMovement(
        m.id,
        m.branchId,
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
        source == null ? null : source.orderId(),
        source == null ? null : source.number(),
        source == null ? null : source.supplierName(),
        m.transferId,
        transfer == null ? null : transfer.otherThan(m.branchId),
        (String) row[2],
        m.actorUserId == (Long) row[3] ? Role.OWNER : Role.STAFF);
  }
}
