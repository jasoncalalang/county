package ph.com.ridgewell.county.api;

import java.util.Map;
import java.util.Set;

/**
 * Which tables of a business tell its open dashboards nothing when they are written to, and why
 * (ADR 0029, 2). Every other table with a {@code tenant_id}, and {@code business}, has the trigger
 * of V40. A new table has to be given it, or a row here, before the build passes.
 */
final class LiveTable {
  private LiveTable() {}

  /** What it is about tells by a table of its own, and staff must not learn that it was written. */
  private static final String OWNER_ONLY = "only the owner reads it";

  private static final String OWN = "a member's own, which changes nothing for anybody else";

  static final Map<String, String> SILENT =
      Map.of(
          "audit_entry", OWNER_ONLY,
          "audit_change", OWNER_ONLY,
          "staff_invitation", OWNER_ONLY,
          "import_batch", OWNER_ONLY,
          "payment_connection", OWNER_ONLY,
          "sms_connection", OWNER_ONLY,
          "sms_message", OWNER_ONLY,
          "email_delivery", "nobody reads it",
          "notification_read", OWN,
          "notification_setting", OWN);

  /** Those that tell of a new row only: that a round has seen to one shows on no screen. */
  static final Set<String> NEW_ROWS_ONLY = Set.of("notification");
}
