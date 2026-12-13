package jp.example.attendance.event;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

final class EventAttendanceCsv {
  private static final String ATTENDANCE_COLUMNS = "区分,氏名,所属,受付時刻\r\n";
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)
          .withZone(ZoneId.of("Asia/Tokyo"));

  private EventAttendanceCsv() {}

  static byte[] format(List<Row> rows) {
    var output = new StringBuilder("\uFEFF").append(ATTENDANCE_COLUMNS);
    for (var row : rows) {
      appendAttendance(output, row);
    }
    return output.toString().getBytes(StandardCharsets.UTF_8);
  }

  static void writeSeries(
      EventAttendanceViewService.SeriesReport report, LocalDate today, OutputStream stream)
      throws IOException {
    var output = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8));
    output.write("\uFEFF開始日,終了日,第N回,イベント名,対象日," + ATTENDANCE_COLUMNS);
    for (var occurrence : report.occurrences()) {
      var prefix =
          new StringBuilder()
              .append(occurrence.startDate())
              .append(',')
              .append(occurrence.endDate())
              .append(',')
              .append(occurrence.occurrenceNumber())
              .append(',');
      appendCell(prefix, occurrence.name());
      LocalDate lastDay = occurrence.endDate().isBefore(today) ? occurrence.endDate() : today;
      for (var day = occurrence.startDate(); !day.isAfter(lastDay); day = day.plusDays(1)) {
        String datePrefix = prefix + "," + day + ",";
        for (var row : report.attendance().forDay(occurrence.id(), day)) {
          var line = new StringBuilder(datePrefix);
          appendAttendance(line, row);
          output.write(line.toString());
        }
      }
    }
    output.flush();
  }

  private static void appendAttendance(StringBuilder output, Row row) {
    boolean present = row.recordedAt() != null;
    output.append(present ? "出席," : "欠席,");
    appendCell(output, row.displayName());
    output.append(',');
    appendCell(output, String.join("・", row.departments()));
    output.append(',');
    if (present) output.append(TIME.format(row.recordedAt()));
    output.append("\r\n");
  }

  private static void appendCell(StringBuilder output, String value) {
    String trimmed = value.stripLeading();
    if (value.startsWith("\t")
        || value.startsWith("\r")
        || value.startsWith("\n")
        || (!trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0)) {
      value = "'" + value;
    }
    if (value.indexOf(',') >= 0
        || value.indexOf('"') >= 0
        || value.indexOf('\r') >= 0
        || value.indexOf('\n') >= 0) {
      output.append('"').append(value.replace("\"", "\"\"")).append('"');
    } else {
      output.append(value);
    }
  }

  record Row(String displayName, List<String> departments, Instant recordedAt) {}
}
