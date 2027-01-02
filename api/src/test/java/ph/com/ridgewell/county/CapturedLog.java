package ph.com.ridgewell.county;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.jboss.logmanager.ExtLogRecord;

/** What is logged while this is open, each line as {@code "LEVEL text"}. */
public final class CapturedLog extends Handler implements AutoCloseable {
  private final List<String> lines = new CopyOnWriteArrayList<>();
  private final Logger logger;

  /** What a class logs. */
  public CapturedLog(Class<?> of) {
    this(of.getName());
  }

  private CapturedLog(String name) {
    logger = Logger.getLogger(name);
    logger.addHandler(this);
  }

  /** What anything logs, in county or under it. */
  public static CapturedLog ofEverything() {
    return new CapturedLog("");
  }

  public List<String> lines() {
    return List.copyOf(lines);
  }

  @Override
  public void publish(LogRecord record) {
    String line = record.getLevel() + " " + ExtLogRecord.wrap(record).getFormattedMessage();
    if (record.getThrown() == null) lines.add(line);
    else {
      // As a log prints it: with the message of every cause and every suppressed exception.
      var thrown = new StringWriter();
      record.getThrown().printStackTrace(new PrintWriter(thrown, true));
      lines.add(line + "\n" + thrown);
    }
  }

  @Override
  public void flush() {}

  @Override
  public void close() {
    logger.removeHandler(this);
  }
}
