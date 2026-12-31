package ph.com.ridgewell.county.domain;

import java.util.List;

/**
 * An order as its business sees it: with the branch it was placed at, what is paid of it and by
 * which payments, voided ones too. No reseller is told any of it.
 */
public record OwnerOrder(
    Results.Order order,
    long branchId,
    PaymentRecords.OrderMoney money,
    List<PaymentRecords.Payment> payments) {}
