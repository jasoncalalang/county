package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.ws.rs.BeanParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.domain.Period;
import ph.com.ridgewell.county.persistence.Reports;
import ph.com.ridgewell.county.persistence.Statements;

/**
 * The owner's reports (plan PI8): files of a period of delivery dates, and a reseller's statement
 * of account. Read only, and only by the owner. Tenant comes from the verified subject; the period is read by {@link Periods}.
 */
@Path("/")
@Authenticated
@Tag(name = "Owner Resource")
public class OwnerReportResource {
  @Inject SecurityIdentity identity;
  @Context UriInfo uri;
  @Inject Reports reports;
  @Inject Statements statements;

  @Requires(Access.OWNER)
  @GET
  @Path("exports/orders")
  @Produces("text/csv")
  @APIResponse(
      responseCode = "200",
      description = "One record per order line of every order whose delivery date is in the period",
      content = @Content(mediaType = "text/csv", schema = @Schema(type = SchemaType.STRING)))
  public Response orders(@BeanParam Periods.Query period) {
    return file("orders", reports::orderLines, ReportCsv::orders);
  }

  @Requires(Access.OWNER)
  @GET
  @Path("exports/sales-by-reseller")
  @Produces("text/csv")
  @APIResponse(
      responseCode = "200",
      description = "One record per reseller with a delivered order in the period",
      content = @Content(mediaType = "text/csv", schema = @Schema(type = SchemaType.STRING)))
  public Response salesByReseller(@BeanParam Periods.Query period) {
    return file("sales-by-reseller", reports::salesByReseller, ReportCsv::salesByReseller);
  }

  @Requires(Access.OWNER)
  @GET
  @Path("exports/sales-by-product")
  @Produces("text/csv")
  @APIResponse(
      responseCode = "200",
      description = "One record per product on a delivered order in the period",
      content = @Content(mediaType = "text/csv", schema = @Schema(type = SchemaType.STRING)))
  public Response salesByProduct(@BeanParam Periods.Query period) {
    return file("sales-by-product", reports::salesByProduct, ReportCsv::salesByProduct);
  }

  @Requires(Access.OWNER)
  @GET
  @Path("exports/sales-by-date")
  @Produces("text/csv")
  @APIResponse(
      responseCode = "200",
      description = "One record per delivery date with a delivered order in the period",
      content = @Content(mediaType = "text/csv", schema = @Schema(type = SchemaType.STRING)))
  public Response salesByDate(@BeanParam Periods.Query period) {
    return file("sales-by-date", reports::salesByDate, ReportCsv::salesByDate);
  }

  @Requires(Access.OWNER)
  @GET
  @Path("resellers/{id}/statement")
  @Produces("application/json")
  public Views.Statement statement(@PathParam("id") long id, @BeanParam Periods.Query period) {
    return ReportViews.statement(
        statements.statement(Subjects.of(identity), id, Periods.read(uri)));
  }

  /** The period read from the raw query, the caller's rows for it, and those rows as a file. */
  private <T> Response file(
      String name, BiFunction<String, Period, List<T>> rows, Function<List<T>, byte[]> write) {
    var period = Periods.read(uri);
    var file = write.apply(rows.apply(Subjects.of(identity), period));
    return ReportCsv.attachment(name, period, file);
  }
}
