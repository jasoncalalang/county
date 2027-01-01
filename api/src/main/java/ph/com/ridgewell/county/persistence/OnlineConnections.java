package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.OnlineRecords;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.paymongo.PayMongoClient;
import ph.com.ridgewell.county.paymongo.ProviderFailure;

/**
 * The owner's PayMongo account (ADR 0027). It calls PayMongo, so it has no transaction of its own
 * and holds no lock: {@link OnlineConnectionStore} has each short one.
 */
@ApplicationScoped
public class OnlineConnections {
  @Inject OnlineConnectionStore store;
  @Inject PayMongoClient payMongo;
  @Inject SecretBox box;
  @Inject Tenants tenants;

  @ConfigProperty(name = "county.public-url")
  String publicUrl;

  public OnlineRecords.Connection status(String subject) {
    return store.status(tenants.caller(subject));
  }

  /**
   * Registers an endpoint of county's with the key, then keeps the key and what the endpoint signs
   * with, in the place of the account before. The key already there registers nothing.
   */
  public OnlineRecords.Connection connect(String subject, Secret key) {
    var mode = Refusal.within("secretKey", () -> OnlineRules.mode(key));
    if (!box.available())
      throw Refusal.unavailable("Online payments are not set up on this server");
    var caller = tenants.caller(subject);
    var same = store.of(caller, key);
    if (same.isPresent()) return same.get();
    String hook = Tokens.random();
    var endpoint = endpoint(key, hook);
    return store.connected(caller, new OnlineConnectionStore.Account(hook, mode, key, endpoint));
  }

  /**
   * Ends the account there is, if any. PayMongo is told nothing: what is already open there stays
   * payable, and its events are still verified.
   */
  public OnlineRecords.Connection disconnect(String subject) {
    return store.disconnected(tenants.caller(subject));
  }

  private PayMongoClient.Webhook endpoint(Secret key, String hook) {
    try {
      return payMongo.registerWebhook(
          key, publicUrl.replaceAll("/$", "") + "/api/webhooks/paymongo/" + hook);
    } catch (ProviderFailure e) {
      throw switch (e.kind()) {
        case KEY_REJECTED -> Refusal.field("secretKey", "PayMongo did not accept this key");
        case UNAVAILABLE ->
            Refusal.unavailable(
                "PayMongo could not confirm this key. Nothing was changed. Try again.");
      };
    }
  }
}
