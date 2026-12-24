package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Period;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.ReportRows;
import ph.com.ridgewell.county.domain.Results;

/**
 * A reseller's statement of account for a period (plan PI8): read only, inside the caller's tenant,
 * which comes from the verified subject. Another tenant's reseller is the 404 of an unknown one.
 */
@ApplicationScoped
public class Statements {
  @Inject Clock clock;
  @Inject Tenants tenants;

  /**
   * The reseller's delivered orders in the period, by delivery date then number, and their totals.
   * More than {@link ReportRows#MAX_STATEMENT_ORDERS} is refused on {@code to}, never cut short.
   * The time it was made is read after the rows.
   */
  @Transactional
  public Results.Statement statement(String subject, long resellerId, Period period) {
    long tenant = tenants.caller(subject).tenantId();
    Reseller reseller = Reseller.inTenant(tenant, resellerId, NONE).orElseThrow(Refusal::notFound);
    List<SalesOrder> orders =
        SalesOrder.<SalesOrder>find(
                "tenantId = ?1 and resellerId = ?2 and status = ?3"
                    + " and deliveryDate between ?4 and ?5",
                Sort.by("deliveryDate").and("number"),
                tenant,
                reseller.id,
                OrderRules.Status.DELIVERED.wire(),
                period.from(),
                period.to())
            .range(0, ReportRows.MAX_STATEMENT_ORDERS)
            .list();
    if (orders.size() > ReportRows.MAX_STATEMENT_ORDERS)
      throw Refusal.field("to", "Too many orders for one statement: use a shorter period");
    BigDecimal delivered = BigDecimal.ZERO.setScale(2);
    BigDecimal paid = BigDecimal.ZERO.setScale(2);
    for (SalesOrder o : orders) {
      delivered = delivered.add(o.total);
      if (o.paid) paid = paid.add(o.total);
    }
    return new Results.Statement(
        reseller.id,
        reseller.name,
        reseller.mobile,
        period.from(),
        period.to(),
        Times.now(clock),
        orders.stream()
            .map(
                o -> new Results.StatementOrder(o.id, o.number, o.deliveryDate, o.total, o.paid))
            .toList(),
        delivered,
        paid,
        delivered.subtract(paid));
  }
}
