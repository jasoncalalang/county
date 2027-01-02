package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.transaction.Transactional;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.paymongo.PayMongoClient;

/** Who reads a secret, and who calls PayMongo (plan PI17, A-X2, T9, T14). */
class OnlineStructureTest {
  private static final Path MAIN = Path.of("src/main/java");

  private static List<Path> sources() throws IOException {
    try (Stream<Path> files = Files.walk(MAIN)) {
      return files.filter(f -> f.toString().endsWith(".java")).sorted().toList();
    }
  }

  private static String name(Path source) {
    return MAIN.relativize(source).toString().replace(".java", "").replaceAll("[/\\\\]", ".");
  }

  private static String simple(Path source) {
    return name(source).replaceFirst("ph\\.com\\.ridgewell\\.county\\.", "");
  }

  @Test
  void onlyTheBoxTheTwoClientsAndTheSignatureReadTheTextOfASecret() throws IOException {
    List<String> found = new ArrayList<>();
    for (Path source : sources())
      if (Files.readString(source).matches("(?s).*[.:]\\s*reveal\\b.*")) found.add(simple(source));
    assertEquals(
        List.of(
            "paymongo.PayMongoClient",
            "paymongo.PayMongoSignature",
            "persistence.SecretBox",
            "semaphore.SemaphoreClient"),
        found);
  }

  /** A lock or a connection of the pool would be held for as long as PayMongo takes. */
  @Test
  void noClassThatCallsPayMongoHasATransaction() throws Exception {
    noneHasATransaction(PayMongoClient.class, "OnlineCheckout", "OnlineChecks", "OnlineConnections");
  }

  /** These of the services are all that call this client, and none of them has a transaction. */
  static void noneHasATransaction(Class<?> client, String... services) throws Exception {
    List<String> callers = new ArrayList<>();
    List<String> transactional = new ArrayList<>();
    for (Path source : sources()) {
      Class<?> type =
          Class.forName(name(source), false, Thread.currentThread().getContextClassLoader());
      if (!injects(type, client)) continue;
      callers.add(simple(source));
      if (type.isAnnotationPresent(Transactional.class)) transactional.add(simple(source));
      for (Method method : type.getDeclaredMethods())
        if (method.isAnnotationPresent(Transactional.class))
          transactional.add(simple(source) + "." + method.getName());
    }
    assertEquals(Stream.of(services).map("persistence."::concat).toList(), callers);
    assertEquals(List.of(), transactional);
  }

  private static boolean injects(Class<?> type, Class<?> client) {
    return Arrays.stream(type.getDeclaredFields()).anyMatch(field -> field.getType() == client)
        || Arrays.stream(type.getDeclaredConstructors())
            .map(Constructor::getParameterTypes)
            .flatMap(Arrays::stream)
            .anyMatch(parameter -> parameter == client);
  }
}
