package jp.example.attendance.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class ApiErrorHandler extends ResponseEntityExceptionHandler {
  private static final Logger LOG = LoggerFactory.getLogger(ApiErrorHandler.class);

  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception exception,
      Object body,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    Object problem =
        switch (status.value()) {
          case 400 ->
              exception instanceof ErrorResponseException error
                      && error.getBody().getProperties() != null
                      && error.getBody().getProperties().containsKey("code")
                  ? error.getBody()
                  : ApiProblems.create(
                      HttpStatus.BAD_REQUEST,
                      "invalid_request",
                      "Check the request body and query parameters.");
          case 405 ->
              ApiProblems.create(
                  HttpStatus.METHOD_NOT_ALLOWED,
                  "method_not_allowed",
                  "This HTTP method is not supported for the resource.");
          case 415 ->
              ApiProblems.create(
                  HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                  "unsupported_media_type",
                  "Provide the request body as application/json.");
          default -> body;
        };
    return super.handleExceptionInternal(exception, problem, headers, status, request);
  }

  @ExceptionHandler({
    DataAccessResourceFailureException.class,
    CannotCreateTransactionException.class
  })
  ProblemDetail databaseUnavailable(RuntimeException error) {
    LOG.warn("Database operation unavailable ({})", error.getClass().getSimpleName());
    return ApiProblems.create(
        HttpStatus.SERVICE_UNAVAILABLE,
        "database_unavailable",
        "The database is temporarily unavailable.");
  }

  @ExceptionHandler(DataAccessException.class)
  ProblemDetail databaseError(DataAccessException error) {
    LOG.error("Database operation failed ({})", error.getClass().getSimpleName());
    return ApiProblems.create(
        HttpStatus.INTERNAL_SERVER_ERROR,
        "storage_error",
        "The database operation could not be completed.");
  }
}
