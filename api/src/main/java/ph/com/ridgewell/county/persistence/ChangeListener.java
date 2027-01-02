package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.SQLException;
import java.time.Duration;
import javax.sql.DataSource;

/** Hears from the database which businesses were written to (ADR 0029). */
@ApplicationScoped
public class ChangeListener {
  @Inject DataSource source;
  @Inject LiveStreams streams;

  public void open() throws SQLException {
    throw new UnsupportedOperationException();
  }

  public int hear(Duration atMost) throws SQLException {
    throw new UnsupportedOperationException();
  }

  public void close() {}
}
