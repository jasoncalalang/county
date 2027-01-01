package ph.com.ridgewell.county.mail;

import io.quarkus.mailer.Mail;
import io.quarkus.mailer.reactive.ReactiveMailer;
import io.vertx.ext.mail.MailMessage;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.NotificationLetters.Letter;
import ph.com.ridgewell.county.domain.NotificationRules;

/**
 * The deployment's way out for email (ADR 0028), which a deployment may be without. It calls a
 * server of somebody else's, so whoever uses it has no transaction open.
 */
@ApplicationScoped
public class Mailbox {
  @ConfigProperty(name = "county.mail.from")
  Optional<String> from;

  /** Whether the mailer of Quarkus keeps every email to itself, as in dev mode and the tests. */
  @ConfigProperty(name = "quarkus.mailer.mock")
  boolean mock;

  @Inject ReactiveMailer mailer;
  @Inject MailServer server;

  /** Whether email was set up on this server. */
  public boolean available() {
    return from.isPresent();
  }

  /**
   * Sends a letter to one address, as plain text, and returns once the server took it, or throws
   * {@link MailFailure}. Then it is over: what was given up is not delivered later, unless the
   * server had all of it and only its answer was late. What went wrong is dropped here, whatever it
   * is: it can name the address.
   */
  public void send(String to, Letter letter) {
    try {
      if (mock)
        mailer
            .send(Mail.withText(to, letter.subject(), letter.text()))
            .await()
            .atMost(NotificationRules.MAIL_DEADLINE);
      else
        server.take(
            new MailMessage()
                .setFrom(from.orElseThrow())
                .setTo(to)
                .setSubject(letter.subject())
                .setText(letter.text()));
    } catch (RuntimeException e) {
      throw new MailFailure();
    }
  }
}
