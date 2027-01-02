package ph.com.ridgewell.county.mail;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.vertx.core.AbstractVerticle;
import io.vertx.ext.mail.MailConfig;
import io.vertx.ext.mail.MailMessage;
import io.vertx.ext.mail.StartTLSOptions;
import io.vertx.mutiny.core.Vertx;
import io.vertx.mutiny.ext.mail.MailClient;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.NotificationRules;

/**
 * The deployment's mail server. Each email has a connection of its own, which is gone once {@link
 * #take} returns or throws. With the client of Quarkus an email that was given up kept its
 * connection, and went out when the server came to it.
 */
@ApplicationScoped
class MailServer {
  @Inject Vertx vertx;

  @ConfigProperty(name = "quarkus.mailer.host")
  String host;

  @ConfigProperty(name = "quarkus.mailer.port")
  int port;

  @ConfigProperty(name = "quarkus.mailer.username")
  Optional<String> username;

  @ConfigProperty(name = "quarkus.mailer.password")
  Optional<String> password;

  /** Returns once the server took the email, and throws if it did not within the deadline. */
  void take(MailMessage email) {
    var connection = new Connection(config());
    String id = inTime(vertx.deployVerticle(connection));
    try {
      inTime(connection.client.sendMail(email));
    } finally {
      inTime(vertx.undeploy(id));
    }
  }

  private static <T> T inTime(Uni<T> step) {
    return step.await().atMost(NotificationRules.MAIL_DEADLINE);
  }

  /**
   * TLS is not a choice, and the certificate has to be of this host. The client checks the host's
   * name only if it finds no algorithm set for it, and then sets one in what it was given: so none
   * is set here, and each client gets a configuration of its own.
   */
  private MailConfig config() {
    var config = new MailConfig(host, port).setStarttls(StartTLSOptions.REQUIRED);
    username.ifPresent(config::setUsername);
    password.ifPresent(config::setPassword);
    return config.setKeepAlive(false);
  }

  /** Vert.x hangs up on whatever a verticle opened when it ends, in the middle of a word too. */
  private static final class Connection extends AbstractVerticle {
    private final MailConfig config;
    private volatile MailClient client;

    Connection(MailConfig config) {
      this.config = config;
    }

    @Override
    public void start() {
      client = MailClient.create(vertx, config);
    }

    /** Vert.x lists the client until it is closed, which can take as long as the server likes. */
    @Override
    public void stop() {
      client.closeAndForget();
    }
  }
}
