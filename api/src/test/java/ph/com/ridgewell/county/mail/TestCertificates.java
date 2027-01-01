package ph.com.ridgewell.county.mail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * Certificates for a mail server of the tests, made for one run by the JDK's keytool, so that no
 * key is in the repository. Until they are forgotten this JVM trusts two of the three and nobody
 * else.
 */
record TestCertificates(
    SSLContext ofThisHost,
    SSLContext ofAnotherHost,
    SSLContext ofNobodyTrusted,
    Map<String, String> trustedBefore) {
  private static final String TRUST = "javax.net.ssl.trustStore";
  private static final String TRUST_PASSWORD = "javax.net.ssl.trustStorePassword";
  private static final String TRUST_TYPE = "javax.net.ssl.trustStoreType";
  private static final String TYPE = "PKCS12";
  private static final String ALIAS = "mail";

  static TestCertificates make() {
    try {
      Path directory = Files.createTempDirectory("county-mail");
      String password = UUID.randomUUID().toString();
      KeyStore ofThisHost = keys(directory.resolve("this"), "ip:127.0.0.1", password);
      KeyStore ofAnotherHost = keys(directory.resolve("another"), "dns:mail.other.test", password);
      KeyStore ofNobody = keys(directory.resolve("nobody"), "ip:127.0.0.1", password);
      var before = trust(directory.resolve("trusted"), password, ofThisHost, ofAnotherHost);
      return new TestCertificates(
          server(ofThisHost, password),
          server(ofAnotherHost, password),
          server(ofNobody, password),
          before);
    } catch (IOException | GeneralSecurityException e) {
      throw new IllegalStateException("Cannot make the certificates of the tests", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while making certificates", e);
    }
  }

  /** This JVM trusts again whom it trusted before. */
  void forget() {
    for (String property : List.of(TRUST, TRUST_PASSWORD, TRUST_TYPE)) {
      String before = trustedBefore.get(property);
      if (before == null) System.clearProperty(property);
      else System.setProperty(property, before);
    }
  }

  /** A key and a certificate that it signs for itself, for the host of this name. */
  private static KeyStore keys(Path file, String host, String password)
      throws IOException, InterruptedException, GeneralSecurityException {
    var keytool =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", ALIAS, "-keyalg", "EC", "-validity", "2",
                "-dname", "CN=county test", "-ext", "SAN=" + host,
                "-storetype", TYPE, "-keystore", file.toString(), "-storepass", password)
            .redirectErrorStream(true)
            .start();
    String said = new String(keytool.getInputStream().readAllBytes());
    if (keytool.waitFor() != 0) throw new IllegalStateException("keytool: " + said);
    var store = KeyStore.getInstance(file.toFile(), password.toCharArray());
    Files.delete(file);
    return store;
  }

  /** From now on this JVM trusts only these; what it was told before. */
  private static Map<String, String> trust(Path file, String password, KeyStore... trusted)
      throws IOException, GeneralSecurityException {
    var store = KeyStore.getInstance(TYPE);
    store.load(null, null);
    for (KeyStore each : trusted)
      store.setCertificateEntry("trusted-" + store.size(), each.getCertificate(ALIAS));
    try (var out = Files.newOutputStream(file)) {
      store.store(out, password.toCharArray());
    }
    // The last one registered is deleted first, and only an empty directory can be.
    file.getParent().toFile().deleteOnExit();
    file.toFile().deleteOnExit();
    Map<String, String> before = new HashMap<>();
    Map.of(TRUST, file.toString(), TRUST_PASSWORD, password, TRUST_TYPE, TYPE)
        .forEach((property, value) -> before.put(property, System.setProperty(property, value)));
    return before;
  }

  private static SSLContext server(KeyStore keys, String password)
      throws GeneralSecurityException {
    var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    managers.init(keys, password.toCharArray());
    var tls = SSLContext.getInstance("TLS");
    tls.init(managers.getKeyManagers(), null, null);
    return tls;
  }
}
