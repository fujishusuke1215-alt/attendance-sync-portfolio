package jp.example.attendance.accesslog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.Charset;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class AccessLogCsvParserTest {
  private final AccessLogCsvParser parser = new AccessLogCsvParser(new DemoAccessCardResolver());

  @Test
  void acceptsUtf8AndShiftJisAndCollapsesCardsToOneEmployeeDay() {
    String csv =
        "通行日時：2099/06/11 00:00 ～ 2099/06/20 23:59\r\n"
            + "通行日時,通行内容,個人番号\r\n"
            + "2099/06/18 00:05,入室,DEMO-CARD-A-1\r\n"
            + "2099/06/18 00:10,入室,DEMO-CARD-A-1\r\n"
            + "2099/06/18 08:59,入室,DEMO-CARD-A-2\r\n";

    for (Charset charset :
        new Charset[] {java.nio.charset.StandardCharsets.UTF_8, Charset.forName("windows-31j")}) {
      var parsed = parser.parse(csv.getBytes(charset));
      assertThat(parsed.periodStart()).isEqualTo(LocalDate.of(2099, 6, 11));
      assertThat(parsed.entries()).hasSize(1);
      assertThat(parsed.entries().getFirst().date()).isEqualTo(LocalDate.of(2099, 6, 18));
      assertThat(parsed.entries().getFirst().firstEntryAt().toString())
          .isEqualTo("2099-06-17T15:05:00Z");
    }
  }

  @Test
  void rejectsUnrecognizedOrMalformedCsvWithoutIncludingInput() {
    assertThatThrownBy(
            () -> parser.parse("not a csv".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
        .isInstanceOf(AccessLogCsvParser.InvalidCsv.class)
        .hasMessage(null);
  }

  @Test
  void acceptsTheThreeMonthlyPeriodPartitionsAndRejectsOtherRanges() {
    for (String period :
        java.util.List.of(
            "2099/06/01 00:00 ～ 2099/06/10 23:59",
            "2099/06/11 00:00 ～ 2099/06/20 23:59",
            "2099/06/21 00:00 ～ 2099/06/30 23:59")) {
      assertThat(
              parser.parse(
                  ("通行日時：" + period + "\n通行日時,通行内容,個人番号\n")
                      .getBytes(java.nio.charset.StandardCharsets.UTF_8)))
          .isNotNull();
    }

    assertThatThrownBy(
            () ->
                parser.parse(
                    ("通行日時：2099/06/02 00:00 ～ 2099/06/10 23:59\n" + "通行日時,通行内容,個人番号\n")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)))
        .isInstanceOf(AccessLogCsvParser.InvalidCsv.class);
  }
}
