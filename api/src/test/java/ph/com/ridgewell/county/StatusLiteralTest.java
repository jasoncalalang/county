package ph.com.ridgewell.county;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.DiscrepancyRules;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.PurchaseRules;
import ph.com.ridgewell.county.domain.QuoteRules;
import ph.com.ridgewell.county.domain.ResellerStatus;

/**
 * Scans the persistence package for status and actor values written as text. Every status and
 * actor comes from its enum, as a query parameter or an entity default, and turns into the stored
 * text in one place.
 */
class StatusLiteralTest {
  private static final Path PERSISTENCE =
      Path.of("src/main/java/ph/com/ridgewell/county/persistence");
  private static final Path DOMAIN = Path.of("src/main/java/ph/com/ridgewell/county/domain");

  private static final String VALUES =
      "placed|confirmed|delivered|cancelled|draft|sent|accepted|declined|expired|open|approved"
          + "|invited|active|blocked|owner|reseller|ordered|closed";

  /** A status or actor value in single quotes (JPQL) or double quotes (Java). */
  private static final Pattern LITERAL = Pattern.compile("(['\"])(" + VALUES + ")\\1");

  /** Quoted words that are not statuses: a JPQL property, a table name, a named parameter, an input's field. */
  private static final List<Pattern> NOT_A_STATUS =
      List.of(
          Pattern.compile("Sort\\.\\w+\\(\"active\"\\)"),
          Pattern.compile("@Table\\(name = \"reseller\"\\)"),
          Pattern.compile("params\\.put\\(\"reseller\","),
          Pattern.compile("Refusal\\.field\\(\"active\","));

  private static List<Path> javaFiles(Path directory) throws IOException {
    try (Stream<Path> files = Files.list(directory)) {
      return files.filter(f -> f.toString().endsWith(".java")).sorted().toList();
    }
  }

  private static boolean allowed(String line, Matcher literal) {
    for (Pattern allowed : NOT_A_STATUS) {
      Matcher m = allowed.matcher(line);
      while (m.find()) if (m.start() <= literal.start() && literal.end() <= m.end()) return true;
    }
    return false;
  }

  @Test
  void noStatusOrActorValueIsWrittenAsTextInPersistence() throws IOException {
    List<String> found = new ArrayList<>();
    for (Path file : javaFiles(PERSISTENCE)) {
      List<String> lines = Files.readAllLines(file);
      for (int i = 0; i < lines.size(); i++) {
        Matcher literal = LITERAL.matcher(lines.get(i));
        while (literal.find())
          if (!allowed(lines.get(i), literal))
            found.add(file.getFileName() + ":" + (i + 1) + ": " + lines.get(i).strip());
      }
    }
    assertEquals(List.of(), found);
  }

  @Test
  void everyStatusAndActorEnumTurnsIntoItsStoredTextThroughWire() throws Exception {
    List<String> wrong = new ArrayList<>();
    for (Class<?> type :
        List.of(
            OrderRules.Status.class,
            OrderRules.Actor.class,
            QuoteRules.Status.class,
            QuoteRules.Actor.class,
            DiscrepancyRules.Status.class,
            PurchaseRules.Status.class,
            ResellerStatus.class))
      for (Object constant : type.getEnumConstants()) {
        String expected = ((Enum<?>) constant).name().toLowerCase(java.util.Locale.ROOT);
        try {
          Object text = type.getMethod("wire").invoke(constant);
          if (!expected.equals(text)) wrong.add(type.getName() + "." + constant + " -> " + text);
        } catch (NoSuchMethodException e) {
          wrong.add(type.getName() + " has no wire()");
          break;
        }
      }
    assertEquals(List.of(), wrong);
  }

  @Test
  void persistenceHasNoConversionOfItsOwn() throws IOException {
    List<String> found = new ArrayList<>();
    for (Path file : javaFiles(PERSISTENCE)) {
      String source = Files.readString(file);
      if (source.contains(".toLowerCase(")) found.add(file.getFileName() + " calls toLowerCase");
      if (Pattern.compile("\\bStored\\b").matcher(source).find())
        found.add(file.getFileName() + " mentions Stored");
    }
    assertEquals(List.of(), found);
  }

  @Test
  void theDomainDefinesTheEnumToTextConversionOnce() throws IOException {
    List<String> definitions = new ArrayList<>();
    for (Path file : javaFiles(DOMAIN)) {
      List<String> lines = Files.readAllLines(file);
      for (int i = 0; i < lines.size(); i++)
        if (lines.get(i).contains("toLowerCase("))
          definitions.add(file.getFileName() + ":" + (i + 1));
    }
    assertEquals(1, definitions.size(), "toLowerCase appears at " + definitions);
  }
}
