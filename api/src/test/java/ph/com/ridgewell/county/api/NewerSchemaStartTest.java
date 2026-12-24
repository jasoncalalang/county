package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;

/**
 * ADR 0009: {@code helm rollback} is safe, so the previous release must start on a schema that a
 * newer release has already migrated. Each test runs the two checks the start runs, in its order:
 * the application's own Flyway migrates, then Hibernate validates. H3, plan {@code
 * docs/superpowers/plans/2026-12-23-rollback-starts.md}.
 */
@QuarkusTest
class NewerSchemaStartTest {
  private static final String NEWER = "9999";
  private static final String MISSING = "0.5";

  @Inject Flyway flyway;
  @Inject AgroalDataSource source;
  @Inject SessionFactory sessions;

  @Test
  void anOlderReleaseStartsOnASchemaWithANewerMigration() throws Exception {
    try (Connection c = source.getConnection()) {
      try {
        seedANewerRelease(c);
        var result = assertDoesNotThrow(() -> flyway.migrate());
        assertEquals(0, result.migrationsExecuted);
        assertDoesNotThrow(() -> sessions.getSchemaManager().validateMappedObjects());
      } finally {
        undo(c);
      }
    }
  }

  @Test
  void aMigrationMissingBelowTheNewestStillStopsTheStart() throws Exception {
    try (Connection c = source.getConnection()) {
      try {
        seedANewerRelease(c);
        recordMigration(c, MISSING);
        var refusal = assertThrows(FlywayValidateException.class, () -> flyway.migrate());
        assertTrue(
            refusal.getMessage().contains("Detected applied migration not resolved locally: 0.5"),
            refusal.getMessage());
      } finally {
        undo(c);
      }
    }
  }

  @Test
  void aChangedChecksumStillStopsTheStart() throws Exception {
    try (Connection c = source.getConnection()) {
      int original =
          ((Number)
                  TestSql.one(
                          c, "SELECT checksum FROM flyway_schema_history WHERE version = ?", "1")
                      .get("checksum"))
              .intValue();
      try {
        seedANewerRelease(c);
        TestSql.execute(
            c,
            "UPDATE flyway_schema_history SET checksum = ? WHERE version = ?",
            original ^ 1,
            "1");
        var refusal = assertThrows(FlywayValidateException.class, () -> flyway.migrate());
        assertTrue(
            refusal.getMessage().contains("checksum mismatch for migration version 1"),
            refusal.getMessage());
      } finally {
        TestSql.execute(
            c, "UPDATE flyway_schema_history SET checksum = ? WHERE version = ?", original, "1");
        undo(c);
      }
    }
  }

  @Test
  void theStartWarnsWithTheSchemaAndVersionsOnly() throws Exception {
    List<LogRecord> captured = new ArrayList<>();
    Handler handler = keepingRecordsIn(captured);
    try (Connection c = source.getConnection()) {
      try {
        seedANewerRelease(c);
        Logger.getLogger("").addHandler(handler);
        try {
          assertDoesNotThrow(() -> flyway.migrate());
        } finally {
          Logger.getLogger("").removeHandler(handler);
        }
      } finally {
        undo(c);
      }
    }

    List<LogRecord> records;
    synchronized (captured) {
      records = List.copyOf(captured);
    }
    var warnings =
        records.stream()
            .filter(r -> text(r).contains("newer than the latest available migration"))
            .toList();
    assertEquals(
        1, warnings.size(), records.stream().map(NewerSchemaStartTest::text).toList().toString());
    var warning = warnings.getFirst();
    assertEquals(Level.WARNING.intValue(), warning.getLevel().intValue());
    assertTrue(warning.getLoggerName().startsWith("org.flywaydb."), warning.getLoggerName());
    assertTrue(text(warning).contains("(" + NEWER + ")"), text(warning));
    var leaks =
        records.stream()
            .map(NewerSchemaStartTest::text)
            .filter(t -> t.contains("h3 marker") || t.contains("h3_marker"))
            .toList();
    assertEquals(List.of(), leaks, "the history row reached the log");
  }

  /** What a newer release leaves behind: its history row and what ADR 0009 rule 2 lets it add. */
  private static void seedANewerRelease(Connection c) throws Exception {
    recordMigration(c, NEWER);
    TestSql.execute(c, "ALTER TABLE app_user ADD COLUMN h3_newer_column text");
    TestSql.execute(c, "CREATE TABLE h3_newer_table (id bigint PRIMARY KEY)");
  }

  private static void recordMigration(Connection c, String version) throws Exception {
    TestSql.execute(
        c,
        "INSERT INTO flyway_schema_history (installed_rank, version, description, type, script,"
            + " checksum, installed_by, execution_time, success)"
            + " SELECT max(installed_rank) + 1, ?, ?, ?, ?, ?, ?, ?, ? FROM flyway_schema_history",
        version,
        "h3 marker description",
        "SQL",
        "V" + version.replace('.', '_') + "__h3_marker_script.sql",
        0,
        "h3_marker_role",
        0,
        true);
  }

  private static void undo(Connection c) throws Exception {
    TestSql.execute(c, "DROP TABLE IF EXISTS h3_newer_table");
    TestSql.execute(c, "ALTER TABLE app_user DROP COLUMN IF EXISTS h3_newer_column");
    TestSql.execute(
        c, "DELETE FROM flyway_schema_history WHERE version IN (?, ?)", NEWER, MISSING);
  }

  private static Handler keepingRecordsIn(List<LogRecord> captured) {
    return new Handler() {
      @Override
      public void publish(LogRecord record) {
        synchronized (captured) {
          captured.add(record);
        }
      }

      @Override
      public void flush() {}

      @Override
      public void close() {}
    };
  }

  private static String text(LogRecord record) {
    String message = String.valueOf(record.getMessage());
    if (record.getParameters() != null) message += " " + Arrays.toString(record.getParameters());
    return message;
  }
}
