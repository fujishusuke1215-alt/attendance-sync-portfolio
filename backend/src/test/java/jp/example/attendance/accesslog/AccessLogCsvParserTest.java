package jp.example.attendance.accesslog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class AccessLogCsvParserTest {
  private final AccessLogCsvParser parser = new AccessLogCsvParser(new DemoAccessCardResolver());

  private AccessLogCsvParser.Parsed parse(byte[] input) {
    return parser.parse(input, DemoAccessCardResolver.candidateEmployeeIds());
  }

  @Test
  void acceptsUtf8AndShiftJisAndCollapsesCardsToOneEmployeeDay() {
    String csv =
        "通行日時：2099/06/11 00:00 ～ 2099/06/20 23:59\r\n"
            + "通行日時,通行内容,個人番号\r\n"
            + "2099/06/18 00:05,入室,DEMO-CARD-A-1\r\n"
            + "2099/06/18 00:10,入室,DEMO-CARD-A-1\r\n"
            + "2099/06/18 08:59,入室,DEMO-CARD-A-2\r\n";

    for (Charset charset : new Charset[] {StandardCharsets.UTF_8, Charset.forName("windows-31j")}) {
      var parsed = parse(csv.getBytes(charset));
      assertThat(parsed.periodStart()).isEqualTo(LocalDate.of(2099, 6, 11));
      assertThat(parsed.entries()).hasSize(1);
      assertThat(parsed.entries().getFirst().date()).isEqualTo(LocalDate.of(2099, 6, 18));
      assertThat(parsed.entries().getFirst().firstEntryAt().toString())
          .isEqualTo("2099-06-17T15:05:00Z");
    }
  }

  @Test
  void rejectsUnrecognizedOrMalformedCsvWithoutIncludingInput() {
    assertThatThrownBy(() -> parse("not a csv".getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(AccessLogCsvParser.InvalidCsv.class)
        .hasMessage(null);
  }

  @Test
  void checksBothPeriodTimesIncludingOptionalSeconds() {
    String header = "通行日時：2024/02/21 0:00:00～2024/02/29 23:59:59\n通行日時,通行内容,個人番号\n";
    var leapMonth = parse(header.getBytes(StandardCharsets.UTF_8));
    assertThat(leapMonth.periodEnd()).isEqualTo(LocalDate.of(2024, 2, 29));
    for (String invalid :
        List.of(
            header.replace("0:00:00", "24:00:00"),
            header.replace("0:00:00", "0:60:00"),
            header.replace("23:59:59", "99:59:59"),
            header.replace("23:59:59", "23:59:60"),
            header.replace("23:59:59", "23:59:590"),
            header.replace("23:59:59", "23:599"),
            header.replace("23:59:59", "23:59:5"),
            header.replace("23:59:59", "23:59:59:00"),
            header.replace("2024/02/29", "2024/02/30"))) {
      assertThatThrownBy(() -> parse(invalid.getBytes(StandardCharsets.UTF_8)))
          .isInstanceOf(AccessLogCsvParser.InvalidCsv.class);
    }
  }

  @Test
  void acceptsPrefixedPartialDaysAndStillUsesCalendarDatesForEntries() {
    for (String separator : List.of("～", "〜", "~")) {
      String csv =
          "通行日時: 対象期間 2024/02/21\t8:30 "
              + separator
              + " 2024/02/29 18:00:00\n通行日時,通行内容,個人番号\n"
              + "2024/02/21 00:00,入室,DEMO-CARD-A-1\n"
              + "2024/02/29 23:59:59,入室,DEMO-CARD-A-2";
      var parsed = parse(csv.getBytes(StandardCharsets.UTF_8));
      assertThat(parsed.entries()).hasSize(2);
      assertThat(parsed.parseErrorCount()).isZero();
    }
  }

  @Test
  void preservesQuotedNewlinesEscapesAndValidationOfUnusedColumns() {
    String csv =
        "通行日時：2099/06/11 00:00 ～ 2099/06/20 23:59\r通行日時,通行内容,個人番号,備考\r\n"
            + "2099/06/18 09:30,入室,DEMO-CARD-A-1,\"メモ,\r\n\"\"例\"\"\"\n"
            + "\"2099/06/18 08:30\",\"入室\",\"DEMO-CARD-A-2\",\n"
            + ",,, \n,,,メモのみ\n"
            + "2099/06/18 08:00,入室,\"未解決,1\"\n"
            + "2099/06/19 08:00,入室,\"未解決,1\"";
    var parsed = parse(csv.getBytes(StandardCharsets.UTF_8));
    assertThat(parsed.sourceRowCount()).isEqualTo(5);
    assertThat(parsed.parseErrorCount()).isEqualTo(1);
    assertThat(parsed.unresolvedCardCount()).isEqualTo(1);
    assertThat(parsed.entries()).hasSize(1);
    assertThat(parsed.entries().getFirst().firstEntryAt().toString())
        .isEqualTo("2099-06-17T23:30:00Z");
    for (String invalid : List.of(",\"未完了", ",\"完了\"余分", ",途\"中")) {
      assertThatThrownBy(() -> parse((csv + invalid).getBytes(StandardCharsets.UTF_8)))
          .isInstanceOf(AccessLogCsvParser.InvalidCsv.class)
          .hasMessage(null);
    }
  }

  @Test
  void acceptsTheThreeMonthlyPeriodPartitionsAndRejectsOtherRanges() {
    for (String period :
        List.of(
            "2099/06/01 00:00 ～ 2099/06/10 23:59",
            "2099/06/11 00:00 ～ 2099/06/20 23:59",
            "2099/06/21 00:00 ～ 2099/06/30 23:59")) {
      assertThat(parse(("通行日時：" + period + "\n通行日時,通行内容,個人番号\n").getBytes(StandardCharsets.UTF_8)))
          .isNotNull();
    }

    assertThatThrownBy(
            () ->
                parse(
                    ("通行日時：2099/06/02 00:00 ～ 2099/06/10 23:59\n" + "通行日時,通行内容,個人番号\n")
                        .getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(AccessLogCsvParser.InvalidCsv.class);
  }
}
