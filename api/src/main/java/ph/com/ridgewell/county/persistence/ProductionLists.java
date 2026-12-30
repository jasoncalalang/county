package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;

/** What the business reads of what it made (plan PI13), with who made it. */
@ApplicationScoped
public class ProductionLists {
  // The person is joined for what they are called now; the goods keep what they were called.
  private static final String RUNS =
      "select r, u.displayName, b.ownerUserId from ProductionRun r"
          + " join Business b on b.id = r.tenantId"
          + " join AppUser u on u.id = r.actorUserId"
          + " where r.tenantId = :tenant";

  /** A run of the business with what went in. */
  Results.ProductionRecord of(ProductionRun run) {
    Object[] row =
        ProductionRun.getEntityManager()
            .createQuery(RUNS + " and r.id = :run", Object[].class)
            .setParameter("tenant", run.tenantId)
            .setParameter("run", run.id)
            .getSingleResult();
    return new Results.ProductionRecord(
        run.id,
        run.at,
        run.variantId,
        run.productName,
        run.variantLabel,
        run.unitName,
        run.produced,
        (String) row[1],
        run.actorUserId == (Long) row[2] ? Role.OWNER : Role.STAFF,
        run.yield,
        ProductionRunLine.<ProductionRunLine>list(
                "tenantId = ?1 and runId = ?2 order by ingredientVariantId", run.tenantId, run.id)
            .stream()
            .map(ProductionLists::line)
            .toList());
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
