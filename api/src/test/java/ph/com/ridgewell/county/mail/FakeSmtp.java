package ph.com.ridgewell.county.mail;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A mail server on a free port of this machine, in place of the mailer's own mock, that fails in the
 * ways a real one does: it is down, it never says a word, or it has no TLS. It takes no email.
 */
public final class FakeSmtp implements QuarkusTestResourceLifecycleManager {
  private final List<String> told = new CopyOnWriteArrayList<>();
  private volatile ServerSocket server;
  private int port;

  /** It is down at first. Whoever it might let in has a password, made at random. */
  @Override
  public Map<String, String> start() {
    port = open(0);
    down();
    return Map.of(
        "quarkus.mailer.mock", "false",
        "quarkus.mailer.host", "127.0.0.1",
        "quarkus.mailer.port", Integer.toString(port),
        "quarkus.mailer.username", "county",
        "quarkus.mailer.password", UUID.randomUUID().toString());
  }

  @Override
  public void inject(TestInjector injector) {
    injector.injectIntoFields(this, new TestInjector.MatchesType(FakeSmtp.class));
  }

  @Override
  public void stop() {
    down();
  }

  /** Nothing listens. */
  public void down() {
    try {
      server.close();
    } catch (IOException e) {
      throw new IllegalStateException("Cannot close the fake mail server", e);
    }
    told.clear();
  }

  /** It takes connections and says nothing. */
  public void silent() {
    open(port);
  }

  /** It greets, lets anybody in and takes whatever it is told, and does not offer STARTTLS. */
  public void withoutTls() {
    open(port);
    var listening = server;
    Thread.ofVirtual()
        .start(
            () -> {
              while (!listening.isClosed()) {
                try (Socket socket = listening.accept()) {
                  talk(socket);
                } catch (IOException e) {
                  // The client or the test hung up.
                }
              }
            });
  }

  /** Every line it was told since it was last down. */
  public List<String> told() {
    return List.copyOf(told);
  }

  private int open(int on) {
    try {
      server = new ServerSocket(on, 50, InetAddress.getByName("127.0.0.1"));
      return server.getLocalPort();
    } catch (IOException e) {
      throw new IllegalStateException("Cannot open the fake mail server", e);
    }
  }

  private void talk(Socket socket) throws IOException {
    var in =
        new BufferedReader(
            new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
    say(socket, "220 mail.example.test");
    boolean letter = false;
    for (String line = in.readLine(); line != null; line = in.readLine()) {
      told.add(line);
      if (letter && !line.equals(".")) continue;
      letter = line.equals("DATA");
      if (line.startsWith("EHLO")) say(socket, "250-mail.example.test\r\n250 AUTH PLAIN");
      else if (line.startsWith("AUTH")) say(socket, "235 in");
      else say(socket, letter ? "354 go on" : "250 done");
    }
  }

  private static void say(Socket socket, String line) throws IOException {
    socket.getOutputStream().write((line + "\r\n").getBytes(StandardCharsets.US_ASCII));
  }
}
