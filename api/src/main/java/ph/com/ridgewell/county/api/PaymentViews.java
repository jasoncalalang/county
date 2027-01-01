package ph.com.ridgewell.county.api;

import java.math.BigDecimal;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.PaymentRecords;

/** The wire form of what resellers paid (ADR 0026). */
public final class PaymentViews {
  private PaymentViews() {}

  @Schema(name = "PaymentView", description = "Money that came from a reseller")
  public record Payment(
      long id,
      long resellerId,
      BigDecimal amount,
      @Schema(enumeration = {"cash", "gcash", "maya", "bank_transfer", "cheque", "other"})
          String method,
      @Schema(description = "What the money can be found by; empty for none") String reference,
      @Schema(description = "Empty for none") String note,
      @Schema(format = "date", description = "The day the money came") String paidOn,
      @Schema(format = "date-time") String recordedAt,
      @Schema(nullable = true, description = "The name now of who recorded it")
          String recordedByName,
      @Schema(enumeration = {"owner", "staff"}) String recordedByRole,
      @Schema(description = "What of it is for no order that counts it: the reseller's credit")
          BigDecimal unapplied,
      List<Allocation> allocations,
      @Schema(nullable = true, description = "Null unless it was voided") Void voided,
      @Schema(description = "Whether PayMongo told of it, and nobody recorded it") boolean online,
      @Schema(nullable = true, description = "How it was paid online, such as qrph, if PayMongo says")
          String onlineChannel) {}

  @Schema(name = "PaymentAllocationView", description = "So much of a payment for an order")
  public record Allocation(
      long orderId,
      long orderNumber,
      BigDecimal amount,
      @Schema(description = "False once the payment is voided or the order cancelled")
          boolean counted,
      @Schema(format = "date-time") String at,
      @Schema(
              nullable = true,
              description =
                  "The name now of who used credit for it. Null for a line written with its"
                      + " payment: that is of who recorded the payment")
          String byName,
      @Schema(
              nullable = true,
              enumeration = {"owner", "staff"},
              description = "Null for a line written with its payment")
          String byRole) {}

  @Schema(name = "PaymentVoidView", description = "That a payment was recorded by mistake")
  public record Void(
      String reason,
      @Schema(format = "date-time") String at,
      @Schema(nullable = true, description = "The name now of who voided it") String byName) {}

  @Schema(name = "ReceivableView", description = "What a reseller owes and has left over")
  public record Receivable(
      long resellerId,
      @Schema(description = "What is still to be paid of their delivered orders") BigDecimal owed,
      @Schema(description = "What they paid that is for no order") BigDecimal credit,
      @Schema(
              description =
                  "The orders that owe, delivered or not, by delivery date then number: the first"
                      + " 200")
          List<OpenOrder> orders,
      @Schema(description = "Whether more orders owe") boolean moreOrders) {}

  @Schema(name = "OpenReceivableView", description = "An order that is not paid in full")
  public record OpenOrder(
      long id,
      long number,
      @Schema(format = "date") String deliveryDate,
      @Schema(enumeration = {"placed", "confirmed", "delivered"}) String status,
      BigDecimal total,
      BigDecimal amountPaid,
      BigDecimal amountDue) {}

  @Schema(name = "StatementOrderView", description = "A delivered order on a statement")
  public record StatementOrder(
      long id,
      long number,
      @Schema(format = "date") String deliveryDate,
      BigDecimal total,
      @Schema(description = "That nothing is owed for it") boolean paid,
      BigDecimal amountPaid,
      BigDecimal amountDue) {}

  @Schema(name = "StatementPaymentView", description = "A payment on a statement")
  public record StatementPayment(
      @Schema(format = "date") String paidOn,
      @Schema(enumeration = {"cash", "gcash", "maya", "bank_transfer", "cheque", "other"})
          String method,
      @Schema(description = "Empty for none") String reference,
      BigDecimal amount) {}

  @Schema(
      name = "StatementView",
      description =
          "A reseller's statement of account: their delivered orders and their payments of a period")
  public record Statement(
      long resellerId,
      String resellerName,
      String resellerMobile,
      @Schema(format = "date") String from,
      @Schema(format = "date") String to,
      @Schema(format = "date-time", description = "When the statement was made")
          String generatedAt,
      @Schema(description = "Delivered orders by delivery date, then number")
          List<StatementOrder> orders,
      @Schema(description = "What the delivered orders come to") BigDecimal delivered,
      @Schema(description = "What is paid of them") BigDecimal paid,
      @Schema(description = "The rest") BigDecimal unpaid,
      @Schema(description = "What was paid on a day of the period, by day; no voided payment")
          List<StatementPayment> payments,
      @Schema(description = "What is owed now for every delivered order, of any period")
          BigDecimal owed,
      @Schema(description = "What was paid that is for no order now") BigDecimal credit) {}

  static Receivable receivable(PaymentRecords.Receivable r) {
    return new Receivable(
        r.resellerId(),
        r.owed(),
        r.credit(),
        r.orders().stream().map(PaymentViews::openOrder).toList(),
        r.moreOrders());
  }

  private static OpenOrder openOrder(PaymentRecords.OpenOrder o) {
    return new OpenOrder(
        o.id(),
        o.number(),
        o.deliveryDate().toString(),
        o.status().wire(),
        o.total(),
        o.amountPaid(),
        o.amountDue());
  }

  static Payment payment(PaymentRecords.Payment p) {
    return new Payment(
        p.id(),
        p.resellerId(),
        p.amount(),
        p.method().wire(),
        p.reference(),
        p.note(),
        p.paidOn().toString(),
        WireTimes.instant(p.recordedAt()),
        p.recordedByName(),
        p.recordedByRole().wire(),
        p.unapplied(),
        p.allocations().stream().map(PaymentViews::allocation).toList(),
        p.voided() == null ? null : voided(p.voided()),
        p.online(),
        p.onlineChannel());
  }

  private static Void voided(PaymentRecords.Void v) {
    return new Void(v.reason(), WireTimes.instant(v.at()), v.byName());
  }

  private static Allocation allocation(PaymentRecords.Allocation a) {
    return new Allocation(
        a.orderId(),
        a.orderNumber(),
        a.amount(),
        a.counted(),
        WireTimes.instant(a.at()),
        a.byName(),
        a.byRole() == null ? null : a.byRole().wire());
  }
}
