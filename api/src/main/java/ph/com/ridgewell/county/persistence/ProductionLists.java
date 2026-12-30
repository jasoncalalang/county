package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;

/** What the business reads of what it made (plan PI13), with who made it. */
@ApplicationScoped
public class ProductionLists {
  @Inject Tenants tenants;

  // The person is joined for what they are called now; the goods keep what they were called.
  private static final String RUNS =
      "select r, u.displayName, b.ownerUserId from ProductionRun r"
          + " join Business b on b.id = r.tenantId"
          + " join AppUser u on u.id = r.actorUserId"
          + " where r.tenantId = :tenant";

  /** A page of what was made, newest first. */
  @Transactional
  public Results.Page<Results.ProductionRecordRow, Paging.RunKey> page(
      String subject, Paging.Request<Paging.RunKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    var after = request.after();
    var query =
        ProductionRun.getEntityManager()
            .createQuery(
                RUNS + (after.isPresent() ? " and r.id < :keyId" : "") + " order by r.id desc",
                Object[].class)
            .setParameter("tenant", tenant)
            .setMaxResults(request.limit() + 1);
    after.ifPresent(key -> query.setParameter("keyId", key.id()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> page.stream().map(ProductionLists::row).toList(),
        last -> new Paging.RunKey(((ProductionRun) last[0]).id));
  }

  /** A run of the caller's business with what went in. */
  @Transactional
  public Results.ProductionRecord one(String subject, long id) {
    return record(tenants.caller(subject).tenantId(), id);
  }

  /** The same of a run this transaction made or found. */
  Results.ProductionRecord of(ProductionRun run) {
    return record(run.tenantId, run.id);
  }

  private static Results.ProductionRecord record(long tenant, long id) {
    Object[] row =
        ProductionRun.getEntityManager()
            .createQuery(RUNS + " and r.id = :run", Object[].class)
            .setParameter("tenant", tenant)
            .setParameter("run", id)
            .getResultStream()
            .findFirst()
            .orElseThrow(Refusal::notFound);
    var run = row(row);
    return new Results.ProductionRecord(
        run.id(),
        run.at(),
        run.variantId(),
        run.productName(),
        run.variantLabel(),
        run.unitName(),
        run.produced(),
        run.actorName(),
        run.actorRole(),
        ((ProductionRun) row[0]).yield,
        ProductionRunLine.<ProductionRunLine>list(
                "tenantId = ?1 and runId = ?2 order by ingredientVariantId", tenant, id)
            .stream()
            .map(ProductionLists::line)
            .toList());
  }

  private static Results.ProductionRecordRow row(Object[] row) {
    var run = (ProductionRun) row[0];
    return new Results.ProductionRecordRow(
        run.id,
        run.at,
        run.variantId,
        run.productName,
        run.variantLabel,
        run.unitName,
        run.produced,
        (String) row[1],
        run.actorUserId == (Long) row[2] ? Role.OWNER : Role.STAFF);
  }

  private static Results.ProductionRecordLine line(ProductionRunLine l) {
    return new Results.ProductionRecordLine(
        l.ingredientVariantId,
        l.productName,
        l.variantLabel,
        l.unitName,
        l.planned,
        l.used);
  }
}
