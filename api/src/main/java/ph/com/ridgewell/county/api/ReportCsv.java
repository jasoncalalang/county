package ph.com.ridgewell.county.api;

import jakarta.ws.rs.core.Response;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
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
          "Note",
          "Contains",
          "Base quantity",
          "Base unit",
          "Variant");

  /** Last, so that a sheet made of an earlier file still finds its columns. */
  private static final String BRANCH = "Branch";

  static final List<String> SALES_BY_RESELLER =
      List.of("Reseller", "Mobile", "Orders", "Sales", "Paid", "Unpaid");

  static final List<String> SALES_BY_PRODUCT =
      List.of("Product", "Unit", "Quantity", "Sales", "Variant");

  static final List<String> SALES_BY_DATE =
      List.of("Delivery date", "Orders", "Sales", "Paid", "Unpaid");

  /** With where each order is while the business has two branches: with one, all are there. */
  static byte[] orders(ReportRows.OrderFile file) {
    if (!file.ofBranches()) return file(ORDERS, file.lines(), ReportCsv::order);
    return file(and(ORDERS, BRANCH), file.lines(), l -> and(order(l), Csv.text(l.branch())));
  }

  private static List<String> and(List<String> cells, String last) {
    return Stream.concat(cells.stream(), Stream.of(last)).toList();
  }

  private static List<String> order(ReportRows.OrderLine l) {
    return List.of(
        Long.toString(l.orderNumber()),
        Csv.timestamp(l.placedAt(), MANILA),
        Csv.date(l.deliveryDate()),
        l.status().wire(),
        l.paid() ? "yes" : "no",
        Csv.text(l.resellerName()),
        mobile(l.resellerMobile()),
        Csv.text(l.productName()),
        Csv.text(l.unit()),
        Csv.quantity(l.quantity()),
        Csv.money(l.unitPrice()),
        Csv.money(l.lineTotal()),
        Csv.text(l.note()),
        Integer.toString(l.contains()),
        Csv.quantity(l.baseQuantity()),
        Csv.text(l.baseUnit()),
        Csv.text(l.variantLabel()));
  }

  static byte[] salesByReseller(List<ReportRows.ResellerSales> rows) {
    return file(
        SALES_BY_RESELLER,
        rows,
        r ->
            List.of(
                Csv.text(r.resellerName()),
                mobile(r.resellerMobile()),
                Long.toString(r.orders()),
                Csv.money(r.sales()),
                Csv.money(r.paid()),
                Csv.money(r.unpaid())));
  }

  static byte[] salesByProduct(List<ReportRows.ProductSales> rows) {
    return file(
        SALES_BY_PRODUCT,
        rows,
        r ->
            List.of(
                Csv.text(r.productName()),
                Csv.text(r.unit()),
                Csv.quantity(r.quantity()),
                Csv.money(r.sales()),
                Csv.text(r.variantLabel())));
  }

  static byte[] salesByDate(List<ReportRows.DateSales> rows) {
    return file(
        SALES_BY_DATE,
        rows,
        r ->
            List.of(
                Csv.date(r.deliveryDate()),
                Long.toString(r.orders()),
                Csv.money(r.sales()),
                Csv.money(r.paid()),
                Csv.money(r.unpaid())));
  }

  private static <T> byte[] file(
      List<String> header, List<T> rows, Function<T, List<String>> record) {
    return Csv.file(header, rows.stream().map(record).toList());
  }

  /** A stored mobile as the dashboard shows it, as text: Excel keeps its leading zero. */
  private static String mobile(String stored) {
    return Csv.text(PhilippineMobile.display(stored));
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
