package jp.example.attendance.admin;

import jakarta.servlet.http.HttpServletRequest;
import jp.example.attendance.admin.PermissionModels.AuditPage;
import jp.example.attendance.admin.PermissionModels.Change;
import jp.example.attendance.admin.PermissionModels.Directory;
import jp.example.attendance.admin.PermissionModels.Permission;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
class PermissionController {
  private final PermissionService service;

  private final PermissionAuditService auditService;

  PermissionController(PermissionService service, PermissionAuditService auditService) {
    this.service = service;
    this.auditService = auditService;
  }

  @GetMapping("/permissions")
  Directory directory(@AuthenticationPrincipal Identity identity) {
    return service.directory(identity.employeeId()).orElseThrow(PermissionController::denied);
  }

  @GetMapping("/permission-audit")
  AuditPage audit(
      @AuthenticationPrincipal Identity identity,
      @RequestParam(name = "before", required = false) String before) {
    try {
      return auditService
          .audit(identity.employeeId(), before)
          .orElseThrow(PermissionController::denied);
    } catch (PermissionAuditService.InvalidAuditCursor ignored) {
      throw problem(HttpStatus.BAD_REQUEST, "invalid_request", "Provide a valid audit cursor.");
    }
  }

  @RequestMapping(
      path = "/employees/{employeeId}/administrator",
      method = {RequestMethod.PUT, RequestMethod.DELETE})
  ChangeResponse administrator(
      @AuthenticationPrincipal Identity identity,
      @PathVariable("employeeId") String employee,
      HttpServletRequest request) {
    return respond(
        service.change(
            identity.employeeId(),
            employee,
            Permission.ADMINISTRATOR,
            null,
            request.getMethod().equals("PUT")));
  }

  @RequestMapping(
      path = "/employees/{employeeId}/event-organizer",
      method = {RequestMethod.PUT, RequestMethod.DELETE})
  ChangeResponse eventOrganizer(
      @AuthenticationPrincipal Identity identity,
      @PathVariable("employeeId") String employee,
      HttpServletRequest request) {
    return respond(
        service.change(
            identity.employeeId(),
            employee,
            Permission.EVENT_ORGANIZER,
            null,
            request.getMethod().equals("PUT")));
  }

  @RequestMapping(
      path = "/employees/{employeeId}/view-grants/{departmentId}",
      method = {RequestMethod.PUT, RequestMethod.DELETE})
  ChangeResponse scope(
      @AuthenticationPrincipal Identity identity,
      @PathVariable("employeeId") String employee,
      @PathVariable("departmentId") String department,
      HttpServletRequest request) {
    return respond(
        service.change(
            identity.employeeId(),
            employee,
            Permission.DEPARTMENT_VIEW,
            department,
            request.getMethod().equals("PUT")));
  }

  private static ChangeResponse respond(Change change) {
    return switch (change) {
      case CHANGED -> new ChangeResponse(true);
      case UNCHANGED -> new ChangeResponse(false);
      case DENIED -> throw denied();
      case BLOCKED ->
          throw problem(
              HttpStatus.CONFLICT, "last_administrator", "An active administrator must remain.");
      case INVALID_TARGET ->
          throw problem(
              HttpStatus.BAD_REQUEST,
              "invalid_request",
              "Check the employee and department identifiers.");
      case TARGET_NOT_FOUND ->
          throw problem(
              HttpStatus.NOT_FOUND,
              "permission_target_not_found",
              "The employee or department was not found.");
    };
  }

  private static ErrorResponseException denied() {
    return problem(HttpStatus.FORBIDDEN, "access_denied", "An active administrator is required.");
  }

  private static ErrorResponseException problem(HttpStatus status, String code, String detail) {
    return new ErrorResponseException(status, ApiProblems.create(status, code, detail), null);
  }

  record ChangeResponse(boolean changed) {}
}
