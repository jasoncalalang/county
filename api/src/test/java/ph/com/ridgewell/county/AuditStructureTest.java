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
 * S2 (plan PI6, A6): the audit log has one writer, and nothing in the production sources changes
 * or removes what it wrote. The database refuses it too; this keeps the code from trying.
 */
class AuditStructureTest {
  private static final Path MAIN = Path.of("src/main/java");
  private static final String WRITER = "persistence/AuditLog.java";

  private static final Pattern CONSTRUCTS = Pattern.compile("\\bnew\\s+Audit(Entry|Change)\\s*\\(");

  /** SQL, JPQL or Panache that updates, deletes or truncates an entry or a change. */
  private static final Pattern REWRITES =
      Pattern.compile(
          "(?i)\\b(update|delete\\s+from|truncate(\\s+table)?)\\s+audit_?(entry|change)\\b"
              + "|\\bAudit(Entry|Change)\\s*\\.\\s*(delete\\w*|update)\\s*\\(");

  private static List<Path> sources() throws IOException {
    try (Stream<Path> files = Files.walk(MAIN)) {
      return files.filter(f -> f.toString().endsWith(".java")).sorted().toList();
    }
  }

  private static List<String> hits(Pattern pattern) throws IOException {
    List<String> found = new ArrayList<>();
    for (Path file : sources()) {
      List<String> lines = Files.readAllLines(file);
      for (int i = 0; i < lines.size(); i++)
        if (pattern.matcher(lines.get(i)).find())
          found.add(MAIN.relativize(file).toString().replace('\\', '/').replaceFirst("^ph/com/ridgewell/county/", "") + ":" + (i + 1));
    }
    return found;
  }

  @Test
  void onlyTheWriterConstructsAnEntryOrAChange() throws IOException {
    List<String> outside =
        hits(CONSTRUCTS).stream().filter(hit -> !hit.startsWith(WRITER + ":")).toList();
    assertEquals(List.of(), outside);
    assertEquals(2, hits(CONSTRUCTS).size(), "the writer builds one entry and its changes");
  }

  @Test
  void nothingInTheProductionSourcesUpdatesOrDeletesAnEntryOrAChange() throws IOException {
    assertEquals(List.of(), hits(REWRITES));
  }

  @Test
  void theSearchRecognisesTheWaysToRewriteTheLog() {
    for (String line :
        List.of(
            "\"UPDATE audit_entry SET action = ?1\"",
            "\"delete from audit_change where entry_id = ?1\"",
            "\"DELETE  FROM audit_entry\"",
            "\"TRUNCATE audit_change\"",
            "\"truncate table audit_entry\"",
            "\"update AuditEntry e set e.action = :a\"",
            "\"delete from AuditChange c\"",
            "AuditEntry.delete(\"tenantId\", tenant);",
            "AuditChange.deleteAll();",
            "AuditEntry.update(\"action = ?1\", text);"))
      assertTrue(REWRITES.matcher(line).find(), line);
    for (String line :
        List.of(
            "\"INSERT INTO audit_entry(tenant_id) VALUES (?)\"",
            "\"SELECT id FROM audit_change\"",
            "entry.persist();",
            "AuditEntry.flush();"))
      assertFalse(REWRITES.matcher(line).find(), line);
  }
}
