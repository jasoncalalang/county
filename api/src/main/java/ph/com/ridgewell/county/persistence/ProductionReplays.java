package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;

/** What the key of a production run already made (plan PI13). Whoever asks holds the levels. */
@ApplicationScoped
class ProductionReplays {
  /**
   * The run of the business this request made before at this branch, or empty for a key not used
   * yet. A key that made another run is refused, with nothing said of that run.
   */
  Optional<ProductionRun> of(long tenantId, long branchId, Requests.ProductionRecord input) {
    var spent =
        ProductionRun.<ProductionRun>find(
                "tenantId = ?1 and idempotencyKey = ?2", tenantId, input.idempotencyKey())
            .firstResultOptional();
    spent
        .filter(run -> run.branchId != branchId || !made(run, input))
        .ifPresent(
            run -> {
              throw Refusal.conflict("Idempotency key already used");
            });
    return spent;
  }

  /**
   * Whether this request made the run: the same of the same, whatever was at 0, which the run also
   * has for an ingredient that was not sent.
   */
  private static boolean made(ProductionRun run, Requests.ProductionRecord input) {
    var stored =
        ProductionRunLine.<ProductionRunLine>list(
                "tenantId = ?1 and runId = ?2", run.tenantId, run.id)
            .stream()
            .map(line -> new Requests.UsedIngredient(line.ingredientVariantId, line.used));
    return run.variantId == input.variantId()
        && Objects.equals(run.forDate, input.forDate())
        && new LotRules.Identity(run.lotCode, run.expiresOn)
            .equals(LotRules.Identity.typed(input.lotCode(), input.expiresOn()))
        && run.produced.compareTo(input.produced()) == 0
        && used(stored).equals(used(input.lines().stream()));
  }

  /** What went in, each as {@code variant quantity}, however the quantity was written. */
  private static List<String> used(Stream<Requests.UsedIngredient> lines) {
    return lines
        .filter(line -> line.used().signum() != 0)
        .map(line -> line.ingredientVariantId() + " " + line.used().stripTrailingZeros())
        .sorted()
        .toList();
  }
}
