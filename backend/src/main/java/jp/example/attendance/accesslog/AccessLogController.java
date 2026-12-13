package jp.example.attendance.accesslog;

import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import jp.example.attendance.accesslog.AccessLogModels.ImportSummary;
import jp.example.attendance.accesslog.AccessLogModels.Reconciliation;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class AccessLogController {
  private static final int MAX_UPLOAD_BYTES = 20 * 1024 * 1024;
  private final AccessLogService service;

  AccessLogController(AccessLogService service) {
    this.service = service;
  }

  @PostMapping(path = "/admin/access-log-imports", consumes = "text/csv")
  ImportSummary upload(@AuthenticationPrincipal Identity identity, HttpServletRequest request) {
    service.requireImportPermission(identity.employeeId());
    return service.upload(identity.employeeId(), readLimited(request));
  }

  @GetMapping("/admin/access-log-imports")
  List<ImportSummary> history(@AuthenticationPrincipal Identity identity) {
    return service.history(identity.employeeId());
  }

  @GetMapping("/access-log-reconciliation")
  Reconciliation reconcile(
      @AuthenticationPrincipal Identity identity,
      @RequestParam(name = "from", required = false) String from,
      @RequestParam(name = "to", required = false) String to) {
    return service.reconcile(identity.employeeId(), from, to);
  }

  static byte[] readLimited(HttpServletRequest request) {
    if (request.getContentLengthLong() > MAX_UPLOAD_BYTES) throw tooLarge();
    try (var input = request.getInputStream();
        var output = new ByteArrayOutputStream()) {
      byte[] buffer = new byte[8192];
      int total = 0;
      int count;
      while ((count = input.read(buffer)) != -1) {
        total += count;
        if (total > MAX_UPLOAD_BYTES) throw tooLarge();
        output.write(buffer, 0, count);
      }
      return output.toByteArray();
    } catch (IOException ignored) {
      throw new ErrorResponseException(
          HttpStatus.BAD_REQUEST,
          ApiProblems.create(
              HttpStatus.BAD_REQUEST,
              "invalid_access_log_csv",
              "The CSV could not be read. Select a valid UTF-8 or Shift_JIS CSV file."),
          null);
    }
  }

  private static ErrorResponseException tooLarge() {
    return new ErrorResponseException(
        HttpStatusCode.valueOf(413),
        ApiProblems.create(
            HttpStatusCode.valueOf(413),
            "access_log_too_large",
            "CSV files must be 20 MiB or smaller."),
        null);
  }
}
