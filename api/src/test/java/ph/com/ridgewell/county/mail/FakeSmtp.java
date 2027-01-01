package ph.com.ridgewell.county.mail;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * A mail server on a free port of this machine, in place of the mailer's own mock. It takes email
 * over STARTTLS as a real one does, and fails in the ways a real one does: it is down, it never
 * says a word, it is slow, it has no TLS, or its certificate is not its own.
 */
public final class FakeSmtp implements QuarkusTestResourceLifecycleManager {
  private static final String USER = "county";
  private static final String FOR = "RCPT TO:<";

  private final String password = UUID.randomUUID().toString();
  private final List<String> told = new CopyOnWriteArrayList<>();
  private final List<Taken> taken = new CopyOnWriteArrayList<>();
  private final Set<Socket> open = ConcurrentHashMap.newKeySet();
  private TestCertificates certificates;
  private volatile ServerSocket server;
  private volatile Manner manner;
  private volatile CountDownLatch slow = new CountDownLatch(0);
  private int port;

  /** An email it took: whom it was for, and its lines as they came. */
  public record Taken(String to, List<String> lines) {}

  /** What is said on a connection, from the greeting on. */
  private interface Manner {
    void talk(Socket socket) throws IOException, InterruptedException;
  }

  /** It is down at first. Whoever it lets in has a password, made at random. */
  @Override
  public Map<String, String> start() {
    certificates = TestCertificates.make();
    port = listen(0);
    down();
    return Map.of(
        "quarkus.mailer.mock", "false",
        "quarkus.mailer.host", "127.0.0.1",
        "quarkus.mailer.port", Integer.toString(port),
        "quarkus.mailer.username", USER,
        "quarkus.mailer.password", password);
  }

  @Override
  public void inject(TestInjector injector) {
    injector.injectIntoFields(this, new TestInjector.MatchesType(FakeSmtp.class));
  }

  @Override
  public void stop() {
    down();
    certificates.forget();
  }

  /** Nothing listens, and whoever was connected is hung up on. */
  public void down() {
    hurry();
    try {
      server.close();
      for (Socket socket : open) socket.close();
    } catch (IOException e) {
      throw new IllegalStateException("Cannot close the fake mail server", e);
    }
    told.clear();
    taken.clear();
  }

  /** It takes connections and says nothing. */
  public void silent() {
    up(socket -> socket.getInputStream().read());
  }

  /** It greets, lets anybody in and takes whatever it is told, and does not offer STARTTLS. */
  public void withoutTls() {
    up(socket -> new Talk(socket, null).run());
  }

  /** It takes email, over STARTTLS and from who has the password. */
  public void takes() {
    up(socket -> new Talk(socket, certificates.ofThisHost()).run());
  }

  /** The same, but it waits this long before each thing it says, until it is to hurry. */
  public void slow(Duration pause) {
    slow = new CountDownLatch(1);
    var until = slow;
    up(
        socket -> {
          var talk = new Talk(socket, certificates.ofThisHost());
          talk.pause = () -> until.await(pause.toMillis(), TimeUnit.MILLISECONDS);
          talk.run();
        });
  }

  /** It is slow no more, and goes on with whoever is still there. */
  public void hurry() {
    slow.countDown();
  }

  /** Waits until nobody is connected or it took an email, for five seconds at most. */
  public void settle() throws InterruptedException {
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (!open.isEmpty() && taken.isEmpty() && System.nanoTime() < until) Thread.sleep(20);
  }

  /** How many are connected. */
  public int connected() {
    return open.size();
  }

  /** The same, with a certificate that is trusted and is another host's. */
  public void ofAnotherHost() {
    up(socket -> new Talk(socket, certificates.ofAnotherHost()).run());
  }

  /** The same, with a certificate for this host from nobody this machine trusts. */
  public void ofNobodyTrusted() {
    up(socket -> new Talk(socket, certificates.ofNobodyTrusted()).run());
  }

  /** Every line it was told since it was last down. */
  public List<String> told() {
    return List.copyOf(told);
  }

  /** Every email it took since it was last down. */
  public List<Taken> taken() {
    return List.copyOf(taken);
  }

  /** From now on it is like this to who connects; who is connected already is treated as before. */
  private void up(Manner next) {
    manner = next;
    if (!server.isClosed()) return;
    listen(port);
    var listening = server;
    Thread.ofVirtual()
        .start(
            () -> {
              while (!listening.isClosed()) {
                try {
                  answer(listening.accept());
                } catch (IOException e) {
                  // It is down.
                }
              }
            });
  }

  private void answer(Socket socket) {
    open.add(socket);
    var like = manner;
    Thread.ofVirtual()
        .start(
            () -> {
              try (socket) {
                like.talk(socket);
              } catch (IOException | InterruptedException e) {
                // The client or the test hung up.
              } finally {
                open.remove(socket);
              }
            });
  }

  private int listen(int on) {
    try {
      server = new ServerSocket(on, 50, InetAddress.getByName("127.0.0.1"));
      return server.getLocalPort();
    } catch (IOException e) {
      throw new IllegalStateException("Cannot open the fake mail server", e);
    }
  }

  /** What goes before each thing it says. */
  private interface Pause {
    void await() throws InterruptedException;
  }

  /** One connection: what it is told, and what it says to it. */
  private final class Talk {
    private final SSLContext tls;
    private Socket socket;
    private BufferedReader in;
    private boolean secret;
    private String to;
    private Pause pause = () -> {};

    /** Without TLS if it is given none. */
    Talk(Socket socket, SSLContext tls) throws IOException {
      this.tls = tls;
      over(socket);
    }

    void run() throws IOException, InterruptedException {
      say("220 mail.example.test");
      for (String line = in.readLine(); line != null; line = in.readLine()) {
        told.add(line);
        if (line.startsWith("EHLO")) say(capabilities());
        else if (line.equals("STARTTLS")) secure();
        else if (line.startsWith("AUTH")) say(known(line) ? "235 in" : "535 not in");
        else if (line.equals("DATA")) letter();
        else {
          if (line.startsWith(FOR)) to = line.substring(FOR.length(), line.length() - 1);
          say("250 done");
        }
      }
    }

    private String capabilities() {
      return "250-mail.example.test\r\n250 " + (tls == null || secret ? "AUTH PLAIN" : "STARTTLS");
    }

    private void secure() throws IOException, InterruptedException {
      say("220 go on");
      var secured =
          (SSLSocket)
              tls.getSocketFactory().createSocket(socket, "127.0.0.1", socket.getPort(), true);
      secured.setUseClientMode(false);
      secured.startHandshake();
      secret = true;
      over(secured);
    }

    private boolean known(String line) {
      String login = "\0" + USER + "\0" + password;
      return tls == null
          || line.equals(
              "AUTH PLAIN "
                  + Base64.getEncoder()
                      .encodeToString(login.getBytes(StandardCharsets.US_ASCII)));
    }

    private void letter() throws IOException, InterruptedException {
      say("354 go on");
      List<String> lines = new ArrayList<>();
      for (String line = in.readLine(); line != null; line = in.readLine()) {
        told.add(line);
        if (line.equals(".")) {
          taken.add(new Taken(to, List.copyOf(lines)));
          say("250 done");
          return;
        }
        lines.add(line);
      }
    }

    private void over(Socket next) throws IOException {
      socket = next;
      in =
          new BufferedReader(
              new InputStreamReader(next.getInputStream(), StandardCharsets.US_ASCII));
    }

    private void say(String line) throws IOException, InterruptedException {
      pause.await();
      socket.getOutputStream().write((line + "\r\n").getBytes(StandardCharsets.US_ASCII));
    }
  }
}
