package ph.com.ridgewell.county.domain;

import java.time.ZoneId;

/** The one time county keeps, for its cut-offs, its days and its texts. */
public final class Manila {
  private Manila() {}

  public static final ZoneId ZONE = ZoneId.of("Asia/Manila");
}
