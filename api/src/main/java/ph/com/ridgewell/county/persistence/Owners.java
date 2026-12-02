package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.LocalTime;
import java.util.*;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

@ApplicationScoped
public class Owners {
  @Inject Tenants tenants;

  // Authentication has already verified the Google token. Profile fields are
  // descriptive only: email is never an account-linking or authorization key.
  private static AppUser user(String subject, String name, String email) {
    if (subject == null || subject.isBlank()) throw Refusal.unauthenticated();
    // Serialize first-sign-in provisioning for this identity. Hash collisions merely
    // serialize unrelated identities; the composite primary key is authoritative.
    AppUser.getEntityManager()
        .createNativeQuery("SELECT count(*) FROM pg_advisory_xact_lock(hashtextextended(?1,0))")
        .setParameter(1, ExternalIdentity.GOOGLE + ":" + subject)
        .getSingleResult();
    var identity = ExternalIdentity.google(subject);
    if (identity == null) {
      var created = new AppUser();
      created.displayName = name;
      created.email = email;
      created.persist();
      identity = new ExternalIdentity();
      identity.provider = ExternalIdentity.GOOGLE;
      identity.subject = subject;
      identity.userId = created.id;
      identity.persist();
      return created;
    }
    AppUser existing = AppUser.findById(identity.userId);
    if (name != null) existing.displayName = name;
    if (email != null) existing.email = email;
    return existing;
  }

  @Transactional
  public Results.Me me(String subject, String displayName, String email) {
    var user = user(subject, displayName, email);
    var business = Business.ownedBy(user.id);
    return new Results.Me(
        subject,
        new Results.User(user.id, user.displayName, user.email),
        business == null ? null : view(business));
  }

  @Transactional
  public Results.Business create(String subject, Requests.Settings input) {
    var business = new Business();
    business.ownerUserId = user(subject, null, null).id;
    apply(business, input);
    business.persist();
    return view(business);
  }

  @Transactional
  public Results.Business settings(String subject) {
    return view(tenants.of(subject));
  }

  @Transactional
  public Results.Business saveSettings(String subject, Requests.Settings input) {
    var business = tenants.of(subject);
    apply(business, input);
    Business.flush();
    return view(business);
  }

  private static void apply(Business business, Requests.Settings input) {
    business.name = input.name().trim();
    business.cutoff = cutoff(input.cutoff());
    business.deliveryDays = input.deliveryDays().toArray(Integer[]::new);
  }

  /** A cut-off time such as {@code 16:00}, or a field error. */
  static LocalTime cutoff(String value) {
    try {
      return LocalTime.parse(value);
    } catch (java.time.DateTimeException | NullPointerException e) {
      throw Refusal.field("cutoff", "Enter a time such as 16:00");
    }
  }

  static Results.Business view(Business b) {
    return new Results.Business(
        b.id,
        b.name,
        b.cutoff,
        Arrays.asList(b.deliveryDays),
        b.orderWindowStart,
        b.orderWindowEnd,
        Arrays.asList(b.restrictedDays));
  }
}
