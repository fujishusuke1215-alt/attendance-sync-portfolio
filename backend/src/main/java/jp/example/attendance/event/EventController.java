package jp.example.attendance.event;

import java.util.List;
import java.util.UUID;
import jp.example.attendance.event.EventService.EventInput;
import jp.example.attendance.event.EventService.OccurrenceView;
import jp.example.attendance.event.EventService.SeriesNameView;
import jp.example.attendance.event.EventService.SeriesView;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/admin")
class EventController {
  private final EventService service;

  EventController(EventService service) {
    this.service = service;
  }

  @GetMapping("/events")
  Events events(@AuthenticationPrincipal Identity identity) {
    return new Events(service.list(identity.employeeId()));
  }

  @PostMapping(path = "/events", consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  SeriesView create(@AuthenticationPrincipal Identity identity, @RequestBody EventRequest request) {
    return service.create(identity.employeeId(), request.input());
  }

  @PostMapping(
      path = "/event-series/{seriesId}/events",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  OccurrenceView add(
      @AuthenticationPrincipal Identity identity,
      @PathVariable UUID seriesId,
      @RequestBody EventRequest request) {
    return service.add(identity.employeeId(), seriesId, request.input());
  }

  @PutMapping(path = "/event-series/{seriesId}", consumes = MediaType.APPLICATION_JSON_VALUE)
  SeriesNameView rename(
      @AuthenticationPrincipal Identity identity,
      @PathVariable("seriesId") UUID id,
      @RequestBody SeriesNameRequest request) {
    return service.renameSeries(
        identity.employeeId(), id, text(request.name()), text(request.expectedRevision()));
  }

  @PutMapping(
      path = "/event-occurrences/{occurrenceId}",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  OccurrenceView edit(
      @AuthenticationPrincipal Identity identity,
      @PathVariable("occurrenceId") UUID id,
      @RequestBody OccurrenceEditRequest request) {
    return service.edit(
        identity.employeeId(),
        id,
        new EventInput(text(request.name()), text(request.startDate()), text(request.endDate())),
        text(request.expectedRevision()));
  }

  @ExceptionHandler(EventService.Rejected.class)
  ProblemDetail rejected(EventService.Rejected error) {
    return switch (error.reason()) {
      case ACCESS_DENIED ->
          ApiProblems.create(
              HttpStatus.FORBIDDEN, "access_denied", "An active administrator is required.");
      case INVALID_EVENT ->
          ApiProblems.create(
              HttpStatus.BAD_REQUEST,
              "invalid_event",
              "Provide a valid name and event date range.");
      case SERIES_NOT_FOUND ->
          ApiProblems.create(
              HttpStatus.NOT_FOUND, "event_series_not_found", "The event series was not found.");
      case OCCURRENCE_NOT_FOUND ->
          ApiProblems.create(
              HttpStatus.NOT_FOUND, "event_occurrence_not_found", "The occurrence was not found.");
      case INVALID_REVISION ->
          ApiProblems.create(
              HttpStatus.BAD_REQUEST, "invalid_request", "Provide the edit revision.");
      case EDIT_CONFLICT ->
          ApiProblems.create(
              HttpStatus.CONFLICT,
              "event_edit_conflict",
              "Reload the latest event before editing.");
      case HIDDEN ->
          ApiProblems.create(
              HttpStatus.CONFLICT,
              "event_occurrence_hidden",
              "Restore the occurrence before editing.");
      case SERIES_HIDDEN ->
          ApiProblems.create(
              HttpStatus.CONFLICT, "event_series_hidden", "Restore the event series first.");
      case PAST_DATE ->
          ApiProblems.create(
              HttpStatus.CONFLICT,
              "event_edit_past_date",
              "An upcoming occurrence must keep a start date on or after today in Japan.");
      case START_LOCKED ->
          ApiProblems.create(
              HttpStatus.CONFLICT,
              "event_edit_start_locked",
              "An occurrence in progress cannot change its start date.");
      case END_SHORTENED ->
          ApiProblems.create(
              HttpStatus.CONFLICT,
              "event_edit_end_shortened",
              "An occurrence in progress cannot shorten its end date.");
      case PERIOD_ENDED ->
          ApiProblems.create(
              HttpStatus.CONFLICT,
              "event_edit_period_ended",
              "An ended occurrence cannot change its dates.");
    };
  }

  record Events(List<SeriesView> series) {}

  record SeriesNameRequest(JsonNode name, JsonNode expectedRevision) {}

  record OccurrenceEditRequest(
      JsonNode name, JsonNode startDate, JsonNode endDate, JsonNode expectedRevision) {}

  private static String text(JsonNode node) {
    return node != null && node.isString() ? node.stringValue() : "";
  }

  record EventRequest(JsonNode name, JsonNode startDate, JsonNode endDate) {
    EventInput input() {
      return new EventInput(
          text(name), text(startDate), endDate == null || endDate.isNull() ? null : text(endDate));
    }
  }
}
