package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Results;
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
      "select m.transferId, m.variantId, p.name, v.label, n.name, m.change, m.lotId, t.code,"
          + " t.expiresOn from StockMovement m"
          + " join ProductVariant v on v.tenantId = m.tenantId and v.id = m.variantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " join Unit n on n.tenantId = p.tenantId and n.id = p.unitId"
          + " left join StockLot t on t.tenantId = m.tenantId and t.id = m.lotId"
          + " where m.tenantId = :tenant and m.transferId in :transfers and m.reason = :reason"
          + " order by m.id";

  @Inject Tenants tenants;

  /** A page of what went from one branch of the business to another, newest first. */
  @Transactional
  public Results.Page<StockTransfers.Transfer, Paging.TransferKey> page(
      String subject, Paging.Request<Paging.TransferKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    var after = request.after();
    var query =
        query(
                tenant,
                (after.isPresent() ? " and r.id < :keyId" : "") + " order by r.id desc")
            .setMaxResults(request.limit() + 1);
    after.ifPresent(key -> query.setParameter("keyId", key.id()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> transfers(tenant, page),
        last -> new Paging.TransferKey(((StockTransfer) last[0]).id));
  }

  /** A transfer this transaction made or found. */
  StockTransfers.Transfer of(StockTransfer transfer) {
    var read =
        query(transfer.tenantId, " and r.id = :transfer")
            .setParameter("transfer", transfer.id)
            .getResultList();
    return transfers(transfer.tenantId, read).getFirst();
  }

  /** The transfers of the business that meet a condition of the code's own. */
  private static TypedQuery<Object[]> query(long tenant, String condition) {
    return StockTransfer.getEntityManager()
        .createQuery(TRANSFERS + condition, Object[].class)
        .setParameter("tenant", tenant);
  }

  private static List<StockTransfers.Transfer> transfers(long tenant, List<Object[]> read) {
    var lines = lines(tenant, read.stream().map(row -> ((StockTransfer) row[0]).id).toList());
    return read.stream().map(row -> transfer(row, lines)).toList();
  }

  private static StockTransfers.Transfer transfer(
      Object[] row, Map<Long, List<StockTransfers.MovedLine>> lines) {
    var transfer = (StockTransfer) row[0];
    return new StockTransfers.Transfer(
        transfer.id,
        transfer.fromBranchId,
        transfer.toBranchId,
        transfer.at,
        transfer.note,
        (String) row[1],
        transfer.actorUserId == (Long) row[2] ? Role.OWNER : Role.STAFF,
        lines.get(transfer.id));
  }

  /** The lines of these transfers in the order they were written, by transfer: each has one. */
  private static Map<Long, List<StockTransfers.MovedLine>> lines(
      long tenant, List<Long> transfers) {
    return StockMovement.getEntityManager()
        .createQuery(LINES, Object[].class)
        .setParameter("tenant", tenant)
        .setParameter("transfers", transfers)
        .setParameter("reason", StockRules.Reason.TRANSFER_OUT.wire())
        .getResultStream()
        .collect(
            Collectors.groupingBy(
                row -> (Long) row[0],
                Collectors.mapping(TransferLists::line, Collectors.toList())));
  }

  private static StockTransfers.MovedLine line(Object[] row) {
    return new StockTransfers.MovedLine(
        (Long) row[1],
        (String) row[2],
        (String) row[3],
        (String) row[4],
        ((BigDecimal) row[5]).negate(),
        (Long) row[6],
        row[7] == null ? "" : (String) row[7],
        (LocalDate) row[8]);
  }
}
