package jp.example.attendance.accesslog;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
class AccessLogCsvParser {
  private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");
  // Matches the Shift_JIS/WHATWG (Windows-31J) codec used by the source system.
  private static final Charset SHIFT_JIS = Charset.forName("windows-31j");
  private static final String PERIOD_TIMESTAMP =
      "(?<!\\d)(\\d{4}/\\d{2}/\\d{2})\\s+(\\d{1,2}:\\d{2}(?::\\d{2})?)";
  private static final Pattern PERIOD =
      Pattern.compile(PERIOD_TIMESTAMP + "\\s*[～〜~]\\s*" + PERIOD_TIMESTAMP + "\\z");
  private static final DateTimeFormatter OCCURRED_AT =
      new DateTimeFormatterBuilder()
          .appendPattern("uuuu/M/d H:mm")
          .optionalStart()
          .appendPattern(":ss")
          .optionalEnd()
          .toFormatter(Locale.ROOT)
          .withResolverStyle(ResolverStyle.STRICT);

  private final DemoAccessCardResolver cards;

  AccessLogCsvParser(DemoAccessCardResolver cards) {
    this.cards = cards;
  }

  Parsed parse(byte[] bytes, Set<UUID> existingEmployees) {
    var rows = new CsvRows(decode(bytes));
    LocalDate periodStart = null;
    LocalDate periodEnd = null;
    boolean headerFound = false;
    long sourceRowCount = 0;
    long parseErrorCount = 0;
    Map<EmployeeDay, Instant> firstPerEmployeeAndDay = new HashMap<>();
    Set<String> unresolvedCards = new HashSet<>();

    for (CsvRow row = rows.next(); row != null; row = rows.next()) {
      String occurredText = row.occurredText();
      String direction = row.direction();
      String cardIdentifier = row.cardIdentifier();
      if (!headerFound) {
        if (periodStart == null
            && (occurredText.startsWith("通行日時：") || occurredText.startsWith("通行日時:"))) {
          LocalDate[] period = parsePeriod(occurredText);
          periodStart = period[0];
          periodEnd = period[1];
        }
        if (occurredText.equals("通行日時")
            && direction.equals("通行内容")
            && cardIdentifier.equals("個人番号")) {
          headerFound = true;
        }
        continue;
      }
      if (row.blank()) continue;
      sourceRowCount++;
      if (periodStart == null) throw new InvalidCsv();

      LocalDateTime occurredAt;
      try {
        occurredAt = LocalDateTime.parse(occurredText, OCCURRED_AT);
      } catch (DateTimeParseException ignored) {
        parseErrorCount++;
        continue;
      }
      if (cardIdentifier.isBlank()) {
        parseErrorCount++;
        continue;
      }
      LocalDate day = occurredAt.toLocalDate();
      if (day.isBefore(periodStart) || day.isAfter(periodEnd)) {
        parseErrorCount++;
        continue;
      }
      if (!direction.equals("入室")) continue;
      UUID employee = cards.employeeFor(cardIdentifier, existingEmployees);
      if (employee == null) {
        unresolvedCards.add(cardIdentifier);
        continue;
      }
      firstPerEmployeeAndDay.merge(
          new EmployeeDay(employee, day),
          occurredAt.atZone(TOKYO).toInstant(),
          (existing, incoming) -> incoming.isBefore(existing) ? incoming : existing);
    }

    if (!headerFound
        || periodStart == null
        || periodEnd == null
        || !isCanonical(periodStart, periodEnd)) {
      throw new InvalidCsv();
    }

    List<Entry> entries =
        firstPerEmployeeAndDay.entrySet().stream()
            .map(
                entry ->
                    new Entry(entry.getKey().employeeId(), entry.getKey().day(), entry.getValue()))
            .sorted(Comparator.comparing(Entry::date).thenComparing(Entry::employeeId))
            .toList();
    return new Parsed(
        periodStart, periodEnd, sourceRowCount, parseErrorCount, unresolvedCards.size(), entries);
  }

  private static String decode(byte[] bytes) {
    byte[] input =
        bytes.length >= 3
                && (bytes[0] & 0xff) == 0xef
                && (bytes[1] & 0xff) == 0xbb
                && (bytes[2] & 0xff) == 0xbf
            ? java.util.Arrays.copyOfRange(bytes, 3, bytes.length)
            : bytes;
    try {
      return decode(input, StandardCharsets.UTF_8);
    } catch (CharacterCodingException ignored) {
      try {
        return decode(input, SHIFT_JIS);
      } catch (CharacterCodingException invalid) {
        throw new InvalidCsv();
      }
    }
  }

  private static String decode(byte[] bytes, Charset charset) throws CharacterCodingException {
    return charset
        .newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString();
  }

  private record CsvRow(
      String occurredText, String direction, String cardIdentifier, boolean blank) {}

  /**
   * Keep only the three required columns, but validate quotes and blankness across the whole row.
   */
  private static final class CsvRows {
    private final String text;
    private int index;

    CsvRows(String text) {
      this.text = text;
    }

    CsvRow next() {
      if (index == text.length()) return null;
      String[] cells = {"", "", ""};
      int column = 0;
      boolean blank = true;
      var field = new StringBuilder();
      boolean quoted = false;
      boolean quoteClosed = false;
      while (true) {
        boolean atEnd = index == text.length();
        char value = atEnd ? '\n' : text.charAt(index++);
        if (quoted) {
          if (atEnd) throw new InvalidCsv();
          if (value != '"') {
            field.append(value);
          } else if (index < text.length() && text.charAt(index) == '"') {
            field.append('"');
            index++;
          } else {
            quoted = false;
            quoteClosed = true;
          }
        } else if (value == ',' || value == '\r' || value == '\n') {
          String cell = field.toString();
          if (column < cells.length) cells[column] = cell.trim();
          if (!cell.isBlank()) blank = false;
          if (value != ',') {
            if (value == '\r' && index < text.length() && text.charAt(index) == '\n') index++;
            return new CsvRow(cells[0], cells[1], cells[2], blank);
          }
          column++;
          field.setLength(0);
          quoteClosed = false;
        } else if (quoteClosed) {
          throw new InvalidCsv();
        } else if (value == '"') {
          if (!field.isEmpty()) throw new InvalidCsv();
          quoted = true;
        } else {
          field.append(value);
        }
      }
    }
  }

  private static LocalDate[] parsePeriod(String line) {
    Matcher matcher = PERIOD.matcher(line);
    if (!matcher.find()) throw new InvalidCsv();
    try {
      // Validate the source times, but the replacement still covers both entire calendar dates.
      var start = LocalDateTime.parse(matcher.group(1) + " " + matcher.group(2), OCCURRED_AT);
      var end = LocalDateTime.parse(matcher.group(3) + " " + matcher.group(4), OCCURRED_AT);
      return new LocalDate[] {start.toLocalDate(), end.toLocalDate()};
    } catch (DateTimeParseException ignored) {
      throw new InvalidCsv();
    }
  }

  private static boolean isCanonical(LocalDate start, LocalDate end) {
    if (end.isBefore(start)) return false;
    return switch (start.getDayOfMonth()) {
      case 1 -> end.equals(start.withDayOfMonth(10));
      case 11 -> end.equals(start.withDayOfMonth(20));
      case 21 -> end.equals(start.withDayOfMonth(start.lengthOfMonth()));
      default -> false;
    };
  }

  record Parsed(
      LocalDate periodStart,
      LocalDate periodEnd,
      long sourceRowCount,
      long parseErrorCount,
      long unresolvedCardCount,
      List<Entry> entries) {}

  record Entry(UUID employeeId, LocalDate date, Instant firstEntryAt) {}

  private record EmployeeDay(UUID employeeId, LocalDate day) {}

  static final class InvalidCsv extends RuntimeException {
    private static final long serialVersionUID = 1L;
  }
}
