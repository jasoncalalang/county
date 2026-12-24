package ph.com.ridgewell.county.api;

import jakarta.ws.rs.core.Response;
import java.time.ZoneId;
import java.util.List;
import ph.com.ridgewell.county.domain.Csv;
import ph.com.ridgewell.county.domain.Period;
import ph.com.ridgewell.county.domain.PhilippineMobile;
import ph.com.ridgewell.county.domain.ReportRows;

/** The owner's downloaded files: rows to records through {@link Csv}, and the attachment. */
final class ReportCsv {
  private ReportCsv() {}

  private static final ZoneId MANILA = ZoneId.of("Asia/Manila");

  static final List<String> ORDERS =
      List.of(
          "Order",
          "Placed at (Manila)",
          "Delivery date",
          "Status",
          "Paid",
          "Reseller",
          "Mobile",
          "Product",
          "Unit",
          "Quantity",
          "Unit price",
          "Line total",
          "Note");

  static byte[] orders(List<ReportRows.OrderLine> lines) {
    return Csv.file(
        ORDERS,
        lines.stream()
            .map(
                l ->
                    List.of(
                        Long.toString(l.orderNumber()),
                        Csv.timestamp(l.placedAt(), MANILA),
                        Csv.date(l.deliveryDate()),
                        l.status().wire(),
                        l.paid() ? "yes" : "no",
                        Csv.text(l.resellerName()),
                        Csv.text(PhilippineMobile.display(l.resellerMobile())),
                        Csv.text(l.productName()),
                        Csv.text(l.unit()),
                        Csv.quantity(l.quantity()),
                        Csv.money(l.unitPrice()),
                        Csv.money(l.lineTotal()),
                        Csv.text(l.note())))
            .toList());
  }

  static final List<String> SALES_BY_RESELLER =
      List.of("Reseller", "Mobile", "Orders", "Sales", "Paid", "Unpaid");

  static byte[] salesByReseller(List<ReportRows.ResellerSales> rows) {
    return Csv.file(
        SALES_BY_RESELLER,
        rows.stream()
            .map(
                r ->
                    List.of(
                        Csv.text(r.resellerName()),
                        Csv.text(PhilippineMobile.display(r.resellerMobile())),
                        Long.toString(r.orders()),
                        Csv.money(r.sales()),
                        Csv.money(r.paid()),
                        Csv.money(r.unpaid())))
            .toList());
  }

  static final List<String> SALES_BY_PRODUCT = List.of("Product", "Unit", "Quantity", "Sales");

  static byte[] salesByProduct(List<ReportRows.ProductSales> rows) {
    return Csv.file(
        SALES_BY_PRODUCT,
        rows.stream()
            .map(
                r ->
                    List.of(
                        Csv.text(r.productName()),
                        Csv.text(r.unit()),
                        Csv.quantity(r.quantity()),
                        Csv.money(r.sales())))
            .toList());
  }

  static final List<String> SALES_BY_DATE =
      List.of("Delivery date", "Orders", "Sales", "Paid", "Unpaid");

  static byte[] salesByDate(List<ReportRows.DateSales> rows) {
    return Csv.file(
        SALES_BY_DATE,
        rows.stream()
            .map(
                r ->
                    List.of(
                        Csv.date(r.deliveryDate()),
                        Long.toString(r.orders()),
                        Csv.money(r.sales()),
                        Csv.money(r.paid()),
                        Csv.money(r.unpaid())))
            .toList());
  }

  /**
   * The file as a download. Its name is constants and the two validated dates, never a business or
   * reseller name, so nothing a caller typed reaches a header.
   */
  static Response attachment(String name, Period period, byte[] file) {
    return Response.ok(file)
        .type("text/csv; charset=utf-8")
        .header(
            "Content-Disposition",
            "attachment; filename=\"county-"
                + name
                + "-"
                + period.from()
                + "-to-"
                + period.to()
                + ".csv\"")
        .header("X-Content-Type-Options", "nosniff")
        .build();
  }
}
