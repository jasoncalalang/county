package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.mailer.MockMailbox;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.NotificationLetters;
import ph.com.ridgewell.county.domain.NotificationLetters.Letter;
import ph.com.ridgewell.county.domain.NotificationRules.Kind;
import ph.com.ridgewell.county.persistence.EmailRound;

/** What a round sends, to whom and how often (plan PI19, B-F1 to B-F3, B-A1, B-N1 and B-R2). */
@QuarkusTest
class EmailRoundApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  /** When the order of the shop that is not delivered yet is to be. */
  private static final LocalDate DELIVERY = LocalDate.parse("2027-01-02");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject MockMailbox mailbox;
  @Inject EmailRound round;

  @ConfigProperty(name = "county.public-url")
  String site;

  @BeforeEach
  void onTheShopsDay() throws SQLException {
    EmailFixtures.nothingLeft(source);
    mailbox.clear();
    clock.pin(AT);
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static PaymentShop shop(Connection c) throws SQLException {
    return PaymentShop.make(c, "email-round-" + UUID.randomUUID());
  }

  /** An address that no other test has. */
  private static String someone() {
    return "member-" + UUID.randomUUID() + "@example.test";
  }

  /** The letters an address was sent, in turn. */
  private List<Letter> letters(String address) {
    return mailbox.getMailsSentTo(address).stream()
        .map(mail -> new Letter(mail.getSubject(), mail.getText()))
        .toList();
  }

  private static List<Object> states(Connection c, PaymentShop s) throws SQLException {
    return EmailFixtures.deliveries(c, s.tenant()).stream().map(row -> row.get("state")).toList();
  }

  // B-F1: from the switch to the mail.
  @Test
  @TestSecurity(
      user = "email-round-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "email-round-owner")})
  void everyMemberWhoWantsItGetsOneMailOfWhatHappenedAndNobodyElse() throws SQLException {
    String owner = someone();
    String wants = someone();
    String doesNot = someone();
    String neverSaid = someone();
    try (Connection c = source.getConnection()) {
      var s = PaymentShop.make(c, "email-round-owner");
      EmailFixtures.address(c, s.owner(c), owner);
      NotificationFixtures.wantsEmail(
          c, s.tenant(), EmailFixtures.staff(c, s, wants, AT), AT);
      long off = EmailFixtures.staff(c, s, doesNot, AT);
      NotificationFixtures.wantsEmail(c, s.tenant(), off, AT);
      TestSql.execute(c, "UPDATE notification_setting SET email = false WHERE user_id = ?", off);
      EmailFixtures.staff(c, s, neverSaid, AT);
      NotificationApi.email(true).then().statusCode(200);
      long order = NotificationApi.placed(s.rosa().token(), s.ham());
      var stored =
          TestSql.one(c, "SELECT number, delivery_date FROM sales_order WHERE id = ?", order);
      var letter =
          NotificationLetters.letter(
              Kind.ORDER_PLACED,
              (Long) stored.get("number"),
              ((java.sql.Date) stored.get("delivery_date")).toLocalDate(),
              order,
              site);

      assertEquals(0, round.run());

      assertEquals(List.of(letter), letters(owner));
      assertEquals(List.of(letter), letters(wants));
      assertEquals(2, mailbox.getTotalMessagesSent());
      assertEquals(List.of("sent", "sent"), states(c, s));

      assertEquals(0, round.run());
      assertEquals(2, mailbox.getTotalMessagesSent());
      assertEquals(List.of("sent", "sent"), states(c, s));
    }
  }

  // B-F1
  @Test
  void eachKindIsMailedWithTheNumberTheDateAndThePageItIsOf() throws SQLException {
    String owner = someone();
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      EmailFixtures.owner(c, s, owner, AT);
      long rosa = s.rosa().id();
      long order = s.rosa().placed();
      long quote = NotificationFixtures.sentQuote(c, s, rosa, 7);
      var expected = new ArrayList<Letter>();
      for (Kind kind : Kind.values()) {
        boolean answered = kind == Kind.QUOTE_ACCEPTED || kind == Kind.QUOTE_DECLINED;
        boolean ordered = kind != Kind.QUOTE_DECLINED;
        TestSql.execute(
            c,
            NotificationFixtures.NOTIFICATION,
            rosa,
            kind.wire(),
            ordered ? order : null,
            answered ? quote : null,
            s.tenant());
        expected.add(
            NotificationLetters.letter(
                kind,
                answered ? 7 : 4,
                ordered ? DELIVERY : null,
                answered ? quote : order,
                site));
      }

      assertEquals(0, round.run());

      assertEquals(expected, letters(owner));
    }
  }

  // B-R1, T26
  @Test
  void whatHappenedMoreThanADayAgoIsNotMailed() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      var dayBefore = AT.minus(Duration.ofHours(24));
      EmailFixtures.owner(c, s, someone(), dayBefore);
      NotificationFixtures.placements(c, s, 1, dayBefore.minusSeconds(1));

      assertEquals(0, round.run());

      assertEquals(0, mailbox.getTotalMessagesSent());
      assertEquals(List.of(), states(c, s));
      assertEquals(0, EmailFixtures.waiting(c, s.tenant()));

      NotificationFixtures.placements(c, s, 1, dayBefore);

      assertEquals(0, round.run());

      assertEquals(1, mailbox.getTotalMessagesSent());
    }
  }

  // B-R2, T19: a pod died between the sending and the writing down.
  @Test
  void anEmailWhoseSendingWasBegunAndNeverRecordedIsBegunAgainAfterTenMinutes()
      throws SQLException {
    String address = someone();
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long owner = EmailFixtures.owner(c, s, address, AT);
      var began = AT.minus(Duration.ofMinutes(9));
      long email = EmailFixtures.pending(c, s, owner, began);
      EmailFixtures.leftSending(c, email, began);

      assertEquals(0, round.run());

      assertEquals(0, mailbox.getTotalMessagesSent());
      assertEquals(List.of("sending"), states(c, s));

      clock.pin(AT.plus(Duration.ofMinutes(2)));

      assertEquals(0, round.run());

      assertEquals(1, letters(address).size());
      assertEquals(List.of("sent"), states(c, s));
    }
  }

  // B-F2, T9
  @Test
  void aRemovedStaffMemberGetsNoMail() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long staff = EmailFixtures.staff(c, s, someone(), AT);
      NotificationFixtures.wantsEmail(c, s.tenant(), staff, AT);
      EmailFixtures.removed(c, staff);
      NotificationFixtures.placements(c, s, 1, AT);

      assertEquals(0, round.run());

      assertEquals(0, mailbox.getTotalMessagesSent());
      assertEquals(List.of(), states(c, s));
      assertEquals(0, EmailFixtures.waiting(c, s.tenant()));
    }
  }

  // B-F2, T9
  @Test
  void whoJoinedAgainGetsNoMailUntilTheyTurnItOnAgain() throws SQLException {
    String address = someone();
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long staff = EmailFixtures.staff(c, s, address, AT);
      NotificationFixtures.wantsEmail(c, s.tenant(), staff, AT.minusSeconds(2));
      EmailFixtures.joined(c, staff, AT.minusSeconds(1));
      NotificationFixtures.placements(c, s, 1, AT);

      assertEquals(0, round.run());

      assertEquals(0, mailbox.getTotalMessagesSent());
      assertEquals(List.of(), states(c, s));

      NotificationFixtures.wantsEmail(c, s.tenant(), staff, AT);
      NotificationFixtures.placements(c, s, 1, AT);

      assertEquals(0, round.run());

      assertEquals(1, letters(address).size());
      assertEquals(1, mailbox.getTotalMessagesSent());
    }
  }

  // B-F3, T9: what was to go waits behind a slow server, and the world goes on.
  @Test
  void whoWasRemovedOrTurnedItOffMeanwhileIsSentNothing() throws SQLException {
    String owner = someone();
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long removed = EmailFixtures.staff(c, s, someone(), AT);
      long off = EmailFixtures.staff(c, s, someone(), AT);
      long again = EmailFixtures.staff(c, s, someone(), AT);
      for (long user : List.of(removed, off, again)) {
        NotificationFixtures.wantsEmail(c, s.tenant(), user, AT.minusSeconds(2));
        EmailFixtures.pending(c, s, user, AT);
      }
      EmailFixtures.pending(c, s, EmailFixtures.owner(c, s, owner, AT), AT);
      EmailFixtures.removed(c, removed);
      TestSql.execute(c, "UPDATE notification_setting SET email = false WHERE user_id = ?", off);
      EmailFixtures.joined(c, again, AT.minusSeconds(1));

      assertEquals(0, round.run());

      assertEquals(1, mailbox.getTotalMessagesSent());
      assertEquals(1, letters(owner).size());
      assertEquals(List.of("skipped", "skipped", "skipped", "sent"), states(c, s));
    }
  }

  // B-A1, T6
  @Test
  void anAddressThatIsNotOneNeverReachesTheMailer() throws SQLException {
    String owner = someone();
    String[] stored = {
      null,
      "",
      "a b@example.test",
      "a@b@example.test",
      "a@example.test\r\nBcc: x@example.test",
      "a@example.test\n",
      "Rosa <a@example.test>"
    };
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      for (String address : stored) {
        long staff = EmailFixtures.staff(c, s, address, AT);
        NotificationFixtures.wantsEmail(c, s.tenant(), staff, AT);
      }
      NotificationFixtures.placements(c, s, 1, AT);
      assertEquals(0, assertDoesNotThrow(round::run));
      assertEquals(0, mailbox.getTotalMessagesSent());
      assertEquals(Collections.nCopies(stored.length, "skipped"), states(c, s));

      EmailFixtures.owner(c, s, owner, AT);
      NotificationFixtures.placements(c, s, 1, AT);
      assertEquals(0, round.run());
      assertEquals(1, mailbox.getTotalMessagesSent());
      assertEquals(1, letters(owner).size());
    }
  }

  // B-A1: nothing of the business or the member is in it.
  @Test
  void everyMailIsFromTheConfiguredAddressAndNothingElse() throws SQLException {
    String owner = someone();
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      EmailFixtures.owner(c, s, owner, AT);
      NotificationFixtures.placements(c, s, 1, AT);

      assertEquals(0, round.run());

      var mail = mailbox.getMailMessagesSentTo(owner).getFirst();
      assertEquals("county@example.test", mail.getFrom());
      assertEquals(null, mail.getBounceAddress());
      assertEquals(List.of(owner), mail.getTo());
    }
  }

  // B-N1, T6
  @Test
  void whatAResellerIsCalledOrWroteIsInNoMail() throws SQLException {
    String owner = someone();
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      EmailFixtures.owner(c, s, owner, AT);
      TestSql.execute(
          c,
          "UPDATE reseller SET name = ? WHERE id = ?",
          "Rosa\r\nBcc: x@example.com",
          s.rosa().id());
      NotificationApi.place(
              s.rosa().token(),
              s.ham(),
              "1",
              UUID.randomUUID(),
              "<a href=//example.com>Panoorin</a>\\r\\n.\\r\\n")
          .then()
          .statusCode(201);

      assertEquals(0, round.run());

      assertEquals(1, mailbox.getTotalMessagesSent());
      var mail = mailbox.getMailsSentTo(owner).getFirst();
      assertEquals(List.of(owner), mail.getTo());
      assertEquals(List.of(), mail.getCc());
      assertEquals(List.of(), mail.getBcc());
      assertTrue(mail.getHeaders().isEmpty(), "headers: " + mail.getHeaders());
      assertEquals(null, mail.getHtml());
      assertEquals(List.of(), mail.getAttachments());
      String written = mail.getSubject() + "\n" + mail.getText();
      for (String typed : List.of("Rosa", "Bcc", "example.com", "<", "Panoorin", "\r", "\n."))
        assertFalse(written.contains(typed), typed + " is in " + written);
    }
  }
}
