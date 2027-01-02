package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.mailer.MockMailbox;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.paymongo.Sessions;
import ph.com.ridgewell.county.persistence.DispatchTimer;
import ph.com.ridgewell.county.persistence.EmailRound;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/**
 * A rejected SQL statement must not put the offending key value into the log: a reseller's mobile
 * number is personal data and the playbook forbids logging it. LOG1, plan
 * {@code docs/superpowers/plans/2026-12-12-sql-error-logging.md}.
 */
@QuarkusTest
class PersonalDataLoggingTest {
  private static final String MOBILE = "09171234567";
  private static final String NORMALISED = "639171234567";

  FakePayMongo payMongo;
  @Inject AgroalDataSource dataSource;
  @Inject MockMailbox mailbox;
  @Inject EmailRound round;
  @Inject DispatchTimer timer;
  @Inject TestClock clock;
  FakeSemaphore semaphore;

  private final List<String> captured = new ArrayList<>();
  private Handler handler;

  @BeforeEach
  void captureTheLog() {
    handler =
        new Handler() {
          @Override
          public void publish(LogRecord record) {
            String message = String.valueOf(record.getMessage());
            if (record.getParameters() != null)
              message += " " + Arrays.toString(record.getParameters());
            if (record.getThrown() != null) message += "\n" + printed(record.getThrown());
            synchronized (captured) {
              captured.add(record.getLevel() + " [" + record.getLoggerName() + "] " + message);
            }
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };
    Logger.getLogger("").addHandler(handler);
  }

  /** As a log prints it: with the message of every cause and every suppressed exception. */
  private static String printed(Throwable thrown) {
    var text = new StringWriter();
    thrown.printStackTrace(new PrintWriter(text, true));
    return text.toString();
  }

  @AfterEach
  void stopCapturing() {
    Logger.getLogger("").removeHandler(handler);
    clock.release();
  }

  @Test
  @TestSecurity(
      user = "personal-data-logs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "personal-data-logs")})
  void duplicateMobileNumberIsNotWrittenToTheLog() throws Exception {
    try (Connection c = dataSource.getConnection()) {
      TestOwners.createBusiness(c, "personal-data-logs");
    }

    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Rosa\",\"mobile\":\"" + MOBILE + "\"}")
        .post("/api/resellers")
        .then()
        .statusCode(201);

    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Rosa again\",\"mobile\":\"" + MOBILE + "\"}")
        .post("/api/resellers")
        .then()
        .statusCode(409);

    List<String> leaks;
    synchronized (captured) {
      leaks = captured.stream().filter(line -> line.contains(NORMALISED)).toList();
    }
    assertEquals(List.of(), leaks, "a mobile number reached the log");
  }

  /** Plan PI8, L1: the unique index refuses a row of an import that found the number free. */
  @Test
  @TestSecurity(
      user = "personal-data-import",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "personal-data-import")})
  void aNumberTheDatabaseRefusesInAnImportIsNotWrittenToTheLog() throws Exception {
    long tenant;
    try (Connection c = dataSource.getConnection()) {
      tenant = TestOwners.createBusiness(c, "personal-data-import");
    }
    var response =
        BlockedRequest.whileHeld(
            dataSource,
            holder -> ReportFixtures.reseller(holder, tenant, "Rosa", "+" + NORMALISED),
            true,
            () ->
                ImportFixtures.postResellers(
                    ImportFixtures.body(
                        java.util.UUID.randomUUID(),
                        ImportFixtures.reseller("Rosa again", MOBILE))));
    assertEquals(409, response.statusCode());

    List<String> leaks;
    synchronized (captured) {
      leaks =
          captured.stream()
              .filter(line -> line.contains(NORMALISED) || line.contains(MOBILE))
              .toList();
    }
    assertEquals(List.of(), leaks, "a mobile number reached the log");
  }

  /** Plan PI9, G1: a unit's name is business data, and the index that refuses it would quote it. */
  @Test
  @TestSecurity(
      user = "unit-name-logs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "unit-name-logs")})
  void aUnitsNameIsNotWrittenToTheLogWhenItIsMadeRenamedOrRefused() throws Exception {
    try (Connection c = dataSource.getConnection()) {
      TestOwners.createBusiness(c, "unit-name-logs");
    }
    UnitApiTest.create(UnitApiTest.unit("Lihimtray", false)).then().statusCode(201);
    UnitApiTest.create(UnitApiTest.unit("LIHIMTRAY", false)).then().statusCode(409);
    UnitApiTest.create(UnitApiTest.unit("Lihimtray that is too long", false))
        .then()
        .statusCode(422);
    long crate =
        UnitApiTest.create(UnitApiTest.unit("Crate", false))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    UnitApiTest.save(crate, UnitApiTest.edit("LIHIMTRAY", true)).then().statusCode(409);
    UnitApiTest.save(crate, UnitApiTest.edit("Lihimtray that is too long", true))
        .then()
        .statusCode(422);
    UnitApiTest.save(crate, UnitApiTest.edit("Lihimtray two", true)).then().statusCode(200);

    List<String> leaks;
    synchronized (captured) {
      leaks =
          captured.stream()
              .filter(line -> line.toLowerCase(java.util.Locale.ROOT).contains("lihimtray"))
              .toList();
    }
    assertEquals(List.of(), leaks, "a unit's name reached the log");
  }

  /** Plan PI14, S7: what is known of a supplier is personal data and the business's own. */
  @Test
  @TestSecurity(
      user = "supplier-logs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-logs")})
  void whatASupplierIsCalledAndHowItIsReachedIsNotWrittenToTheLog() throws Exception {
    try (Connection c = dataSource.getConnection()) {
      TestOwners.createBusiness(c, "supplier-logs");
    }
    java.util.Map<String, Object> supplier =
        java.util.Map.of(
            "name", "Gilingan ni Aling Nena",
            "contactName", "Nenita Umali",
            "mobile", MOBILE,
            "email", "nenita.umali@giling.example",
            "address", "88 Sampaguita St, Malabon");
    long id =
        PurchaseApi.createSupplier(supplier)
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    PurchaseApi.createSupplier(supplier).then().statusCode(409);
    PurchaseApi.createSupplier(PurchaseApi.with(supplier, "mobile", MOBILE + "8"))
        .then()
        .statusCode(422);
    PurchaseApi.saveSupplier(id, PurchaseApi.with(supplier, "address", "90 Sampaguita St, Malabon"))
        .then()
        .statusCode(200);
    PurchaseApi.saveSupplier(id, PurchaseApi.with(supplier, "email", "nenita.umali@"))
        .then()
        .statusCode(422);
    long other = PurchaseApi.supplierId("Acme");
    PurchaseApi.saveSupplier(other, supplier).then().statusCode(409);

    List<String> leaks;
    synchronized (captured) {
      leaks =
          captured.stream()
              .map(line -> line.toLowerCase(java.util.Locale.ROOT))
              .filter(
                  line ->
                      java.util.stream.Stream.of(
                              "gilingan", "nenita", "umali", MOBILE, NORMALISED, "sampaguita")
                          .anyMatch(line::contains))
              .toList();
    }
    assertEquals(List.of(), leaks, "what is known of a supplier reached the log");
  }

  /** Plan PI16, A-N1: what is written about a payment is the business's own, and names people. */
  @Test
  @TestSecurity(
      user = "payment-logs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-logs")})
  void whatIsWrittenAboutAPaymentIsNotWrittenToTheLog() throws Exception {
    PaymentShop s;
    try (Connection c = dataSource.getConnection()) {
      s = PaymentShop.make(c, "payment-logs");
    }
    long rosa = s.rosa().id();
    var sent = PaymentApi.with(PaymentApi.payment("1"), "reference", "\"Resibo-kay-Nenita\"");
    sent = PaymentApi.with(sent, "note", "\"Umali " + MOBILE + "\"");
    // A day that is past by any clock.
    sent = PaymentApi.with(sent, "paidOn", "\"" + java.time.LocalDate.now().minusDays(2) + "\"");
    long id =
        PaymentApi.record(rosa, sent).then().statusCode(201).extract().jsonPath().getLong("id");
    PaymentApi.record(rosa, PaymentApi.with(sent, "amount", "2")).then().statusCode(409);
    PaymentApi.record(s.ben().id(), sent).then().statusCode(409);
    for (String field : List.of("reference", "note"))
      PaymentApi.record(
              rosa,
              PaymentApi.with(sent, field, "\"Nenita " + "Umali ".repeat(100) + MOBILE + "\""))
          .then()
          .statusCode(422);
    PaymentApi.record(rosa, PaymentApi.with(sent, "method", "\"Nenita\"")).then().statusCode(422);
    PaymentApi.voided(id, "\"" + "Nenita Umali ".repeat(20) + "\"").then().statusCode(422);
    PaymentApi.voided(id, "\"Typed twice for Nenita Umali, " + MOBILE + "\"")
        .then()
        .statusCode(200);

    List<String> leaks;
    synchronized (captured) {
      leaks =
          captured.stream()
              .map(line -> line.toLowerCase(java.util.Locale.ROOT))
              .filter(
                  line ->
                      java.util.stream.Stream.of("resibo", "nenita", "umali", MOBILE, NORMALISED)
                          .anyMatch(line::contains))
              .toList();
    }
    assertEquals(List.of(), leaks, "what is written about a payment reached the log");
  }

  /** Plan PI17, A-X1, T9: a key and a signing secret, in the log, an answer or the audit log. */
  @Test
  @TestSecurity(
      user = "online-logs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-logs")})
  void aPayMongoKeyAndItsSigningSecretAreWrittenNowhereAsText() throws Exception {
    try (Connection c = dataSource.getConnection()) {
      TestOwners.createBusiness(c, "online-logs");
    }
    List<String> said = new ArrayList<>();
    List<String> signing = new ArrayList<>();
    String echo = "{\"errors\":[{\"detail\":\"" + OnlineApi.testKey('q') + "\"}]}";
    payMongo.reset();
    for (String key : List.of(OnlineApi.testKey('q'), OnlineApi.liveKey('q'))) {
      said.add(OnlineApi.connect(key).then().statusCode(200).extract().asString());
      signing.add(payMongo.signingSecret());
    }
    String other = OnlineApi.testKey('q') + "q";
    for (int status : new int[] {401, 500, 200}) {
      payMongo.answers(status, echo);
      said.add(
          OnlineApi.connect(other)
              .then()
              .statusCode(status == 401 ? 422 : 503)
              .extract()
              .asString());
    }
    payMongo.hangsUp();
    said.add(OnlineApi.connect(other).then().statusCode(503).extract().asString());
    said.add(OnlineApi.connect("pk_test_" + "q".repeat(24)).then().statusCode(422).extract().asString());
    said.add(OnlineApi.connect("q".repeat(24)).then().statusCode(422).extract().asString());
    said.add(OnlineApi.status().asString());
    said.add(OnlineApi.disconnect().then().statusCode(200).extract().asString());
    said.add(
        given().basePath("").get("/api/audit-log").then().statusCode(200).extract().asString());
    payMongo.reset();

    synchronized (captured) {
      said.addAll(captured);
    }
    assertEquals(
        List.of(),
        said.stream()
            .filter(
                line ->
                    line.contains("qqqqqqqq")
                        || line.contains("whsk_")
                        || signing.stream().anyMatch(line::contains))
            .toList(),
        "a secret was written");
  }

  /** Plan PI19, C-X1, T8 and T13: Semaphore's key, and the number it is given and gives back. */
  @Test
  @TestSecurity(
      user = "sms-logs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-logs")})
  void aSemaphoreKeyAndWhoIsTextedAreWrittenNowhereAsText() throws Exception {
    PaymentShop s;
    SmsFixtures.nothingLeft(dataSource);
    clock.pin(TestClock.manila(PaymentShop.TODAY + "T10:00:00"));
    try (Connection c = dataSource.getConnection()) {
      s = PaymentShop.make(c, "sms-logs");
    }
    List<String> said = new ArrayList<>();
    String key = FakeSemaphore.key('q');
    String echo = "[\"The key " + key + " of 639171234567 is not valid\"]";
    semaphore.reset();
    said.add(SmsApi.connect(key, "ROSA").then().statusCode(200).extract().asString());
    for (int status : new int[] {401, 500, 200}) {
      semaphore.answers(FakeSemaphore.ACCOUNT, status, echo);
      said.add(
          SmsApi.connect(key)
              .then()
              .statusCode(status == 500 ? 503 : 422)
              .extract()
              .asString());
    }
    semaphore.hangsUp(FakeSemaphore.ACCOUNT);
    said.add(SmsApi.connect(key).then().statusCode(503).extract().asString());
    said.add(SmsApi.connect(key + "-").then().statusCode(422).extract().asString());
    said.add(SmsApi.connect(key, key).then().statusCode(422).extract().asString());

    SmsApi.start(s.rosa().id()).then().statusCode(200);
    PaymentApi.confirm(s.rosa().placed()).then().statusCode(200);
    semaphore.answers(FakeSemaphore.SEND, 500, echo);
    timer.text();
    PaymentApi.cancel(s.rosa().placed()).then().statusCode(200);
    semaphore.hangsUp(FakeSemaphore.SEND);
    timer.text();
    assertEquals(2, semaphore.texts().size());

    said.add(SmsApi.list("").then().statusCode(200).extract().asString());
    said.add(SmsApi.status().then().statusCode(200).extract().asString());
    said.add(SmsApi.disconnect().then().statusCode(200).extract().asString());
    said.add(
        given().basePath("").get("/api/audit-log").then().statusCode(200).extract().asString());
    semaphore.reset();

    synchronized (captured) {
      said.addAll(captured);
    }
    assertEquals(
        List.of(),
        said.stream()
            .filter(line -> line.contains("qqqqqqqq") || line.contains("9171234567"))
            .toList(),
        "a key or a number was written");
    try (Connection c = dataSource.getConnection()) {
      assertEquals(List.of(), OnlineFixtures.tablesHolding(c, "qqqqqqqq"));
    }
  }

  /** Plan PI19, B-G1, T8: the tests' mailer writes every email it takes to the log, if it is let. */
  @Test
  void whoIsMailedAndWhoDidItIsNotWrittenToTheLog() throws Exception {
    EmailFixtures.nothingLeft(dataSource);
    mailbox.clear();
    var now = java.time.Instant.now();
    String address = "nenita.umali." + java.util.UUID.randomUUID() + "@example.test";
    try (Connection c = dataSource.getConnection()) {
      var s = PaymentShop.make(c, "email-logs-" + java.util.UUID.randomUUID());
      EmailFixtures.owner(c, s, address, now);
      TestSql.execute(c, "UPDATE reseller SET name = 'Petronila' WHERE id = ?", s.rosa().id());
      NotificationFixtures.placements(c, s, 1, now);
      assertEquals(0, round.run());
      assertEquals(1, mailbox.getMailsSentTo(address).size());
    }
    synchronized (captured) {
      assertEquals(
          List.of(),
          captured.stream()
              .filter(line -> line.contains("nenita.umali.") || line.contains("Petronila"))
              .toList(),
          "an address or a name reached the log");
    }
  }

  /** What PayMongo says of a session, with the payer in it, and the refusals in its own words. */
  private static final List<String> OF_PAYMONGO =
      List.of("umali", "nenita", "09179998877", "words of paymongo", "checkout.example", "cs_");

  /** Plan PI17, B-P3d, T31: one line with county's id for a person, and nothing of the answer. */
  @Test
  @TestSecurity(
      user = "online-evidence-logs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-evidence-logs")})
  void whatPayMongoSaidOfASessionIsNotWrittenToTheLog() throws Exception {
    PaymentShop s;
    try (Connection c = dataSource.getConnection()) {
      s = PaymentShop.make(c, "online-evidence-logs");
    }
    payMongo.reset();
    OnlineApi.connect(OnlineApi.liveKey('q')).then().statusCode(200);
    var rosa = s.rosa();
    String address = OnlineApi.paidAt(rosa.token(), rosa.thousand());
    String session = address.substring(address.lastIndexOf('/') + 1);
    PaymentApi.recorded(rosa.id(), "400", PaymentApi.line(rosa.thousand(), "400"));
    payMongo.has(
        session,
        "\"umali\"",
        Sessions.payment("\"nenita\"", "\"paid\"", "100000", "\"USD\"", null));

    OnlineApi.pay(rosa.token(), rosa.thousand()).then().statusCode(503);

    nothingIsToldBut(1, rosa);
  }

  /** The same of a session that the account of a new key does not know (B-P3f). */
  @Test
  @TestSecurity(
      user = "online-foreign-logs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-foreign-logs")})
  void whatPayMongoSaidToANewKeyIsNotWrittenToTheLog() throws Exception {
    PaymentShop s;
    try (Connection c = dataSource.getConnection()) {
      s = PaymentShop.make(c, "online-foreign-logs");
    }
    payMongo.reset();
    OnlineApi.connect(OnlineApi.liveKey('q')).then().statusCode(200);
    var rosa = s.rosa();
    String address = OnlineApi.paidAt(rosa.token(), rosa.thousand());
    OnlineApi.connect(OnlineApi.liveKey('q') + "q").then().statusCode(200);
    payMongo.answers(404, "{\"errors\":[{\"detail\":\"Nenita Umali, " + address + "\"}]}");

    OnlineApi.pay(rosa.token(), rosa.thousand()).then().statusCode(503);

    nothingIsToldBut(1, rosa);
    payMongo.reset();
  }

  /** The same when it is asked, and the caller is told what county makes of it (B-C4). */
  @Test
  @TestSecurity(
      user = "online-check-logs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-logs")})
  void whatPayMongoSaidToACheckIsNotWrittenToTheLogNorAnswered() throws Exception {
    PaymentShop s;
    try (Connection c = dataSource.getConnection()) {
      s = PaymentShop.make(c, "online-check-logs");
    }
    payMongo.reset();
    OnlineApi.connect(OnlineApi.liveKey('q')).then().statusCode(200);
    var rosa = s.rosa();
    String address = OnlineApi.paidAt(rosa.token(), rosa.thousand());
    try (Connection c = dataSource.getConnection()) {
      TestSql.execute(
          c,
          "UPDATE payment_session SET called_at = now() - interval '1 day' WHERE tenant_id = ?",
          s.tenant());
    }
    payMongo.answers(400, "{\"errors\":[{\"detail\":\"Nenita Umali, " + address + "\"}]}");

    String said =
        OnlineApi.checkAsMember(rosa.thousand()).then().statusCode(503).extract().asString();

    assertEquals(
        List.of(),
        OF_PAYMONGO.stream().filter(said.toLowerCase(java.util.Locale.ROOT)::contains).toList());
    nothingIsToldBut(1, rosa);
    payMongo.reset();
  }

  /**
   * Plan PI17, B-N1, T9 and T19: PayMongo's event names who paid. County keeps none of it, and the
   * log has neither that nor the hook, which opens the endpoint to whoever has the secret too.
   */
  @Test
  @TestSecurity(
      user = "online-event-logs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event-logs")})
  void whoPaidOnlineIsWrittenNowhere() throws Exception {
    PaymentShop s;
    try (Connection c = dataSource.getConnection()) {
      s = PaymentShop.make(c, "online-event-logs");
    }
    payMongo.reset();
    OnlineApi.connect(OnlineApi.liveKey('q')).then().statusCode(200);
    var rosa = s.rosa();
    String address = OnlineApi.paidAt(rosa.token(), rosa.thousand());
    var event = OnlineEventApi.opened(dataSource, payMongo, rosa.thousand());
    // Of nobody else in this schema, so that a column that has one got it from here.
    var who = List.of("Petronila Quiambao", "petronila.quiambao@example.test", "09189990001");
    String paid =
        Sessions.envelope(Sessions.PAID, event.pays(100_000))
            .replace("Nenita Umali", who.get(0))
            .replace("nenita.umali@example.test", who.get(1))
            .replace("09179998877", who.get(2));
    for (String each : who) assertEquals(true, paid.contains(each), each);
    var now = java.time.Instant.now();

    List<String> said = new ArrayList<>();
    for (String refused :
        List.of(
            paid.replace("\"PHP\"", "\"USD\""),
            paid.replaceFirst("\\{\"data\":\\{", "{\"data\":{{"),
            paid.replace(Sessions.PAID, "payment.failed")))
      said.add(event.tells(now, refused).asString());
    said.add(OnlineEventApi.send(event.hook(), "t=1,te=,li=" + "0".repeat(64), paid).asString());
    said.add(OnlineEventApi.send("A".repeat(22), null, paid).asString());
    said.add(event.tells(now, paid).then().statusCode(200).extract().asString());
    PaymentApi.page(rosa.id(), "").then().body("items", org.hamcrest.Matchers.hasSize(1));

    synchronized (captured) {
      said.addAll(captured);
    }
    var secret =
        new ArrayList<>(
            List.of(event.hook(), event.secret(), address, event.session(), rosa.token()));
    secret.addAll(who);
    secret.add("qqqqqqqq");
    assertEquals(
        List.of(), said.stream().filter(line -> secret.stream().anyMatch(line::contains)).toList());
    try (Connection c = dataSource.getConnection()) {
      for (String each : who) assertEquals(List.of(), OnlineFixtures.tablesHolding(c, each), each);
      // The search finds what is there.
      assertEquals(List.of("payment_session"), OnlineFixtures.tablesHolding(c, address));
    }
  }

  /** So many lines of sessions, and in the whole log no word of PayMongo's, no key and no link. */
  private void nothingIsToldBut(int lines, PaymentShop.Buyer buyer) {
    List<String> written;
    synchronized (captured) {
      written = List.copyOf(captured);
    }
    assertEquals(
        List.of(),
        written.stream()
            .filter(
                line ->
                    line.contains(buyer.token())
                        || line.contains("qqqqqqqq")
                        || OF_PAYMONGO.stream()
                            .anyMatch(line.toLowerCase(java.util.Locale.ROOT)::contains))
            .toList(),
        "what PayMongo said reached the log");
    assertEquals(
        lines, written.stream().filter(line -> line.contains("Online payments: session ")).count());
  }
}
