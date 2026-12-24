package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.sql.DataSource;

/**
 * A schema of its own with the migrations up to one of them, so a test can put rows there and then
 * run that migration over them. The suite's schema is migrated while it is empty and never shows a
 * missing backfill. Everything happens in one transaction, which {@link #close} rolls back, unless
 * {@link #commit} is called so that another connection can write while the migration runs.
 */
final class MigrationScratch implements AutoCloseable {
  private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");
  private static final Pattern FILE = Pattern.compile("V(\\d+)__(\\w+)\\.sql");

  private final Connection connection;
  private final String schema;
  private final Path migration;
  private boolean committed;

  private MigrationScratch(Connection connection, String schema, Path migration) {
    this.connection = connection;
    this.schema = schema;
    this.migration = migration;
  }

  /** A new schema with every migration before the one described so, as {@code units} for its file. */
  static MigrationScratch before(DataSource source, String description)
      throws SQLException, IOException {
    List<Path> earlier = new java.util.ArrayList<>();
    Path wanted = null;
    for (Path file : files().values()) {
      if (file.getFileName().toString().endsWith("__" + description + ".sql")) {
        wanted = file;
        break;
      }
      earlier.add(file);
    }
    assertNotNull(wanted, "there is no migration named " + description);
    Connection c = source.getConnection();
    try {
      c.setAutoCommit(false);
      String schema = "migration_" + UUID.randomUUID().toString().replace("-", "");
      TestSql.execute(c, "CREATE SCHEMA " + schema);
      enter(c, schema);
      for (Path file : earlier) run(c, file);
      return new MigrationScratch(c, schema, wanted);
    } catch (SQLException | IOException | RuntimeException e) {
      undo(c);
      throw e;
    }
  }

  /** The connection whose rows the migration will meet, before and after {@link #migrate}. */
  Connection connection() {
    return connection;
  }

  /** Commits what is there, for {@link #join}; {@link #close} then drops the schema. */
  void commit() throws SQLException {
    connection.commit();
    committed = true;
    enter(connection, schema);
  }

  /** Puts another connection's open transaction in this schema. */
  void join(Connection other) throws SQLException {
    enter(other, schema);
  }

  private static void enter(Connection c, String schema) throws SQLException {
    TestSql.execute(c, "SET LOCAL search_path TO " + schema);
  }

  /** Runs the migration over what is there. */
  void migrate() throws SQLException, IOException {
    run(connection, migration);
  }

  @Override
  public void close() throws SQLException {
    try (connection) {
      connection.rollback();
      if (committed) {
        TestSql.execute(connection, "DROP SCHEMA " + schema + " CASCADE");
        connection.commit();
      }
    }
  }

  private static void undo(Connection c) throws SQLException {
    try (c) {
      c.rollback();
    }
  }

  private static void run(Connection c, Path file) throws SQLException, IOException {
    try (var s = c.createStatement()) {
      s.execute(Files.readString(file));
    }
  }

  /** The migration files by version, as Flyway orders them. */
  private static SortedMap<Integer, Path> files() throws IOException {
    SortedMap<Integer, Path> files = new TreeMap<>();
    try (Stream<Path> found = Files.list(MIGRATIONS)) {
      for (Path file : found.toList()) {
        var name = FILE.matcher(file.getFileName().toString());
        if (name.matches()) files.put(Integer.valueOf(name.group(1)), file);
      }
    }
    return files;
  }
}
