package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.transaction.Transactional;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.persistence.Notices;

/**
 * Telling members is a part of what its caller does (plan PI19, A-X1, T16): the caller's own
 * transaction, entities and time, no lock and no collaborator. So an event and its notification
 * cannot come apart, and an order path asks for no more than it did.
 */
class NotificationStructureTest {
  private static final Path SOURCE =
      Path.of("src/main/java/ph/com/ridgewell/county/persistence/Notices.java");

  @Test
  void noticesHasNoTransactionOfItsOwnAndNoCollaborator() {
    assertEquals(false, Notices.class.isAnnotationPresent(Transactional.class));
    assertEquals(
        List.of(),
        Arrays.stream(Notices.class.getDeclaredMethods())
            .filter(m -> m.isAnnotationPresent(Transactional.class))
            .map(Method::getName)
            .toList());
    assertEquals(
        List.of(),
        Arrays.stream(Notices.class.getDeclaredFields())
            .filter(f -> !f.isSynthetic())
            .map(Field::getName)
            .toList());
  }

  @Test
  void noticesAsksForNoLockAndReadsNothing() throws IOException {
    String source = Files.readString(SOURCE);
    assertEquals(
        List.of(),
        List.of("Lock", "PESSIMISTIC", "QuarkusTransaction", "find", "list(", "Query", "Clock")
            .stream()
            .filter(source::contains)
            .toList());
  }
}
