package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;
import static ph.com.ridgewell.county.domain.OrderRules.Actor.OWNER;
import static ph.com.ridgewell.county.domain.OrderRules.Actor.RESELLER;
import static ph.com.ridgewell.county.domain.DiscrepancyRules.Status.APPROVED;
import static ph.com.ridgewell.county.domain.DiscrepancyRules.Status.DECLINED;
import static ph.com.ridgewell.county.domain.OrderRules.Status.DELIVERED;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ph.com.ridgewell.county.domain.DiscrepancyRules;
import ph.com.ridgewell.county.domain.DiscrepancyRules.Status;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.OrderRules.Actor;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.UnitRules;

/**
 * Short-delivery reports (ADR 0012). A report is a separate record against a delivered order: it
 * copies what the order line says and never changes the order.
 *
 * <p>Locks follow ADR 0013. A reseller's action locks the reseller, then the order; an owner's
 * locks the order. Every write happens under the order's write lock, so the report is never
 * locked on its own and is not a lock target (ADR 0015); the idempotency key is checked under it.
 * Products are not locked: lines copy from the order's own lines.
 */
@ApplicationScoped
public class Discrepancies {
  @Inject Clock clock;
  @Inject ResellerLinks links;
  @Inject Tenants tenants;
  @Inject Orders orders;
  @Inject SellingUnits sellingUnits;

  public record Filing(boolean replay, Results.Discrepancy report) {}

  /** Who acts: the business's side, with the user behind the credential, or a reseller. */
  private record Side(Actor actor, Long userId) {
    static Side business(long userId) {
      return new Side(OWNER, userId);
    }

    static Side reseller() {
      return new Side(RESELLER, null);
    }
  }

  /** The business's order, write-locked, for the caller. */
  private SalesOrder membersOrder(Caller caller, long orderId) {
    return orders.order(caller.tenantId(), orderId, null, PESSIMISTIC_WRITE);
  }

  /** The link's reseller, write-locked, then the reseller's order, write-locked (ADR 0013). */
  private SalesOrder resellersOrder(String token, long orderId) {
    var reseller = links.resolve(token, PESSIMISTIC_WRITE);
    return orders.order(reseller.tenantId, orderId, reseller.id, PESSIMISTIC_WRITE);
  }

  @Transactional
  public Filing fileByOwner(
      String subject,
      long orderId,
      List<Requests.ReceivedLine> received,
      String note,
      UUID idempotencyKey) {
    var caller = tenants.caller(subject);
    var order = membersOrder(caller, orderId);
    return file(order, received, note, idempotencyKey, Side.business(caller.userId()));
  }

  @Transactional
  public Filing fileByReseller(
      String token,
      long orderId,
      List<Requests.ReceivedLine> received,
      String note,
      UUID idempotencyKey) {
    var order = resellersOrder(token, orderId);
    return file(order, received, note, idempotencyKey, Side.reseller());
  }

  @Transactional
  public Results.Discrepancy forOwner(String subject, long orderId) {
    var order = orders.order(tenants.of(subject).id, orderId, null, NONE);
    return existing(order);
  }

  @Transactional
  public Results.Discrepancy forReseller(String token, long orderId) {
    var reseller = links.resolve(token, NONE);
    var order = orders.order(reseller.tenantId, orderId, reseller.id, NONE);
    return existing(order);
  }

  @Transactional
  public Results.Discrepancy approveByOwner(String subject, long orderId, String note) {
    var caller = tenants.caller(subject);
    var order = membersOrder(caller, orderId);
    return resolve(order, note, Side.business(caller.userId()), APPROVED);
  }

  @Transactional
  public Results.Discrepancy declineByOwner(String subject, long orderId, String note) {
    var caller = tenants.caller(subject);
    var order = membersOrder(caller, orderId);
    return resolve(order, note, Side.business(caller.userId()), DECLINED);
  }

  @Transactional
  public Results.Discrepancy approveByReseller(String token, long orderId, String note) {
    var order = resellersOrder(token, orderId);
    return resolve(order, note, Side.reseller(), APPROVED);
  }

  @Transactional
  public Results.Discrepancy declineByReseller(String token, long orderId, String note) {
    var order = resellersOrder(token, orderId);
    return resolve(order, note, Side.reseller(), DECLINED);
  }

  private static final String SUMMARIES =
      "select r, o from DiscrepancyReport r join SalesOrder o"
          + " on o.tenantId = r.tenantId and o.id = r.orderId where r.tenantId = ?1";
  private static final String NEWEST_FIRST = " order by r.filedAt desc, r.id desc";

  /** The owner's reports, newest first. */
  @Transactional
  public List<Results.DiscrepancySummary> list(String subject) {
    long tenant = tenants.of(subject).id;
    var found =
        DiscrepancyReport.getEntityManager()
            .createQuery(SUMMARIES + NEWEST_FIRST, Object[].class)
            .setParameter(1, tenant);
    return summaries(tenant, found.getResultList());
  }

  /** The owner's reports in one status, newest first. */
  @Transactional
  public List<Results.DiscrepancySummary> listByStatus(String subject, Status status) {
    long tenant = tenants.of(subject).id;
    var found =
        DiscrepancyReport.getEntityManager()
            .createQuery(SUMMARIES + " and r.status = ?2" + NEWEST_FIRST, Object[].class)
            .setParameter(1, tenant)
            .setParameter(2, status.wire());
    return summaries(tenant, found.getResultList());
  }

  private List<Results.DiscrepancySummary> summaries(long tenant, List<Object[]> rows) {
    Map<Long, String> names =
        orders.resellerNames(
            tenant, rows.stream().map(row -> ((SalesOrder) row[1]).resellerId).toList());
    return rows.stream()
        .map(
            row -> {
              var r = (DiscrepancyReport) row[0];
              var o = (SalesOrder) row[1];
              return new Results.DiscrepancySummary(
                  r.id,
                  r.orderId,
                  o.number,
                  o.resellerId,
                  names.get(o.resellerId),
                  r.filer(),
                  r.currentStatus(),
                  r.shortfallTotal,
                  r.filedAt);
            })
        .toList();
  }

  /** Resolves the report of a locked order, if the rule lets this party do it. */
  private Results.Discrepancy resolve(
      SalesOrder order, String note, Side resolver, Status target) {
    var report =
        DiscrepancyReport.forOrder(order.tenantId, order.id)
            .orElseThrow(Refusal::notFound);
    try {
      DiscrepancyRules.resolve(report.currentStatus(), report.filer(), resolver.actor(), target);
    } catch (IllegalArgumentException e) {
      throw Refusal.conflict(e.getMessage());
    }
    report.status = target.wire();
    report.resolvedBy = resolver.actor().wire();
    report.resolvedByUserId = resolver.userId();
    report.resolvedAt = Times.now(clock);
    report.resolutionNote = note == null ? "" : note;
    DiscrepancyReport.flush();
    return view(report, order.number, lines(report));
  }

  private Results.Discrepancy existing(SalesOrder order) {
    var report =
        DiscrepancyReport.forOrder(order.tenantId, order.id)
            .orElseThrow(Refusal::notFound);
    return view(report, order.number, lines(report));
  }

  /** Files a report on a locked order, or replays the one this filer already filed with the key. */
  private Filing file(
      SalesOrder order,
      List<Requests.ReceivedLine> received,
      String note,
      UUID idempotencyKey,
      Side filer) {
    var keyed = DiscrepancyReport.byKey(order.tenantId, idempotencyKey);
    if (keyed.isPresent()) {
      var known = keyed.get();
      // A key spent on another order or by the other party must not reveal that report.
      if (known.orderId != order.id || !known.filedBy.equals(filer.actor().wire()))
        throw Refusal.conflict("Idempotency key already used");
      return new Filing(true, view(known, order.number, lines(known)));
    }
    var status = order.currentStatus();
    if (status != DELIVERED) throw Refusal.conflict("Order is now " + status.wire());
    if (DiscrepancyReport.forOrder(order.tenantId, order.id).isPresent())
      throw Refusal.conflict("This order already has a report");

    var captured = capture(order, received);
    var report = new DiscrepancyReport();
    report.tenantId = order.tenantId;
    report.orderId = order.id;
    report.filedBy = filer.actor().wire();
    report.filedByUserId = filer.userId();
    report.filedAt = Times.now(clock);
    report.note = note == null ? "" : note;
    report.shortfallTotal = total(captured);
    report.idempotencyKey = idempotencyKey;
    report.persist();
    for (var line : captured) {
      line.reportId = report.id;
      line.persist();
    }
    DiscrepancyReport.flush();
    return new Filing(false, view(report, order.number, captured));
  }

  /** The submitted lines as stored lines, copied from the order's lines. A field error names the line. */
  private List<DiscrepancyLine> capture(
      SalesOrder order, List<Requests.ReceivedLine> submitted) {
    List<OrderLine> ordered =
        OrderLine.list(
            "tenantId = ?1 and orderId = ?2", Sort.by("id"), order.tenantId, order.id);
    var codes =
        sellingUnits.codes(order.tenantId, ordered.stream().map(l -> l.sellingUnitId).toList());
    Set<Long> seen = new HashSet<>();
    List<DiscrepancyLine> captured = new ArrayList<>();
    for (int i = 0; i < submitted.size(); i++) {
      String field = "lines[" + i + "].";
      var line = submitted.get(i);
      var from =
          ordered.stream()
              .filter(l -> names(line.item(), l))
              .findFirst()
              .orElseThrow(
                  () ->
                      Refusal.field(
                          field + line.item().field(), "This item is not on the order"));
      if (!seen.add(from.sellingUnitId))
        throw Refusal.field(field + "sellingUnitId", "This item is already on another line");
      if (!UnitRules.allows(from.fractional, line.receivedQuantity()))
        throw Refusal.field(
            field + "receivedQuantity",
            from.productName + " is sold by the " + from.unitName + ", so enter a whole number");
      try {
        captured.add(
            LineCapture.received(
                from,
                codes.get(from.sellingUnitId),
                line.receivedQuantity(),
                DiscrepancyRules.shortfall(from.quantity, line.receivedQuantity(), from.price)));
      } catch (IllegalArgumentException e) {
        throw Refusal.field(field + "receivedQuantity", e.getMessage());
      }
    }
    return captured;
  }

  /** Whether this is the line of the order that is meant. */
  private static boolean names(Requests.LineItem item, OrderLine line) {
    return switch (item) {
      case Requests.LineItem.OfSellingUnit sellingUnit -> line.sellingUnitId == sellingUnit.id();
      case Requests.LineItem.BaseOf base ->
          line.productId == base.productId() && line.contains == 1;
    };
  }

  private static BigDecimal total(List<DiscrepancyLine> lines) {
    try {
      return DiscrepancyRules.total(lines.stream().map(l -> l.shortfallTotal).toList());
    } catch (IllegalArgumentException e) {
      throw Refusal.field("lines", e.getMessage());
    }
  }

  private static List<DiscrepancyLine> lines(DiscrepancyReport report) {
    return DiscrepancyLine.list(
        "tenantId = ?1 and reportId = ?2", Sort.by("id"), report.tenantId, report.id);
  }

  private static Results.Discrepancy view(
      DiscrepancyReport r, long orderNumber, List<DiscrepancyLine> lines) {
    return new Results.Discrepancy(
        r.id,
        r.orderId,
        orderNumber,
        r.filer(),
        r.filedAt,
        r.currentStatus(),
        r.note,
        r.resolutionNote,
        r.resolver(),
        r.resolvedAt,
        r.shortfallTotal,
        lines.stream()
            .map(
                l ->
                    new Results.DiscrepancyLine(
                        l.sellingUnitId,
                        l.productId,
                        l.productName,
                        l.unitName,
                        l.fractional,
                        l.orderedQuantity,
                        l.receivedQuantity,
                        l.price,
                        l.shortfallTotal))
            .toList());
  }
}
