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
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.mail.Mailbox;
import ph.com.ridgewell.county.persistence.DispatchTimer;
import ph.com.ridgewell.county.persistence.EmailOutbox;
import ph.com.ridgewell.county.persistence.EmailRound;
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

  /**
   * B-X1, T20: a server of somebody else's can take ten seconds over an email. Whatever calls one
   * holds no transaction meanwhile, and those that have one are never given the mailer's client.
   */
  @Test
  void whatCallsTheMailServerHasNoTransactionAndWhatHasOneDoesNotCallIt() {
    for (Class<?> calls : List.of(DispatchTimer.class, EmailRound.class, Mailbox.class))
      assertEquals(
          List.of(),
          Stream.concat(Stream.of(calls), Arrays.stream(calls.getDeclaredMethods()))
              .filter(each -> each.isAnnotationPresent(Transactional.class))
              .toList(),
          calls.getSimpleName());
    assertEquals(
        List.of(),
        Arrays.stream(EmailOutbox.class.getDeclaredFields())
            .filter(field -> field.getType() == Mailbox.class)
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
