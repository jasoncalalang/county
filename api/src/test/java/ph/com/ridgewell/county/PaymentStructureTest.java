package ph.com.ridgewell.county;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * A-X2 and C-C4 (plan PI16, T8): what was paid has one writer, but for the lines that put what is
 * left of it on an order, and nothing in the production sources changes
 * or removes a payment, a line of its split or its void. The database refuses the second too; this
 * keeps the code from trying.
 */
class PaymentStructureTest {
  private static final Path MAIN = Path.of("src/main/java");

  /** The entities are of this package alone: the views of a payment have records of these names. */
  private static final Path ENTITIES = MAIN.resolve("ph/com/ridgewell/county/persistence");

  private static final Pattern CONSTRUCTS =
      Pattern.compile("\\bnew\\s+(Payment|PaymentAllocation|PaymentVoid)\\s*\\(");

  private static final Pattern REWRITES =
      Pattern.compile(
          "(?i)\\b(update|delete\\s+from|delete|truncate(\\s+table)?)\\s+"
              + "payment(_?allocation|_?void)?\\b"
              + "|\\bPayment(Allocation|Void)?\\s*\\.\\s*(delete\\w*|update)\\s*\\(");

  /** The lines under a directory that the pattern is on, as {@code "File.java: line"}. */
  private static List<String> hits(Path under, Pattern pattern) throws IOException {
    List<String> found = new ArrayList<>();
    try (Stream<Path> files = Files.walk(under)) {
      for (Path file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList())
        for (String line : Files.readAllLines(file))
          if (pattern.matcher(line).find()) found.add(file.getFileName() + ": " + line.strip());
    }
    return found;
  }

  @Test
  void onlyTheRecorderMakesAPaymentALineOrAVoidAndAUseOfCreditALineAlone() throws IOException {
    assertEquals(
        List.of(
            "PaymentCredit.java: var allocation = new PaymentAllocation();",
            "Payments.java: var allocation = new PaymentAllocation();",
            "Payments.java: var payment = new Payment();",
            "Payments.java: var voided = new PaymentVoid();"),
        hits(ENTITIES, CONSTRUCTS).stream().sorted().toList());
  }

  @Test
  void nothingUpdatesOrDeletesAPaymentALineOrAVoid() throws IOException {
    assertEquals(List.of(), hits(MAIN, REWRITES));
  }

  @Test
  void theSearchesRecogniseWhatTheyLookFor() {
    for (String line :
        List.of("var p = new Payment();", "new PaymentAllocation()", "return new PaymentVoid ();"))
      assertTrue(CONSTRUCTS.matcher(line).find(), line);
    for (String line :
        List.of("new PaymentRecords.Payment(", "new PaymentRules()", "new Paging.PaymentKey(id)"))
      assertFalse(CONSTRUCTS.matcher(line).find(), line);
    for (String line :
        List.of(
            "\"UPDATE payment SET amount = 0\"",
            "\"update PaymentAllocation l set l.amount = 0\"",
            "\"delete from payment_void\"",
            "\"delete Payment p where p.id = 1\"",
            "\"TRUNCATE TABLE payment_allocation\"",
            "Payment.deleteById(id);",
            "PaymentVoid.update(\"reason = ''\");"))
      assertTrue(REWRITES.matcher(line).find(), line);
    for (String line :
        List.of(
            "payment.persist();",
            "\"select p from Payment p\"",
            "/** Never updated or deleted. */",
            "PaymentVoid.isOf(tenant, id)"))
      assertFalse(REWRITES.matcher(line).find(), line);
  }
}
