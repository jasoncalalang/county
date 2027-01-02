package ph.com.ridgewell.county;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.persistence.DispatchLog;
import ph.com.ridgewell.county.persistence.OnlineLog;

/**
 * The production sources print nothing, and two of them log (plan PI4, threat A8; plan PI17, 3.8;
 * plan PI19, B-G1). Search text, cursors, mobile numbers, order links and keys reach the application
 * in request addresses and bodies; with two loggers in {@code src/main}, whose methods take only
 * numbers and enums, none of them can end in a log from this code. Framework logs are limited in
 * {@code application.properties}.
 */
class NoLoggingTest {
  private static final Path MAIN = Path.of("src/main/java");

  private static final Pattern LOGGING =
      Pattern.compile(
          "\\bLogger\\b|\\bLoggerFactory\\b|\\bLog\\.\\w+\\(|\\bio\\.quarkus\\.logging\\b"
              + "|\\bjava\\.util\\.logging\\b|\\borg\\.jboss\\.logging\\b|\\borg\\.slf4j\\b"
              + "|\\bSystem\\.(out|err)\\b|\\bprintStackTrace\\b");

  private static final Pattern PRINTING =
      Pattern.compile("\\bSystem\\.(out|err)\\b|\\bprintStackTrace\\b");

  /** The files with a line this matches, each once. */
  private static List<String> files(Pattern pattern) throws IOException {
    List<String> found = new ArrayList<>();
    try (Stream<Path> files = Files.walk(MAIN)) {
      for (Path file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList())
        if (Files.readAllLines(file).stream().anyMatch(line -> pattern.matcher(line).find()))
          found.add(MAIN.relativize(file).toString().replace('\\', '/'));
    }
    return found;
  }

  @Test
  void twoFilesUnderSrcMainNameALoggerAndNonePrints() throws IOException {
    assertEquals(
        List.of(
            "ph/com/ridgewell/county/persistence/DispatchLog.java",
            "ph/com/ridgewell/county/persistence/OnlineLog.java"),
        files(LOGGING));
    assertEquals(List.of(), files(PRINTING));
  }

  @Test
  void thoseThatLogTakeOnlyNumbersAndEnums() {
    List<String> found = new ArrayList<>();
    for (Class<?> logs : List.of(DispatchLog.class, OnlineLog.class)) {
      int methods = 0;
      for (Method method : logs.getDeclaredMethods()) {
        if (method.isSynthetic()) continue;
        methods++;
        for (Class<?> type : method.getParameterTypes())
          if (type != long.class && type != int.class && !type.isEnum())
            found.add(logs.getSimpleName() + "." + method.getName() + " takes " + type.getName());
      }
      assertTrue(methods > 0, logs.getSimpleName() + " has no method");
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
