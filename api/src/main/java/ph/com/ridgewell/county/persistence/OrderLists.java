package ph.com.ridgewell.county.persistence;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Wire;

/**
 * The owner's order list: a page of order summaries in the order the dashboard shows them, with
 * the reseller's name and the lines of each order. The tenant comes from the verified subject.
 */
@ApplicationScoped
public class OrderLists {
  @Inject Orders orders;
  @Inject Tenants tenants;

  // The rank of a status is its place in OrderRules.Status; the status texts are bound, never
  // written into the query.
  private static final String RANK = rank();
  private static final String ORDERS = "select o from SalesOrder o where o.tenantId = :tenant";
  private static final String ON_DATE = " and o.deliveryDate = :date";
  private static final String WITH_STATUS = " and o.status = :status";
  private static final String AFTER =
      " and (" + RANK + " > :keyRank or " + RANK + " = :keyRank and o.number < :keyNumber)";
  private static final String ORDER = " order by " + RANK + ", o.number desc";

  private static String rank() {
    var rank = new StringBuilder("case o.status");
    for (var status : OrderRules.Status.values())
      rank.append(" when :rank").append(status.ordinal()).append(" then ").append(status.ordinal());
    return rank.append(" end").toString();
  }

  /**
   * Placed orders first, then confirmed, delivered and cancelled, the highest number first within
   * a status: a page of those of one delivery date and one status, if given.
   */
  @Transactional
  public Results.Page<Results.OrderSummary, Paging.OrderKey> page(
      String subject, String date, String status, Paging.Request<Paging.OrderKey> request) {
    long tenant = tenants.of(subject).id;
    var after = request.after();
    var query =
        SalesOrder.getEntityManager()
            .createQuery(
                ORDERS
                    + (date != null ? ON_DATE : "")
                    + (status != null ? WITH_STATUS : "")
                    + (after.isPresent() ? AFTER : "")
                    + ORDER,
                SalesOrder.class)
            .setParameter("tenant", tenant)
            .setMaxResults(request.limit() + 1);
    for (var each : OrderRules.Status.values())
      query.setParameter("rank" + each.ordinal(), each.wire());
    if (date != null) query.setParameter("date", Orders.date(date));
    if (status != null) query.setParameter("status", statusValue(status).wire());
    after.ifPresent(
        key ->
            query
                .setParameter("keyRank", key.status().ordinal())
                .setParameter("keyNumber", key.number()));
    List<SalesOrder> rows = query.getResultList();
    // The extra row says only that there is a next page; it is not returned.
    boolean more = rows.size() > request.limit();
    List<SalesOrder> page = more ? rows.subList(0, request.limit()) : rows;
    SalesOrder last = page.isEmpty() ? null : page.getLast();
    return new Results.Page<>(
        summaries(tenant, page), more ? new Paging.OrderKey(last.currentStatus(), last.number) : null);
  }

  private List<Results.OrderSummary> summaries(long tenant, List<SalesOrder> found) {
    if (found.isEmpty()) return List.of();
    List<Long> ids = found.stream().map(o -> o.id).toList();
    Map<Long, List<Results.OrderItem>> items = new HashMap<>();
    for (OrderLine l :
        OrderLine.<OrderLine>list(
            "tenantId = ?1 and orderId in ?2", Sort.by("orderId").and("id"), tenant, ids))
      items
          .computeIfAbsent(l.orderId, k -> new ArrayList<>())
          .add(new Results.OrderItem(l.productName, l.unit, l.quantity));
    Map<Long, String> names =
        orders.resellerNames(tenant, found.stream().map(o -> o.resellerId).toList());
    return found.stream()
        .map(
            o ->
                new Results.OrderSummary(
                    o.id,
                    o.number,
                    o.resellerId,
                    names.get(o.resellerId),
                    o.placedAt,
                    o.deliveryDate,
                    o.currentStatus(),
                    o.total,
                    o.paid,
                    o.note,
                    items.getOrDefault(o.id, List.of())))
        .toList();
  }

  private static OrderRules.Status statusValue(String value) {
    return Wire.exact(OrderRules.Status.class, value)
        .orElseThrow(
            () -> Refusal.field("status", "Use placed, confirmed, delivered or cancelled"));
  }
}
