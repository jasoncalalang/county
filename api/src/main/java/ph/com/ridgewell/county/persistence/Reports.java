package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Period;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.ReportRows;
import ph.com.ridgewell.county.domain.Wire;

/**
 * The rows of the owner's downloaded files, for a period of delivery dates (plan PI8). Each file is
 * one parameterised query inside the caller's tenant, which comes from the verified subject. It
 * reads only and takes no lock.
 */
@ApplicationScoped
public class Reports {
  @Inject Tenants tenants;

  private static final String ORDER_LINES =
      "select o.number, o.placedAt, o.deliveryDate, o.status, o.paid, r.name, r.mobile,"
          + " l.productName, l.unit, l.quantity, l.price, l.total, o.note"
          + " from OrderLine l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + " join Reseller r on r.tenantId = o.tenantId and r.id = o.resellerId"
          + " where o.tenantId = :tenant and o.deliveryDate between :from and :to"
          + " order by o.deliveryDate, o.number, l.id";

  private static final String SALES_BY_RESELLER =
      "select r.name, r.mobile, count(o.id), sum(o.total),"
          + " sum(case when o.paid = true then o.total else 0 end)"
          + " from SalesOrder o"
          + " join Reseller r on r.tenantId = o.tenantId and r.id = o.resellerId"
          + " where o.tenantId = :tenant and o.deliveryDate between :from and :to"
          + " and o.status = :status"
          + " group by r.id, r.name, r.mobile order by lower(r.name), r.id";

  private static final String SALES_BY_PRODUCT =
      "select p.name, p.unit, sum(l.quantity), sum(l.total)"
          + " from OrderLine l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + " join Product p on p.tenantId = l.tenantId and p.id = l.productId"
          + " where o.tenantId = :tenant and o.deliveryDate between :from and :to"
          + " and o.status = :status"
          + " group by p.id, p.name, p.unit order by p.id";

  private static final String SALES_BY_DATE =
      "select o.deliveryDate, count(o.id), sum(o.total),"
          + " sum(case when o.paid = true then o.total else 0 end)"
          + " from SalesOrder o"
          + " where o.tenantId = :tenant and o.deliveryDate between :from and :to"
          + " and o.status = :status"
          + " group by o.deliveryDate order by o.deliveryDate";

  /**
   * Every line of every order whose delivery date is in the period, whatever its status. More than
   * {@link ReportRows#MAX_ROWS} is refused on {@code to}, never cut short.
   */
  @Transactional
  public List<ReportRows.OrderLine> orderLines(String subject, Period period) {
    var rows =
        OrderLine.getEntityManager()
            .createQuery(ORDER_LINES, Object[].class)
            .setParameter("tenant", tenants.caller(subject).tenantId())
            .setParameter("from", period.from())
            .setParameter("to", period.to())
            .setMaxResults(ReportRows.MAX_ROWS + 1)
            .getResultList();
    if (rows.size() > ReportRows.MAX_ROWS)
      throw Refusal.field("to", "Too many rows for one file: use a shorter period");
    return rows.stream()
        .map(
            r ->
                new ReportRows.OrderLine(
                    (Long) r[0],
                    (Instant) r[1],
                    (LocalDate) r[2],
                    Wire.parse(OrderRules.Status.class, (String) r[3]),
                    (Boolean) r[4],
                    (String) r[5],
                    (String) r[6],
                    (String) r[7],
                    (String) r[8],
                    (BigDecimal) r[9],
                    (BigDecimal) r[10],
                    (BigDecimal) r[11],
                    (String) r[12]))
        .toList();
  }

  /**
   * Each reseller with a delivered order in the period, by name as the database orders it, then
   * id. More than {@link ReportRows#MAX_ROWS} is refused on {@code to}.
   */
  @Transactional
  public List<ReportRows.ResellerSales> salesByReseller(String subject, Period period) {
    var rows =
        SalesOrder.getEntityManager()
            .createQuery(SALES_BY_RESELLER, Object[].class)
            .setParameter("tenant", tenants.caller(subject).tenantId())
            .setParameter("from", period.from())
            .setParameter("to", period.to())
            .setParameter("status", OrderRules.Status.DELIVERED.wire())
            .setMaxResults(ReportRows.MAX_ROWS + 1)
            .getResultList();
    if (rows.size() > ReportRows.MAX_ROWS)
      throw Refusal.field("to", "Too many rows for one file: use a shorter period");
    return rows.stream()
        .map(
            r -> {
              var sales = (BigDecimal) r[3];
              var paid = (BigDecimal) r[4];
              return new ReportRows.ResellerSales(
                  (String) r[0],
                  (String) r[1],
                  ((Number) r[2]).longValue(),
                  sales,
                  paid,
                  sales.subtract(paid));
            })
        .toList();
  }

  /**
   * Each product on a delivered order in the period, under its current name, in price list order.
   * More than {@link ReportRows#MAX_ROWS} is refused on {@code to}.
   */
  @Transactional
  public List<ReportRows.ProductSales> salesByProduct(String subject, Period period) {
    var rows =
        OrderLine.getEntityManager()
            .createQuery(SALES_BY_PRODUCT, Object[].class)
            .setParameter("tenant", tenants.caller(subject).tenantId())
            .setParameter("from", period.from())
            .setParameter("to", period.to())
            .setParameter("status", OrderRules.Status.DELIVERED.wire())
            .setMaxResults(ReportRows.MAX_ROWS + 1)
            .getResultList();
    if (rows.size() > ReportRows.MAX_ROWS)
      throw Refusal.field("to", "Too many rows for one file: use a shorter period");
    return rows.stream()
        .map(
            r ->
                new ReportRows.ProductSales(
                    (String) r[0], (String) r[1], (BigDecimal) r[2], (BigDecimal) r[3]))
        .toList();
  }

  /**
   * Each delivery date in the period with a delivered order, by date. More than {@link
   * ReportRows#MAX_ROWS} is refused on {@code to}.
   */
  @Transactional
  public List<ReportRows.DateSales> salesByDate(String subject, Period period) {
    var rows =
        SalesOrder.getEntityManager()
            .createQuery(SALES_BY_DATE, Object[].class)
            .setParameter("tenant", tenants.caller(subject).tenantId())
            .setParameter("from", period.from())
            .setParameter("to", period.to())
            .setParameter("status", OrderRules.Status.DELIVERED.wire())
            .setMaxResults(ReportRows.MAX_ROWS + 1)
            .getResultList();
    if (rows.size() > ReportRows.MAX_ROWS)
      throw Refusal.field("to", "Too many rows for one file: use a shorter period");
    return rows.stream()
        .map(
            r -> {
              var sales = (BigDecimal) r[2];
              var paid = (BigDecimal) r[3];
              return new ReportRows.DateSales(
                  (LocalDate) r[0], ((Number) r[1]).longValue(), sales, paid, sales.subtract(paid));
            })
        .toList();
  }
}
