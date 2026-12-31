package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import ph.com.ridgewell.county.domain.Role;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.domain.StockTransfers;

/** What went from one branch to another (ADR 0024, Decision 6), with who moved it. */
@ApplicationScoped
public class TransferLists {
  private static final String TRANSFERS =
      "select r, u.displayName, b.ownerUserId from StockTransfer r"
          + " join Business b on b.id = r.tenantId"
          + " join AppUser u on u.id = r.actorUserId"
          + " where r.tenantId = :tenant";

  // What went is what left: the other movement of a line says the same of the other branch.
  private static final String LINES =
      "select m.variantId, p.name, v.label, n.name, m.change, m.lotId, t.code, t.expiresOn"
          + " from StockMovement m"
          + " join ProductVariant v on v.tenantId = m.tenantId and v.id = m.variantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " join Unit n on n.tenantId = p.tenantId and n.id = p.unitId"
          + " left join StockLot t on t.tenantId = m.tenantId and t.id = m.lotId"
          + " where m.tenantId = :tenant and m.transferId in (:transfer) and m.reason = :reason"
          + " order by m.id";

  /** A transfer this transaction made or found. */
  StockTransfers.Transfer of(StockTransfer transfer) {
    Object[] row =
        StockTransfer.getEntityManager()
            .createQuery(TRANSFERS + " and r.id = :transfer", Object[].class)
            .setParameter("tenant", transfer.tenantId)
            .setParameter("transfer", transfer.id)
            .getSingleResult();
    return new StockTransfers.Transfer(
        transfer.id,
        transfer.fromBranchId,
        transfer.toBranchId,
        transfer.at,
        transfer.note,
        (String) row[1],
        transfer.actorUserId == (Long) row[2] ? Role.OWNER : Role.STAFF,
        lines(transfer));
  }

  private static List<StockTransfers.MovedLine> lines(StockTransfer transfer) {
    return StockMovement.getEntityManager()
        .createQuery(LINES, Object[].class)
        .setParameter("tenant", transfer.tenantId)
        .setParameter("transfer", transfer.id)
        .setParameter("reason", StockRules.Reason.TRANSFER_OUT.wire())
        .getResultStream()
        .map(
            row ->
                new StockTransfers.MovedLine(
                    (Long) row[0],
                    (String) row[1],
                    (String) row[2],
                    (String) row[3],
                    ((BigDecimal) row[4]).negate(),
                    (Long) row[5],
                    row[6] == null ? "" : (String) row[6],
                    (LocalDate) row[7]))
        .toList();
  }
}
