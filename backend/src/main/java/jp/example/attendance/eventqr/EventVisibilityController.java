package jp.example.attendance.eventqr;

import java.util.List;
import java.util.UUID;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
class EventVisibilityController {
  private final EventVisibilityService service;

  EventVisibilityController(EventVisibilityService service) {
    this.service = service;
  }

  @GetMapping("/event-occurrences/hidden")
  HiddenList hidden(@AuthenticationPrincipal Identity actor) {
    return new HiddenList(service.hidden(actor.employeeId()));
  }

  @PostMapping("/event-occurrences/{occurrenceId}/hide")
  Change hide(@AuthenticationPrincipal Identity actor, @PathVariable("occurrenceId") UUID id) {
    return new Change(service.change(actor.employeeId(), id, true));
  }

  @PostMapping("/event-occurrences/{occurrenceId}/restore")
  Change restore(@AuthenticationPrincipal Identity actor, @PathVariable("occurrenceId") UUID id) {
    return new Change(service.change(actor.employeeId(), id, false));
  }

  @GetMapping("/event-series/hidden")
  HiddenSeriesList hiddenSeries(@AuthenticationPrincipal Identity actor) {
    return new HiddenSeriesList(service.hiddenSeries(actor.employeeId()));
  }

  @PostMapping("/event-series/{seriesId}/hide")
  Change hideSeries(@AuthenticationPrincipal Identity actor, @PathVariable("seriesId") UUID id) {
    return new Change(service.changeSeries(actor.employeeId(), id, true));
  }

  @PostMapping("/event-series/{seriesId}/restore")
  Change restoreSeries(@AuthenticationPrincipal Identity actor, @PathVariable("seriesId") UUID id) {
    return new Change(service.changeSeries(actor.employeeId(), id, false));
  }

  @ExceptionHandler(EventVisibilityService.Rejected.class)
  ProblemDetail rejected(EventVisibilityService.Rejected error) {
    return switch (error.reason()) {
      case DENIED ->
          ApiProblems.create(
              HttpStatus.FORBIDDEN, "access_denied", "An active administrator is required.");
      case MISSING ->
          ApiProblems.create(
              HttpStatus.NOT_FOUND,
              "event_occurrence_not_found",
              "The event occurrence was not found.");
      case SERIES_MISSING ->
          ApiProblems.create(
              HttpStatus.NOT_FOUND, "event_series_not_found", "The event series was not found.");
      case SERIES_HIDDEN ->
          ApiProblems.create(
              HttpStatus.CONFLICT, "event_series_hidden", "Restore the event series first.");
    };
  }

  record HiddenList(List<EventVisibilityRepository.HiddenOccurrence> occurrences) {}

  record HiddenSeriesList(List<EventVisibilityRepository.HiddenSeries> series) {}

  record Change(boolean changed) {}
}
