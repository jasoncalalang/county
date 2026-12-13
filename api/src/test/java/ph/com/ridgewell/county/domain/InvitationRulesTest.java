package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class InvitationRulesTest {
  private static Optional<String> canonical(String text) {
    return InvitationRules.canonical(text);
  }

  @Test
  void anAddressIsTrimmedAndLowerCasedAndNothingElse() {
    assertEquals(
        Optional.of("fixture.staff+shop@gmail.com"),
        canonical("  Fixture.Staff+Shop@Gmail.COM \t\n"));
    assertEquals(Optional.of("a.b.c@gmail.com"), canonical("a.b.c@gmail.com"));
    assertEquals(Optional.of("a_b%c-d@sub.acme-co.example"), canonical("A_B%C-D@Sub.Acme-Co.Example"));
  }

  @Test
  void theBoundsAreTheLastLengthsAccepted() {
    String local64 = "a".repeat(64);
    String domain = "b".repeat(185) + ".com";
    assertEquals(254, (local64 + "@" + domain).length());
    assertEquals(Optional.of(local64 + "@" + domain), canonical(local64 + "@" + domain));
    assertEquals(Optional.empty(), canonical(local64 + "@b" + domain));
    assertEquals(Optional.empty(), canonical("a" + local64 + "@gmail.com"));
    assertEquals(Optional.of(local64 + "@gmail.com"), canonical(local64 + "@gmail.com"));
  }

  @Test
  void anAddressThatIsNotAPlainAsciiAddressIsRefused() {
    List<String> refused =
        java.util.Arrays.asList(
            null,
            "",
            "   ",
            "fixture.staff",
            "@gmail.com",
            "fixture@@gmail.com",
            "fix@ture@gmail.com",
            "fixture@gmail",
            "fixture@.",
            "fixture staff@gmail.com",
            "fixture@gmail.com extra",
            "fixture\u0000@gmail.com",
            "fixture@gmail.com\u0000",
            "fixture\n@gmail.com",
            "fixture@gmail.com\nbcc: x@gmail.com",
            "fixture\r@gmail.com",
            "\"fixture\"@gmail.com",
            "<fixture>@gmail.com",
            "fixture@gmail.com<script>",
            "fix,ture@gmail.com",
            "fix(ture)@gmail.com",
            "fixture@gm_ail.com");
    for (String text : refused) assertEquals(Optional.empty(), canonical(text), String.valueOf(text));
  }

  @Test
  void aLookAlikeLetterIsRefusedBeforeAnyCaseFoldingCouldMakeItAnAsciiOne() {
    assertEquals(Optional.empty(), canonical("m\u0430ria@gmail.com"), "Cyrillic a");
    assertEquals(Optional.empty(), canonical("maria@gm\u0430il.com"), "Cyrillic a in the domain");
    assertEquals(Optional.empty(), canonical("\u212Aaria@gmail.com"), "Kelvin sign folds to k");
    assertEquals(Optional.empty(), canonical("\u0130dris@gmail.com"), "dotted capital I");
    assertEquals(Optional.empty(), canonical("maria@gmail.com\u00A0"), "no-break space");
  }

  private static Requests.TokenEmail token(String email, Object verified, String hd) {
    return new Requests.TokenEmail(email, verified, hd);
  }

  @Test
  void aVerifiedGmailAddressIsClaimableWithItsCanonicalForm() {
    assertEquals(
        Optional.of("fixture.staff@gmail.com"),
        InvitationRules.claimable(token(" Fixture.Staff@GMAIL.com ", Boolean.TRUE, null)));
  }

  @Test
  void aVerifiedAddressOfAWorkspaceDomainIsClaimableWhenTheTokenHasAnHostedDomain() {
    assertEquals(
        Optional.of("fixture.staff@acme.example"),
        InvitationRules.claimable(token("Fixture.Staff@Acme.Example", Boolean.TRUE, "acme.example")));
  }

  @Test
  void anUnverifiedOrNotLiterallyTrueClaimIsNeverClaimable() {
    for (Object verified : new Object[] {Boolean.FALSE, null, "true", "True", 1, "yes"}) {
      assertEquals(
          Optional.empty(),
          InvitationRules.claimable(token("fixture.staff@gmail.com", verified, null)),
          String.valueOf(verified));
      assertEquals(
          Optional.empty(),
          InvitationRules.claimable(token("fixture.staff@acme.example", verified, "acme.example")),
          "with hd, " + verified);
    }
  }

  @Test
  void aVerifiedAddressGoogleIsNotAuthoritativeForIsNotClaimable() {
    for (String hd : new String[] {null, "", "  "}) {
      for (String email :
          new String[] {
            "fixture.staff@acme.example",
            "fixture.staff@gmail.com.evil.test",
            "fixture.staff@notgmail.com",
            "fixture.staff@gmail.co",
            "fixture.staff@mail.gmail.com.example"
          })
        assertEquals(
            Optional.empty(),
            InvitationRules.claimable(token(email, Boolean.TRUE, hd)),
            email + " hd=" + hd);
    }
  }

  @Test
  void anAddressThatIsNotAPlainAsciiAddressIsNotClaimableEvenWhenVerified() {
    assertEquals(
        Optional.empty(), InvitationRules.claimable(token("m\u0430ria@gmail.com", Boolean.TRUE, null)));
    assertEquals(Optional.empty(), InvitationRules.claimable(token(null, Boolean.TRUE, "acme.example")));
    assertEquals(Optional.empty(), InvitationRules.claimable(token("", Boolean.TRUE, "acme.example")));
    assertEquals(
        Optional.empty(), InvitationRules.claimable(token("a b@acme.example", Boolean.TRUE, "acme.example")));
  }

  @Test
  void anInvitationLastsSevenDays() {
    assertEquals(Duration.ofDays(7), InvitationRules.LIFETIME);
  }

  @Test
  void anInvitationIsExpiredAtItsInstantAndNotAMicrosecondBefore() {
    Instant expiresAt = Instant.parse("2026-12-10T08:00:00Z");
    assertFalse(InvitationRules.expired(expiresAt, expiresAt.minus(1, ChronoUnit.MICROS)));
    assertTrue(InvitationRules.expired(expiresAt, expiresAt));
    assertTrue(InvitationRules.expired(expiresAt, expiresAt.plus(1, ChronoUnit.MICROS)));
    assertFalse(InvitationRules.expired(expiresAt, expiresAt.minus(7, ChronoUnit.DAYS)));
  }
}
