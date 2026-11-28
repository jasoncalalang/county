package ph.com.ridgewell.county.domain;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * What a service returns: one record for each view the API sends, with the same components in the
 * same order but typed values (times, dates, enums) instead of wire text. The {@code api} package
 * turns them into views; they carry no tenant id.
 */
public final class Results {
  private Results() {}

  public record User(long id, String displayName, String email) {}

  public record Me(String subject, User user, Business tenant) {}

  public record Business(long id, String name, LocalTime cutoff, List<Integer> deliveryDays) {}

  public record SettingsPreview(LocalDate deliveryDate, String timeZone) {}
}
