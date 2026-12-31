package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;
import ph.com.ridgewell.county.domain.Wire;

/**
 * The owner's audit log: a page of entries, newest first, with the names they refer to as they are
 * now. Only the actions and fields this release knows are read, so an entry a later release wrote
 * is left out rather than failing the page. The tenant comes from the verified subject.
 */
@ApplicationScoped
public class AuditLists {
  @Inject Tenants tenants;

  // Every name is joined inside the entry's tenant; a record gone leaves its name null. The variant
  // is the entry's own, or that of the selling unit it is about.
  private static final String ENTRIES =
      "select e, actor.displayName, p.name, t.name, r.name, q.number, staff.displayName,"
          + " u.name, su.name, v.label, sup.name, po.number"
          + " from AuditEntry e"
          + " left join AppUser actor on actor.id = e.actorUserId"
          + " left join Product p on p.tenantId = e.tenantId and p.id = e.productId"
          + " left join PriceTier t on t.tenantId = e.tenantId and t.id = e.priceTierId"
          + " left join Reseller r on r.tenantId = e.tenantId and r.id = e.resellerId"
          + " left join Quote q on q.tenantId = e.tenantId and q.id = e.quoteId"
          + " left join AppUser staff on staff.id = e.staffUserId"
          + " left join Unit u on u.tenantId = e.tenantId and u.id = e.unitId"
          + " left join SellingUnit s on s.tenantId = e.tenantId and s.id = e.sellingUnitId"
          + " left join Unit su on su.tenantId = s.tenantId and su.id = s.unitId"
          + " left join ProductVariant v on v.tenantId = e.tenantId"
          + " and v.id = coalesce(e.variantId, s.variantId)"
          + " left join Supplier sup on sup.tenantId = e.tenantId and sup.id = e.supplierId"
          + " left join PurchaseOrder po on po.tenantId = e.tenantId and po.id = e.purchaseOrderId"
          + " where e.tenantId = :tenant and e.action in :actions";
  private static final String AFTER = " and e.id < :keyId";
  private static final String ORDER = " order by e.id desc";

  private static final String CHANGES =
      "select c from AuditChange c where c.tenantId = :tenant and c.entryId in :entries"
          + " and c.field in :fields order by c.id";

  /** A page of the business's entries of one area, or of all when there is none, newest first. */
  @Transactional
  public Results.Page<Results.AuditEntry, Paging.AuditKey> page(
      String subject, Optional<Audit.Area> area, Paging.Request<Paging.AuditKey> request) {
    Business business = tenants.of(subject);
    var after = request.after();
    var actions =
        Arrays.stream(Audit.Action.values())
            .filter(action -> area.map(wanted -> action.area() == wanted).orElse(true))
            .toArray(Audit.Action[]::new);
    var query =
        AuditEntry.getEntityManager()
            .createQuery(ENTRIES + (after.isPresent() ? AFTER : "") + ORDER, Object[].class)
            .setParameter("tenant", business.id)
            .setParameter("actions", wires(actions))
            .setMaxResults(request.limit() + 1);
    after.ifPresent(key -> query.setParameter("keyId", key.id()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> entries(business, page),
        last -> new Paging.AuditKey(((AuditEntry) last[0]).id));
  }

  private static List<Results.AuditEntry> entries(Business business, List<Object[]> rows) {
    var changes = changes(business.id, rows.stream().map(row -> ((AuditEntry) row[0]).id).toList());
    return rows.stream()
        .map(
            row -> {
              var e = (AuditEntry) row[0];
              return new Results.AuditEntry(
                  e.id,
                  e.at,
                  Wire.parse(Audit.Action.class, e.action),
                  (String) row[1],
                  e.actorUserId == business.ownerUserId ? Role.OWNER : Role.STAFF,
                  (String) row[2],
                  (String) row[3],
                  (String) row[4],
                  (Long) row[5],
                  (String) row[6],
                  e.invitationId,
                  (String) row[7],
                  (String) row[8],
                  (String) row[9],
                  (String) row[10],
                  (Long) row[11],
                  e.branchId,
                  changes.getOrDefault(e.id, List.of()));
            })
        .toList();
  }

  /** The known changes of these entries, by entry, in the order they were written. */
  private static Map<Long, List<Results.AuditChange>> changes(long tenant, List<Long> entries) {
    Map<Long, List<Results.AuditChange>> byEntry = new HashMap<>();
    if (entries.isEmpty()) return byEntry;
    var rows =
        AuditChange.getEntityManager()
            .createQuery(CHANGES, AuditChange.class)
            .setParameter("tenant", tenant)
            .setParameter("entries", entries)
            .setParameter("fields", wires(Audit.Field.values()))
            .getResultList();
    for (var c : rows)
      byEntry
          .computeIfAbsent(c.entryId, id -> new ArrayList<>())
          .add(
              new Results.AuditChange(
                  Wire.parse(Audit.Field.class, c.field), c.fromValue, c.toValue));
    return byEntry;
  }

  private static List<String> wires(Wire[] values) {
    return Arrays.stream(values).map(Wire::wire).toList();
  }
}
