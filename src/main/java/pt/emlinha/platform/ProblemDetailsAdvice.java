package pt.emlinha.platform;

import java.util.List;
import java.util.NoSuchElementException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import pt.emlinha.shared.InvalidRequestException;
import pt.emlinha.shared.StreamCapacityExceededException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

/**
 * Maps expected failures to RFC 9457 problem details. Never exposes stack traces or exception class
 * names; other exceptions fall through to Spring Boot's default handling.
 */
@RestControllerAdvice
// Ahead of Boot's ProblemDetailsExceptionHandler (spring.mvc.problemdetails.enabled), which also handles some of the
// exceptions below with its own, less caller-friendly details; it keeps the rest (405, 415, bad JSON, 404).
@Order(Ordered.HIGHEST_PRECEDENCE)
class ProblemDetailsAdvice {

  private static final String VALIDATION_DETAIL = "Validation failed";
  private static final String NOT_FOUND_DETAIL = "Resource not found";
  private static final String UNAVAILABLE_DETAIL = "Service temporarily unavailable";
  private static final String RETRY_AFTER_SECONDS = "30";

  @ExceptionHandler(InvalidRequestException.class)
  ProblemDetail handleInvalidRequest(InvalidRequestException exception) {
    // Only this type carries a caller-safe message; other IllegalArgumentExceptions fall through to a 500.
    return problem(HttpStatus.BAD_REQUEST, exception.getMessage());
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ProblemDetail handleValidation(MethodArgumentNotValidException exception) {
    List<String> fields = exception.getBindingResult().getFieldErrors().stream()
        .map(FieldError::getField)
        .distinct()
        .toList();
    ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, VALIDATION_DETAIL);
    problem.setProperty("fields", fields);
    return problem;
  }

  @ExceptionHandler(MissingServletRequestParameterException.class)
  ProblemDetail handleMissingParameter(MissingServletRequestParameterException exception) {
    // Parameter names come from our own signatures, not from the caller.
    return problem(HttpStatus.BAD_REQUEST, "Missing required parameter: " + exception.getParameterName());
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ProblemDetail handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
    return problem(HttpStatus.BAD_REQUEST, "Invalid value for parameter: " + exception.getName());
  }

  @ExceptionHandler({HandlerMethodValidationException.class, ConstraintViolationException.class})
  ProblemDetail handleMethodValidation(Exception exception) {
    return problem(HttpStatus.BAD_REQUEST, VALIDATION_DETAIL);
  }

  @ExceptionHandler(NoSuchElementException.class)
  ProblemDetail handleNotFound(NoSuchElementException exception) {
    // Message not echoed: it may come from Optional.get() or library code and is not caller-safe.
    return problem(HttpStatus.NOT_FOUND, NOT_FOUND_DETAIL);
  }

  @ExceptionHandler(StreamCapacityExceededException.class)
  ResponseEntity<ProblemDetail> handleStreamCapacity(StreamCapacityExceededException exception) {
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
        .body(problem(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE_DETAIL));
  }

  private static ProblemDetail problem(HttpStatus status, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setTitle(status.getReasonPhrase());
    return problem;
  }
}
