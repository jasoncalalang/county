package ph.com.ridgewell.county.api;

/** The PayMongo connections of a business as stored (plan PI17). */
final class OnlineFixtures {
  private OnlineFixtures() {}

  /** A connection with this hook; its sealed values are no secret and open under no key. */
  static final String CONNECTION =
      "INSERT INTO payment_connection(tenant_id,hook,live,key_sealed,webhook_sealed,"
          + "provider_webhook_id,connected_at,ended_at) VALUES (?,?,false,?,'v1.none.none',"
          + "'hook_fixture',now(),?::timestamptz)";
}
