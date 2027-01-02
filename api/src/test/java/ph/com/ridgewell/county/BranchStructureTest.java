package ph.com.ridgewell.county;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.Column;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.persistence.Branch;

/**
 * What is per branch says so (plan PI15): an entity of such a table maps its branch as a number
 * that cannot be left out, so that a row written without one is refused and not filled in, and
 * nothing finds or adds up such rows without saying of which branch (A-X1). That every table with a
 * branch has its entity in the list is {@code BranchSchemaTest}'s to say, which has the tables.
 */
public class BranchStructureTest {
  /** The entities whose rows are at a branch. */
  public static final List<String> MAPPED =
      List.of(
          "CutoffOverride",
          "DeliveryBlackout",
          "Notification",
          "ProductionRun",
          "PurchaseOrder",
          "Reseller",
          "SalesOrder",
          "StockLevel",
          "StockMovement");

  private static final Path PERSISTENCE =
      Path.of("src/main/java/ph/com/ridgewell/county/persistence");

  private static final String KEPT = "(StockLevel|CutoffOverride|DeliveryBlackout)";

  /** A statement that reads, changes or removes stock levels or rows of a calendar. */
  private static final Pattern FINDS =
      Pattern.compile(
          "\\b(from|join|update)\\s+"
              + KEPT
              + "\\b|(?i:\\b(from|join|update)\\s+(stock_level|cutoff_override|delivery_blackout)\\b)"
              + "|\\b"
              + KEPT
              + "\\s*\\.\\s*(<\\w+>\\s*)?(find|list|stream|count|delete|update)(?!ById)\\w*\\s*\\(");

  private static final Pattern OF_A_BRANCH =
      Pattern.compile("\\b(branchId|branch_id|levelId|level_id)\\b|:levels\\b");

  /**
   * What goes over every branch on purpose: turning a product's stock or lots on or off, and the
   * stock list, which gives each level a row of its own that says its branch.
   */
  private static final Pattern EVERYWHERE =
      Pattern.compile("\\bheldEverywhere\\(long |\\bString ROWS =");

  /** The classes that have such a statement: one more is a class to look at, then to list. */
  private static final List<String> READERS =
      List.of(
          "DeliveryCalendars",
          "DeliverySchedule",
          "LotLists",
          "ReceivingLists",
          "StockLevels",
          "StockLists",
          "StockLots",
          "StockNow");

  /** What adds up over levels, and what in it keeps the branches apart. */
  private static final Map<String, List<String>> SUMS =
      Map.of(
          "StockLevels.COMMITTED", List.of("h.branchId = o.branchId", " group by h.id"),
          "StockLots.BY_LEVEL", List.of(" group by t.levelId"),
          "StockLists.OPEN_ORDERS", List.of(" group by o.id, o.number, o.branchId"),
          "StockLists.LOW", List.of("t.levelId = s.id", "o.branchId = s.branchId"),
          "ReceivingLists.TO_COME", List.of("select h.id", "h.branchId = o.branchId"),
          "ProductionLists.MADE_FOR", List.of(" group by r.variantId, r.branchId"));

  /** The statements of a class without its comments, each with what it is named or called. */
  private static List<String> statements(Path source) throws IOException {
    String code =
        Files.readString(source).replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    return List.of(code.split(";"));
  }

  private static String nameOf(Path source) {
    return source.getFileName().toString().replace(".java", "");
  }

  @Test
  void nothingFindsALevelOrARowOfACalendarWithoutItsBranch() throws IOException {
    List<String> without = new ArrayList<>();
    var readers = new TreeSet<String>();
    try (Stream<Path> files = Files.list(PERSISTENCE)) {
      for (Path file : files.sorted().toList())
        for (String statement : statements(file)) {
          if (!FINDS.matcher(statement).find()) continue;
          readers.add(nameOf(file));
          if (!OF_A_BRANCH.matcher(statement).find() && !EVERYWHERE.matcher(statement).find())
            without.add(nameOf(file) + ": " + statement.strip());
        }
    }
    assertEquals(List.of(), without);
    assertEquals(READERS, List.copyOf(readers));
  }

  @Test
  void whatIsAddedUpKeepsTheBranchesApart() throws IOException {
    List<String> mixed = new ArrayList<>();
    for (var sum : SUMS.entrySet()) {
      String[] at = sum.getKey().split("\\.");
      String query =
          statements(PERSISTENCE.resolve(at[0] + ".java")).stream()
              .filter(statement -> statement.contains("String " + at[1] + " ="))
              .findFirst()
              .orElseThrow(() -> new AssertionError(sum.getKey() + " is gone"))
              .replaceAll("\"\\s*\\+\\s*\"", "");
      for (String apart : sum.getValue())
        if (!query.contains(apart)) mixed.add(sum.getKey() + " has no \"" + apart + "\"");
    }
    assertEquals(List.of(), mixed);
  }

  @Test
  void theReadsByVariantAloneAreGone() throws ClassNotFoundException {
    String persistence = Branch.class.getPackageName() + ".";
    assertEquals(
        List.of(),
        Arrays.stream(Class.forName(persistence + "StockLevels").getDeclaredMethods())
            .filter(method -> method.getName().equals("held") && method.getParameterCount() == 2)
            .filter(method -> method.getParameterTypes()[1] == Collection.class)
            .toList());
    assertEquals(
        List.of(),
        Arrays.stream(Class.forName(persistence + "StockLists").getDeclaredMethods())
            .filter(method -> method.getName().equals("variant"))
            .toList());
  }

  @Test
  void theSearchRecognisesWhatItLooksFor() {
    for (String statement :
        List.of(
            "StockLevel.<StockLevel>find(\n\"tenantId = ?1 and variantId = ?2\", tenant, id)",
            "StockLevel.list(\"tenantId = ?1\", tenant)",
            "CutoffOverride.delete(\"tenantId = ?1\", tenant)",
            "\"select b from DeliveryBlackout b where b.tenantId = ?1\"",
            "\" join StockLevel s on s.variantId = v.id\"",
            "\"SELECT on_hand FROM stock_level WHERE variant_id = ?1\"")) {
      assertTrue(FINDS.matcher(statement).find(), statement);
      assertFalse(OF_A_BRANCH.matcher(statement).find(), statement);
    }
    for (String statement :
        List.of(
            "StockLevel.findById(id)",
            "import ph.com.ridgewell.county.persistence.StockLevel",
            "List<StockLevel> list(long tenant)",
            "CutoffOverride.flush()"))
      assertFalse(FINDS.matcher(statement).find(), statement);
    for (String statement :
        List.of("and s.branchId = o.branchId", "h.id in :levels", "t.levelId = s.id"))
      assertTrue(OF_A_BRANCH.matcher(statement).find(), statement);
  }

  @Test
  void whatIsAtABranchMapsItAsANumberThatIsNeverNull() throws ClassNotFoundException {
    List<String> without = new ArrayList<>();
    for (String entity : MAPPED) {
      var type = Class.forName(Branch.class.getPackageName() + "." + entity);
      boolean maps =
          Arrays.stream(type.getFields())
              .anyMatch(
                  field ->
                      field.getName().equals("branchId")
                          && field.getType() == long.class
                          && field.isAnnotationPresent(Column.class)
                          && field.getAnnotation(Column.class).name().equals("branch_id"));
      if (!maps) without.add(entity);
    }
    assertEquals(List.of(), without);
  }
}
