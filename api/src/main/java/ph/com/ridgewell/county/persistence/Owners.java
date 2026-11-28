package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import java.time.LocalTime;
import java.util.*;
import ph.com.ridgewell.county.api.*;
import ph.com.ridgewell.county.domain.Refusal;

@ApplicationScoped
public class Owners {
  /** The business owned by the signed-in Google subject, or 404. */
  static Business tenant(String subject) {
    var identity = ExternalIdentity.google(subject);
    var business = identity == null ? null : Business.ownedBy(identity.userId);
    if (business == null) throw Refusal.notFound();
    return business;
  }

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
  public Views.Me me(String subject, String displayName, String email) {
    var user = user(subject, displayName, email);
    var business = Business.ownedBy(user.id);
    return new Views.Me(
        subject,
        new Views.User(user.id, user.displayName, user.email),
        business == null ? null : view(business));
  }

  @Transactional
  public Views.Business create(String subject, Inputs.Business input) {
    var business = new Business();
    business.ownerUserId = user(subject, null, null).id;
    apply(business, input);
    business.persist();
    return view(business);
  }

  @Transactional
  public Views.Business settings(String subject) {
    return view(tenant(subject));
  }

  @Transactional
  public Views.Business saveSettings(String subject, Inputs.Business input) {
    var business = tenant(subject);
    apply(business, input);
    Business.flush();
    return view(business);
  }

  private static void apply(Business business, Inputs.Business input) {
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

  static Views.Business view(Business b) {
    return new Views.Business(
        b.id, b.name, Times.clock(b.cutoff), Arrays.asList(b.deliveryDays));
  }
}
