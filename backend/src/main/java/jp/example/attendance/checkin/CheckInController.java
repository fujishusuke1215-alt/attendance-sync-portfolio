package jp.example.attendance.checkin;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.regex.Pattern;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/me/check-ins")
class CheckInController {
  private static final Pattern MONTH_FORMAT = Pattern.compile("[0-9]{4}-(0[1-9]|1[0-2])");

  private final CheckInService service;

  CheckInController(CheckInService service) {
    this.service = service;
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  ResponseEntity<CheckIn> checkIn(
      @AuthenticationPrincipal Identity identity, @RequestBody CheckInRequest request) {
    JsonNode qrToken = request.qrToken();
    String token = qrToken != null && qrToken.isString() ? qrToken.stringValue() : null;
    var result = service.checkIn(identity, token);
    return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
        .body(result.checkIn());
  }

  @GetMapping("/today")
  TodayResponse today(@AuthenticationPrincipal Identity identity) {
    var result = service.today(identity);
    return result
        .checkIn()
        .map(checkIn -> new TodayResponse(result.date(), "checked_in", checkIn.checkedAt()))
        .orElseGet(() -> new TodayResponse(result.date(), "not_yet", null));
  }

  @GetMapping
  MonthResponse month(@AuthenticationPrincipal Identity identity, @RequestParam String month) {
    if (!MONTH_FORMAT.matcher(month).matches() || month.startsWith("0000")) {
      throw new ErrorResponseException(
          HttpStatus.BAD_REQUEST,
          ApiProblems.create(
              HttpStatus.BAD_REQUEST,
              "invalid_request",
              "month must use YYYY-MM with a year from 0001 to 9999."),
          null);
    }
    var yearMonth = YearMonth.parse(month);
    return new MonthResponse(yearMonth.toString(), service.month(identity, yearMonth));
  }

  @ExceptionHandler(CheckInService.UnavailableIdentity.class)
  ProblemDetail unavailableIdentity() {
    return ApiProblems.create(
        HttpStatus.FORBIDDEN,
        "identity_unavailable",
        "This identity is not currently eligible for personal check-in access.");
  }

  @ExceptionHandler(CheckInService.InvalidQr.class)
  ProblemDetail invalidQr(CheckInService.InvalidQr error) {
    if (error.reason() == CheckInService.QrFailure.FORMAT) {
      return ApiProblems.create(
          HttpStatus.BAD_REQUEST,
          "invalid_qr_format",
          "qrToken must be a 22-character URL-safe string.");
    }
    return ApiProblems.create(HttpStatus.GONE, "invalid_qr", "The QR token is no longer valid.");
  }

  record CheckInRequest(JsonNode qrToken) {}

  record TodayResponse(LocalDate date, String status, Instant checkedAt) {}

  record MonthResponse(String month, List<CheckIn> items) {}
}
