package jp.example.attendance.accesslog;

import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Observes the request thread at the real CSV parser boundary in AccessLogApiIT. */
@Primary
public final class AccessLogParsingProbe extends AccessLogCsvParser {
  private final DataSource dataSource;
  private volatile Boolean connectionHeld;

  public AccessLogParsingProbe(DemoAccessCardResolver cards, DataSource dataSource) {
    super(cards);
    this.dataSource = dataSource;
  }

  @Override
  Parsed parse(byte[] bytes, Set<UUID> existingEmployees) {
    connectionHeld = TransactionSynchronizationManager.hasResource(dataSource);
    return super.parse(bytes, existingEmployees);
  }

  public Boolean connectionHeld() {
    return connectionHeld;
  }
}
