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
import java.util.ArrayList;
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
  private static final String DATE = "(\\d{4}/\\d{2}/\\d{2})";
  private static final Pattern PERIOD =
      Pattern.compile(
          DATE
              + "\\s+\\d{1,2}:\\d{2}(?::\\d{2})?\\s*(?:～|〜|~)\\s*"
              + DATE
              + "\\s+\\d{1,2}:\\d{2}(?::\\d{2})?");
  private static final DateTimeFormatter PERIOD_DATE =
      DateTimeFormatter.ofPattern("uuuu/MM/dd", Locale.ROOT)
          .withResolverStyle(ResolverStyle.STRICT);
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

  Parsed parse(byte[] bytes) {
    String text = decode(bytes);
    List<List<String>> rows = parseRows(text);
    LocalDate periodStart = null;
    LocalDate periodEnd = null;
    boolean headerFound = false;
    long sourceRowCount = 0;
    long parseErrorCount = 0;
    Map<CardDay, FirstEntry> firstPerCardAndDay = new HashMap<>();

    for (int index = 0; index < rows.size(); index++) {
      List<String> row = rows.get(index);
      String occurredText = cell(row, 0);
      String direction = cell(row, 1);
      String cardIdentifier = cell(row, 2);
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
      if (row.stream().allMatch(String::isBlank)) continue;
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
      Instant instant = occurredAt.atZone(TOKYO).toInstant();
      LocalDate day = occurredAt.toLocalDate();
      if (day.isBefore(periodStart) || day.isAfter(periodEnd)) {
        parseErrorCount++;
        continue;
      }
      if (!direction.equals("入室")) continue;
      FirstEntry candidate =
          new FirstEntry(cardIdentifier, day, cards.employeeFor(cardIdentifier), instant);
      firstPerCardAndDay.merge(
          new CardDay(cardIdentifier, day),
          candidate,
          (existing, incoming) ->
              incoming.instant().isBefore(existing.instant()) ? incoming : existing);
    }

    if (!headerFound
        || periodStart == null
        || periodEnd == null
        || !isCanonical(periodStart, periodEnd)) {
      throw new InvalidCsv();
    }

    Map<EmployeeDay, Instant> firstPerEmployeeAndDay = new HashMap<>();
    Set<String> unresolvedCards = new HashSet<>();
    for (FirstEntry first : firstPerCardAndDay.values()) {
      if (first.employeeId() == null) {
        unresolvedCards.add(first.cardIdentifier());
        continue;
      }
      firstPerEmployeeAndDay.merge(
          new EmployeeDay(first.employeeId(), first.day()),
          first.instant(),
          (existing, incoming) -> incoming.isBefore(existing) ? incoming : existing);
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

  private static List<List<String>> parseRows(String text) {
    List<List<String>> rows = new ArrayList<>();
    List<String> row = new ArrayList<>();
    StringBuilder field = new StringBuilder();
    boolean quoted = false;
    boolean quoteClosed = false;
    for (int index = 0; index < text.length(); index++) {
      char value = text.charAt(index);
      if (quoted) {
        if (value == '"') {
          if (index + 1 < text.length() && text.charAt(index + 1) == '"') {
            field.append('"');
            index++;
          } else {
            quoted = false;
            quoteClosed = true;
          }
        } else {
          field.append(value);
        }
      } else if (quoteClosed && value != ',' && value != '\r' && value != '\n') {
        throw new InvalidCsv();
      } else if (value == '"') {
        if (!field.isEmpty()) throw new InvalidCsv();
        quoted = true;
      } else if (value == ',') {
        row.add(field.toString());
        field.setLength(0);
        quoteClosed = false;
      } else if (value == '\r' || value == '\n') {
        row.add(field.toString());
        field.setLength(0);
        rows.add(row);
        row = new ArrayList<>();
        quoteClosed = false;
        if (value == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n') index++;
      } else {
        field.append(value);
      }
    }
    if (quoted) throw new InvalidCsv();
    if (!row.isEmpty() || !field.isEmpty() || quoteClosed) {
      row.add(field.toString());
      rows.add(row);
    }
    return rows;
  }

  private static String cell(List<String> row, int index) {
    return index < row.size() ? row.get(index).trim() : "";
  }

  private static LocalDate[] parsePeriod(String line) {
    Matcher matcher = PERIOD.matcher(line);
    if (!matcher.find()) throw new InvalidCsv();
    try {
      LocalDate start = LocalDate.parse(matcher.group(1), PERIOD_DATE);
      LocalDate end = LocalDate.parse(matcher.group(2), PERIOD_DATE);
      return new LocalDate[] {start, end};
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

  private record CardDay(String cardIdentifier, LocalDate day) {}

  private record EmployeeDay(UUID employeeId, LocalDate day) {}

  private record FirstEntry(
      String cardIdentifier, LocalDate day, UUID employeeId, Instant instant) {}

  static final class InvalidCsv extends RuntimeException {
    private static final long serialVersionUID = 1L;
  }
}
