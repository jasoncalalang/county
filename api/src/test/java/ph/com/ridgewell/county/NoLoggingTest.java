package ph.com.ridgewell.county;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * The production sources write no log line and print nothing (plan PI4, threat A8). Search text,
 * cursors, mobile numbers and order links reach the application in request addresses and bodies;
 * with no logger in {@code src/main}, none of them can end in a log from this code. Framework logs
 * are limited in {@code application.properties}.
 */
class NoLoggingTest {
  private static final Path MAIN = Path.of("src/main/java");

  private static final Pattern LOGGING =
      Pattern.compile(
          "\\bLogger\\b|\\bLoggerFactory\\b|\\bLog\\.\\w+\\(|\\bio\\.quarkus\\.logging\\b"
              + "|\\bjava\\.util\\.logging\\b|\\borg\\.jboss\\.logging\\b|\\borg\\.slf4j\\b"
              + "|\\bSystem\\.(out|err)\\b|\\bprintStackTrace\\b");

  @Test
  void noFileUnderSrcMainNamesALoggerOrPrints() throws IOException {
    List<String> found = new ArrayList<>();
    try (Stream<Path> files = Files.walk(MAIN)) {
      for (Path file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList()) {
        List<String> lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++)
          if (LOGGING.matcher(lines.get(i)).find())
            found.add(MAIN.relativize(file) + ":" + (i + 1) + ": " + lines.get(i).strip());
      }
    }
    assertEquals(List.of(), found);
  }

  @Test
  void theSearchRecognisesTheUsualWaysToLog() {
    for (String line :
        List.of(
            "private static final Logger LOG = Logger.getLogger(Orders.class);",
            "import io.quarkus.logging.Log;",
            "Log.info(\"placed\");",
            "import org.jboss.logging.Logger;",
            "private static final org.slf4j.Logger log = LoggerFactory.getLogger(X.class);",
            "java.util.logging.Logger.getLogger(\"x\").info(m);",
            "System.out.println(token);",
            "System.err.println(e);",
            "e.printStackTrace();"))
      assertTrue(LOGGING.matcher(line).find(), line);
    for (String line :
        List.of(
            "/** Bearer secret in the reseller's order link. Never log it. */",
            "String catalog = \"Logistics\";",
            "var blog = new Blog();"))
      assertTrue(!LOGGING.matcher(line).find(), line);
  }
}
