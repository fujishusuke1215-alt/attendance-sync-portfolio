package jp.example.attendance.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class EventAttendanceCsvTest {
  @Test
  void preservesUtf8AndCsvDelimitersAndWritesJstTimeOnlyForPresentEmployees() {
    byte[] bytes =
        EventAttendanceCsv.format(
            List.of(
                new EventAttendanceCsv.Row(
                    "社員,\"雪\"",
                    List.of("営業本部", "法人営業部"),
                    Instant.parse("2026-12-05T15:03:12.123456Z")),
                new EventAttendanceCsv.Row("佐藤\n花", List.of(), null)));
    assertThat(bytes).startsWith((byte) 0xef, (byte) 0xbb, (byte) 0xbf);
    assertThat(new String(bytes, StandardCharsets.UTF_8))
        .isEqualTo(
            "\uFEFF区分,氏名,所属,受付時刻\r\n"
                + "出席,\"社員,\"\"雪\"\"\",営業本部・法人営業部,2026-12-06 00:03:12\r\n"
                + "欠席,\"佐藤\n花\",,\r\n");
  }

  @Test
  void prefixesNamesAndDepartmentsThatCouldBeInterpretedAsSpreadsheetFormulas() {
    byte[] bytes =
        EventAttendanceCsv.format(
            List.of(
                new EventAttendanceCsv.Row(" =1+1", List.of("@班"), null),
                new EventAttendanceCsv.Row("\t社員", List.of("-部署"), null),
                new EventAttendanceCsv.Row("+社員", List.of("\r部署"), null)));
    assertThat(new String(bytes, StandardCharsets.UTF_8))
        .isEqualTo(
            "\uFEFF区分,氏名,所属,受付時刻\r\n"
                + "欠席,' =1+1,'@班,\r\n"
                + "欠席,'\t社員,'-部署,\r\n"
                + "欠席,'+社員,\"'\r部署\",\r\n");
  }
}
