package ph.com.ridgewell.county.domain;

/**
 * An order as its business sees it: with the branch it was placed at, what is paid of it and by
 * which payments, voided ones too, and with the online payment it awaits; null for none. No
 * reseller is told any of it.
 */
public record OwnerOrder(
    Results.Order order,
    long branchId,
    PaymentRecords.OrderMoney money,
    PaymentRecords.OrderPayments payments,
    OnlineRecords.OrderSession onlinePayment) {}
