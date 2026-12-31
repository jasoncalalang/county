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
 * X2 (plan PI11, T10): stock has one writer, so no level changes without the movement that says
 * who and why, and nothing in the production sources changes or removes a movement. The database
 * refuses the second too; this keeps the code from trying. A lot is under its level, so the same
 * holds for what a lot has and for which lot a movement names (plan PI12, X2), and for the
 * production run it names, which nothing changes either (plan PI13, B5).
 */
class StockStructureTest {
  private static final Path MAIN = Path.of("src/main/java");
  private static final String WRITER = "StockLevels.java";

  private static final Pattern CONSTRUCTS = Pattern.compile("\\bnew\\s+StockMovement\\s*\\(");

  /** An assignment of on hand, a level's or a lot's, or SQL or JPQL that sets it. */
  private static final Pattern SETS =
      Pattern.compile("\\.\\s*onHand\\s*=(?!=)|(?i)\\bupdate\\s+stock_?(level|lot)\\b");

  private static final Pattern NAMES_A_LOT = Pattern.compile("\\.\\s*lotId\\s*=(?!=)");

  private static final Pattern NAMES_A_RUN =
      Pattern.compile("\\.\\s*productionRunId\\s*=(?!=)");

  private static final Pattern NAMES_A_RECEIPT =
      Pattern.compile("\\.\\s*purchaseReceiptId\\s*=(?!=)");

  private static final Pattern NAMES_A_TRANSFER =
      Pattern.compile("\\.\\s*transferId\\s*=(?!=)");

  private static final Pattern REWRITES =
      Pattern.compile(
          "(?i)\\b(update|delete\\s+from|truncate(\\s+table)?)\\s+"
              + "(stock_?movement|production_?run(_?line)?|purchase_?receipt(_?line)?|stock_?transfer)\\b"
              + "|\\b(StockMovement|ProductionRun(Line)?|PurchaseReceipt(Line)?|StockTransfer)\\s*\\.\\s*(delete\\w*|update)\\s*\\(");

  /** The lines the pattern is on, as {@code "File.java: line"}. */
  private static List<String> hits(Pattern pattern) throws IOException {
    List<String> found = new ArrayList<>();
    try (Stream<Path> files = Files.walk(MAIN)) {
      for (Path file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList())
        for (String line : Files.readAllLines(file))
          if (pattern.matcher(line).find()) found.add(file.getFileName() + ": " + line.strip());
    }
    return found;
  }

  private static void onlyTheWriter(Pattern pattern, int places) throws IOException {
    var hits = hits(pattern);
    assertEquals(
        List.of(), hits.stream().filter(hit -> !hit.startsWith(WRITER + ":")).toList());
    assertEquals(places, hits.size(), "where the writer does it: " + hits);
  }

  @Test
  void onlyTheWriterMakesAMovement() throws IOException {
    onlyTheWriter(CONSTRUCTS, 1);
  }

  @Test
  void onlyTheWriterChangesWhatIsOnHandOfALevelInOnePlaceAndOfALotInAnother()
      throws IOException {
    onlyTheWriter(SETS, 2);
  }

  @Test
  void onlyTheWriterSaysWhichLotAMovementIsOf() throws IOException {
    onlyTheWriter(NAMES_A_LOT, 1);
  }

  @Test
  void onlyTheWriterSaysWhichRunAMovementIsOf() throws IOException {
    onlyTheWriter(NAMES_A_RUN, 1);
  }

  @Test
  void onlyTheWriterSaysWhichReceiptAMovementIsOf() throws IOException {
    onlyTheWriter(NAMES_A_RECEIPT, 1);
  }

  @Test
  void onlyTheWriterSaysWhichTransferAMovementIsOf() throws IOException {
    onlyTheWriter(NAMES_A_TRANSFER, 1);
  }

  @Test
  void nothingUpdatesOrDeletesAMovementARunAReceiptOrATransfer() throws IOException {
    assertEquals(List.of(), hits(REWRITES));
  }

  @Test
  void theSearchesRecogniseWhatTheyLookFor() {
    for (String line :
        List.of(
            "level.onHand = after;",
            "\"UPDATE stock_level SET on_hand = 0\"",
            "lot.onHand = left;",
            "\"UPDATE stock_lot SET on_hand = 0\"",
            "\"update StockLot t set t.onHand = 0\"",
            "\"update StockLevel l set l.onHand = 0\""))
      assertTrue(SETS.matcher(line).find(), line);
    for (String line : List.of("if (level.onHand == null)", "public BigDecimal onHand;"))
      assertFalse(SETS.matcher(line).find(), line);
    assertTrue(NAMES_A_LOT.matcher("movement.lotId = lot.id;").find());
    assertFalse(NAMES_A_LOT.matcher("if (movement.lotId == lot.id)").find());
    assertTrue(NAMES_A_RUN.matcher("movement.productionRunId = run.id;").find());
    assertFalse(NAMES_A_RUN.matcher("public Long productionRunId;").find());
    assertTrue(NAMES_A_RECEIPT.matcher("movement.purchaseReceiptId = receipt.id;").find());
    assertFalse(NAMES_A_RECEIPT.matcher("public Long purchaseReceiptId;").find());
    assertTrue(NAMES_A_TRANSFER.matcher("movement.transferId = transfer.id;").find());
    assertFalse(NAMES_A_TRANSFER.matcher("public Long transferId;").find());
    for (String line :
        List.of(
            "\"UPDATE stock_transfer SET note = ''\"",
            "StockTransfer.deleteById(transfer.id);",
            "\"UPDATE stock_movement SET note = ''\"",
            "\"delete from StockMovement m\"",
            "\"TRUNCATE TABLE stock_movement\"",
            "StockMovement.deleteAll();",
            "\"UPDATE production_run SET produced = 0\"",
            "\"delete from ProductionRunLine l\"",
            "ProductionRun.deleteById(run.id);",
            "ProductionRunLine.update(\"used = 0\");",
            "\"UPDATE purchase_receipt SET reference = ''\"",
            "\"delete from PurchaseReceiptLine l\"",
            "PurchaseReceipt.deleteById(receipt.id);",
            "PurchaseReceiptLine.update(\"baseQuantity = 0\");",
            "StockMovement.update(\"note = ''\");"))
      assertTrue(REWRITES.matcher(line).find(), line);
    for (String line :
        List.of(
            "movement.persist();",
            "\"select m from StockMovement m\"",
            "ProductionRunLine.list(\"runId = ?1\", run.id)"))
      assertFalse(REWRITES.matcher(line).find(), line);
  }
}
