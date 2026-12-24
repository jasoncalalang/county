package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Reports;

/**
 * The owner's reports (plan PI8): files of a period of delivery dates. Read only, and only by the
 * owner. Tenant comes from the verified subject; the period is read by {@link Periods}.
 */
@Path("/")
@Authenticated
@Tag(name = "Owner Resource")
public class OwnerReportResource {
  @Inject SecurityIdentity identity;
  @Context UriInfo uri;
  @Inject Reports reports;

  @Requires(Access.OWNER)
  @GET
  @Path("exports/orders")
  @Produces("text/csv")
  @APIResponse(
      responseCode = "200",
      description = "One record per order line of every order whose delivery date is in the period",
      content = @Content(mediaType = "text/csv", schema = @Schema(type = SchemaType.STRING)))
  public Response orders(
      @Parameter(
              required = true,
              description = "The first delivery date, included",
              schema = @Schema(type = SchemaType.STRING, format = "date"))
          @QueryParam("from")
          String from,
      @Parameter(
              required = true,
              description = "The last delivery date, included; the period is at most 366 days",
              schema = @Schema(type = SchemaType.STRING, format = "date"))
          @QueryParam("to")
          String to) {
    var period = Periods.read(uri);
    return ReportCsv.attachment(
        "orders", period, ReportCsv.orders(reports.orderLines(Subjects.of(identity), period)));
  }

  @Requires(Access.OWNER)
  @GET
  @Path("exports/sales-by-reseller")
  @Produces("text/csv")
  @APIResponse(
      responseCode = "200",
      description = "One record per reseller with a delivered order in the period",
      content = @Content(mediaType = "text/csv", schema = @Schema(type = SchemaType.STRING)))
  public Response salesByReseller(
      @Parameter(
              required = true,
              description = "The first delivery date, included",
              schema = @Schema(type = SchemaType.STRING, format = "date"))
          @QueryParam("from")
          String from,
      @Parameter(
              required = true,
              description = "The last delivery date, included; the period is at most 366 days",
              schema = @Schema(type = SchemaType.STRING, format = "date"))
          @QueryParam("to")
          String to) {
    var period = Periods.read(uri);
    return ReportCsv.attachment(
        "sales-by-reseller",
        period,
        ReportCsv.salesByReseller(reports.salesByReseller(Subjects.of(identity), period)));
  }

  @Requires(Access.OWNER)
  @GET
  @Path("exports/sales-by-product")
  @Produces("text/csv")
  @APIResponse(
      responseCode = "200",
      description = "One record per product on a delivered order in the period",
      content = @Content(mediaType = "text/csv", schema = @Schema(type = SchemaType.STRING)))
  public Response salesByProduct(
      @Parameter(
              required = true,
              description = "The first delivery date, included",
              schema = @Schema(type = SchemaType.STRING, format = "date"))
          @QueryParam("from")
          String from,
      @Parameter(
              required = true,
              description = "The last delivery date, included; the period is at most 366 days",
              schema = @Schema(type = SchemaType.STRING, format = "date"))
          @QueryParam("to")
          String to) {
    var period = Periods.read(uri);
    return ReportCsv.attachment(
        "sales-by-product",
        period,
        ReportCsv.salesByProduct(reports.salesByProduct(Subjects.of(identity), period)));
  }

  @Requires(Access.OWNER)
  @GET
  @Path("exports/sales-by-date")
  @Produces("text/csv")
  @APIResponse(
      responseCode = "200",
      description = "One record per delivery date with a delivered order in the period",
      content = @Content(mediaType = "text/csv", schema = @Schema(type = SchemaType.STRING)))
  public Response salesByDate(
      @Parameter(
              required = true,
              description = "The first delivery date, included",
              schema = @Schema(type = SchemaType.STRING, format = "date"))
          @QueryParam("from")
          String from,
      @Parameter(
              required = true,
              description = "The last delivery date, included; the period is at most 366 days",
              schema = @Schema(type = SchemaType.STRING, format = "date"))
          @QueryParam("to")
          String to) {
    var period = Periods.read(uri);
    return ReportCsv.attachment(
        "sales-by-date",
        period,
        ReportCsv.salesByDate(reports.salesByDate(Subjects.of(identity), period)));
  }
}
