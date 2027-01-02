package ph.com.ridgewell.county;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.api.Views;

/**
 * Packages depend downward only: {@code api} to {@code persistence} to {@code domain}. Scans the
 * production sources, as {@link ClockUsageTest} does, and lists every offending line, so the
 * cycle between {@code api} and {@code persistence} cannot come back.
 */
class PackageDependencyTest {
  private static final Path MAIN = Path.of("src/main/java");
  private static final Path BASE = MAIN.resolve("ph/com/ridgewell/county");

  private static List<Path> sources(Path directory) throws IOException {
    try (Stream<Path> files = Files.walk(directory)) {
      return files.filter(f -> f.toString().endsWith(".java")).sorted().toList();
    }
  }

  private static List<String> hits(Path directory, Pattern pattern) throws IOException {
    List<String> found = new ArrayList<>();
    for (Path file : sources(directory)) {
      List<String> lines = Files.readAllLines(file);
      for (int i = 0; i < lines.size(); i++)
        if (pattern.matcher(lines.get(i)).find())
          found.add(MAIN.relativize(file) + ":" + (i + 1) + ": " + lines.get(i).strip());
    }
    return found;
  }

  @Test
  void persistenceAndDomainDoNotUseTheApiPackage() throws IOException {
    Pattern api = Pattern.compile("\\bph\\.com\\.ridgewell\\.county\\.api\\b");
    List<String> found = new ArrayList<>();
    found.addAll(hits(BASE.resolve("persistence"), api));
    found.addAll(hits(BASE.resolve("domain"), api));
    assertEquals(List.of(), found);
  }

  @Test
  void theDomainIsPlainJava() throws IOException {
    Pattern outward =
        Pattern.compile("\\b(ph\\.com\\.ridgewell\\.county\\.persistence|jakarta|io\\.quarkus)\\.");
    assertEquals(List.of(), hits(BASE.resolve("domain"), outward));
  }

  // Plan PI17, A-X2
  @Test
  void payMongoKnowsOnlyTheDomainAndOnlyTheServicesKnowPayMongo() throws IOException {
    Pattern above = Pattern.compile("\\bph\\.com\\.ridgewell\\.county\\.(api|persistence)\\b");
    assertEquals(List.of(), hits(BASE.resolve("paymongo"), above));
    Pattern payMongo = Pattern.compile("\\bph\\.com\\.ridgewell\\.county\\.paymongo\\b");
    assertEquals(List.of(), hits(BASE.resolve("domain"), payMongo));
    assertEquals(List.of(), hits(BASE.resolve("api"), payMongo));
  }

  // Plan PI19, 3.5: what every client of another company's service uses, and nothing of county's.
  @Test
  void outboundKnowsNothingOfCountyAndHasTheBoundOnAnAnswer() throws IOException {
    Path outbound = BASE.resolve("outbound");
    assertTrue(Files.exists(outbound.resolve("BoundedBody.java")), "outbound has no BoundedBody");
    assertEquals(
        List.of(),
        hits(outbound, Pattern.compile("\\bph\\.com\\.ridgewell\\.county\\.(?!outbound;)")));
  }

  // Plan PI19, B-X1
  @Test
  void mailKnowsOnlyTheDomainOnlyTheServicesKnowItAndOnlyTwoOfItKnowTheMailer()
      throws IOException {
    Pattern county = Pattern.compile("\\bph\\.com\\.ridgewell\\.county\\.(?!domain\\b|mail;)");
    assertEquals(List.of(), hits(BASE.resolve("mail"), county));
    Pattern mail = Pattern.compile("\\bph\\.com\\.ridgewell\\.county\\.mail\\b");
    for (String other : List.of("domain", "api", "paymongo"))
      assertEquals(List.of(), hits(BASE.resolve(other), mail));
    assertEquals(List.of(), hits(BASE.resolve("mail"), Pattern.compile("\\bTransactional\\b")));
    Pattern mailer = Pattern.compile("\\bio\\.(quarkus\\.mailer|vertx(\\.mutiny)?\\.ext\\.mail)\\b");
    var naming =
        hits(MAIN, mailer).stream()
            .map(hit -> hit.substring(0, hit.indexOf(':')))
            .distinct()
            .sorted();
    assertEquals(
        Stream.of("mail/MailServer.java", "mail/Mailbox.java")
            .map(file -> MAIN.relativize(BASE.resolve(file)).toString())
            .toList(),
        naming.toList());
  }

  // Plan PI19, C-X1
  @Test
  void semaphoreKnowsOnlyTheDomainAndOutboundAndOnlyTheServicesKnowIt() throws IOException {
    Pattern county =
        Pattern.compile(
            "\\bph\\.com\\.ridgewell\\.county\\.(?!(domain|outbound)\\b|semaphore(;|\\.SemaphoreFailure))");
    assertEquals(List.of(), hits(BASE.resolve("semaphore"), county));
    Pattern semaphore = Pattern.compile("\\bph\\.com\\.ridgewell\\.county\\.semaphore\\b");
    for (String other : List.of("domain", "api", "mail", "outbound", "paymongo"))
      assertEquals(List.of(), hits(BASE.resolve(other), semaphore));
  }

  @Test
  void noServiceLooksUpTheTenantThroughAStatic() throws IOException {
    assertEquals(List.of(), hits(MAIN, Pattern.compile("\\bOwners\\.tenant\\(")));
  }

  @Test
  void persistenceKnowsNoHttpTypes() throws IOException {
    assertEquals(
        List.of(),
        hits(
            BASE.resolve("persistence"),
            Pattern.compile("\\bResponse\\b|\\bWebApplicationException\\b")));
  }

  private static Class<?> results() {
    try {
      return Class.forName("ph.com.ridgewell.county.domain.Results");
    } catch (ClassNotFoundException e) {
      return null;
    }
  }

  private static List<Class<?>> records(Class<?> holder) {
    return Arrays.stream(holder.getDeclaredClasses()).filter(Class::isRecord).toList();
  }

  private static List<String> components(Class<?> record) {
    return Arrays.stream(record.getRecordComponents()).map(RecordComponent::getName).toList();
  }

  @Test
  void everyViewHasAResultOfTheSameNameAndComponents() {
    Class<?> results = results();
    assertTrue(results != null, "domain/Results does not exist");
    List<Class<?>> views = records(Views.class);
    assertFalse(views.isEmpty(), "Views has no records");
    List<String> mismatches = new ArrayList<>();
    for (Class<?> view : views) {
      Class<?> result =
          records(results).stream()
              .filter(r -> r.getSimpleName().equals(view.getSimpleName()))
              .findFirst()
              .orElse(null);
      if (result == null) mismatches.add("Results." + view.getSimpleName() + " is missing");
      else if (!components(view).equals(components(result)))
        mismatches.add(
            "Results."
                + view.getSimpleName()
                + " has "
                + components(result)
                + ", Views has "
                + components(view));
    }
    // One for one: a result with no view could carry a field the wire contract never showed.
    List<String> viewNames = views.stream().map(Class::getSimpleName).toList();
    for (Class<?> result : records(results))
      if (!viewNames.contains(result.getSimpleName()))
        mismatches.add("Results." + result.getSimpleName() + " has no view");
    assertEquals(List.of(), mismatches);
  }

  /**
   * Plan PI8, G1: what a downloaded file is built from. A tenant, a reseller's token or order link
   * must never be a column, so no row record may carry one.
   */
  @Test
  void noReportRowCarriesATenantATokenOrALink() {
    Class<?> rows;
    try {
      rows = Class.forName("ph.com.ridgewell.county.domain.ReportRows");
    } catch (ClassNotFoundException e) {
      rows = null;
    }
    assertTrue(rows != null, "domain/ReportRows does not exist");
    assertFalse(records(rows).isEmpty(), "domain/ReportRows has no records");
    List<String> offenders = new ArrayList<>();
    for (Class<?> row : records(rows))
      for (String component : components(row)) {
        String name = component.toLowerCase(java.util.Locale.ROOT);
        if (name.contains("tenant") || name.contains("token") || name.contains("link"))
          offenders.add(row.getSimpleName() + "." + component);
      }
    assertEquals(List.of(), offenders);
  }

  @Test
  void noResultCarriesATenantId() {
    Class<?> results = results();
    assertTrue(results != null, "domain/Results does not exist");
    assertFalse(records(results).isEmpty(), "domain/Results has no records");
    List<String> offenders = new ArrayList<>();
    for (Class<?> result : records(results))
      if (components(result).contains("tenantId")) offenders.add(result.getSimpleName());
    assertEquals(List.of(), offenders);
  }
}
