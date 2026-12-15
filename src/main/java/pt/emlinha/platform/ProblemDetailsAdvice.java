package pt.emlinha.platform;

import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps expected failures to RFC 9457 problem details. Never exposes stack traces or exception class
 * names; other exceptions fall through to Spring Boot's default handling.
 */
@RestControllerAdvice
class ProblemDetailsAdvice {

  private static final String VALIDATION_DETAIL = "Validation failed";
  private static final String NOT_FOUND_DETAIL = "Resource not found";

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail handleIllegalArgument(IllegalArgumentException exception) {
    // Our code throws these with caller-safe messages.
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

  @ExceptionHandler(NoSuchElementException.class)
  ProblemDetail handleNotFound(NoSuchElementException exception) {
    // Message not echoed: it may come from Optional.get() or library code and is not caller-safe.
    return problem(HttpStatus.NOT_FOUND, NOT_FOUND_DETAIL);
  }

  private static ProblemDetail problem(HttpStatus status, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setTitle(status.getReasonPhrase());
    return problem;
  }
}
