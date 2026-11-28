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
 * Scans the production sources for the ways time can be read or moved outside the injected clock.
 * Every read of the current time goes through the {@code Clock} that {@link Clocks} produces, so a
 * test can pin it; nothing in production can set it.
 */
class ClockUsageTest {
  private static final Path MAIN = Path.of("src/main/java");

  private static final String JAVA_TIME_TYPES =
      "Instant|LocalDate|LocalDateTime|LocalTime|ZonedDateTime|OffsetDateTime|OffsetTime|Year"
          + "|YearMonth|MonthDay";

  /** Any way to ask for the current time, or to build a clock, that is not the injected one. */
  private static final List<Pattern> STATIC_READS =
      List.of(
          // now() or now(zone) read the system clock; only now(clock) uses the injected one.
          Pattern.compile("\\b(" + JAVA_TIME_TYPES + ")\\.now\\((?!clock\\))"),
          Pattern.compile("\\bSystem\\.currentTimeMillis\\b"),
          Pattern.compile("\\bClock\\.(system\\w*|fixed|offset|tick\\w*)\\b"),
          Pattern.compile("\\bnew\\s+(java\\.util\\.)?Date\\(\\s*\\)"),
          Pattern.compile("\\bCalendar\\.getInstance\\b"),
          Pattern.compile("\\bTimes\\.now\\(\\s*\\)"),
          // A clock of our own, or a second producer, would be another way to move time.
          Pattern.compile("\\bextends\\s+(java\\.time\\.)?Clock\\b"),
          Pattern.compile("\\b(java\\.time\\.)?Clock\\s+\\w+\\s*\\([^)]*\\)\\s*\\{"));

  private static final Pattern NOW_WITHOUT_A_CLOCK =
      Pattern.compile("\\bstatic\\s+[\\w.<>]+\\s+now\\(\\s*\\)");

  private static final Pattern CLOCK_SETTER =
      Pattern.compile("\\bvoid\\s+(set|pin|freeze|advance|reset)\\w*\\(\\s*(Clock|Instant)\\b");

  private record Hit(Path file, int line, String text) {
    @Override
    public String toString() {
      return MAIN.relativize(file) + ":" + line + ": " + text.strip();
    }
  }

  private static List<Path> sources() throws IOException {
    try (Stream<Path> files = Files.walk(MAIN)) {
      return files.filter(f -> f.toString().endsWith(".java")).sorted().toList();
    }
  }

  private static List<Hit> hits(Pattern pattern, boolean includeClocks) throws IOException {
    List<Hit> found = new ArrayList<>();
    for (Path file : sources()) {
      if (!includeClocks && file.getFileName().toString().equals("Clocks.java")) continue;
      List<String> lines = Files.readAllLines(file);
      for (int i = 0; i < lines.size(); i++)
        if (pattern.matcher(lines.get(i)).find()) found.add(new Hit(file, i + 1, lines.get(i)));
    }
    return found;
  }

  @Test
  void noStaticTimeReadOutsideClocks() throws IOException {
    List<Hit> found = new ArrayList<>();
    for (Pattern read : STATIC_READS) found.addAll(hits(read, false));
    assertEquals(List.of(), found.stream().map(Hit::toString).sorted().toList());
  }

  @Test
  void timesHasNoNowWithoutAClock() throws IOException {
    assertEquals(
        List.of(), hits(NOW_WITHOUT_A_CLOCK, true).stream().map(Hit::toString).toList());
  }

  @Test
  void clocksProducesTheSystemClockAndNothingElse() throws IOException {
    String source = Files.readString(MAIN.resolve("ph/com/ridgewell/county/Clocks.java"));
    assertEquals(1, source.split("@Produces", -1).length - 1, "one producer");
    var producer = Pattern.compile("Clock\\s+clock\\(\\)\\s*\\{([^}]*)\\}").matcher(source);
    assertTrue(producer.find(), "Clocks has a method Clock clock()");
    assertEquals("return Clock.systemUTC();", producer.group(1).strip());
    assertEquals(
        1,
        hits(Pattern.compile("\\bClock\\.(system\\w*|fixed|offset|tick\\w*)\\b"), true).size(),
        "a Clock is built only in Clocks");
  }

  @Test
  void noProductionClassCanMoveTime() throws IOException {
    assertEquals(List.of(), hits(CLOCK_SETTER, true).stream().map(Hit::toString).toList());
  }
}
