package com.acme.saas.platform.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
  private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException exception,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    var problem =
        ProblemResponses.problem(
            HttpStatus.BAD_REQUEST,
            "VALIDATION_FAILED",
            ((ServletWebRequest) request).getRequest());
    var errors = new TreeMap<String, String>();
    exception
        .getBindingResult()
        .getFieldErrors()
        .forEach(error -> errors.put(error.getField(), "Invalid value"));
    problem.setProperty("errors", errors);
    return new ResponseEntity<>(problem, headers, status);
  }

  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception exception,
      Object body,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    var problem =
        ProblemResponses.problem(
            HttpStatus.valueOf(status.value()),
            "INVALID_REQUEST",
            ((ServletWebRequest) request).getRequest());
    return new ResponseEntity<>(problem, headers, status);
  }

  @ExceptionHandler(ApiFailure.class)
  public ResponseEntity<ProblemDetail> apiFailure(ApiFailure failure, HttpServletRequest request) {
    return ResponseEntity.status(failure.status())
        .body(ProblemResponses.problem(failure.status(), failure.code(), request));
  }

  @ExceptionHandler({
    org.springframework.dao.CannotAcquireLockException.class,
    org.springframework.dao.QueryTimeoutException.class
  })
  public ResponseEntity<ProblemDetail> unavailable(
      Exception exception, HttpServletRequest request) {
    return ResponseEntity.status(503)
        .body(ProblemResponses.problem(HttpStatus.SERVICE_UNAVAILABLE, "DATABASE_BUSY", request));
  }

  @ExceptionHandler({
    org.springframework.dao.DataIntegrityViolationException.class,
    org.springframework.dao.OptimisticLockingFailureException.class
  })
  public ResponseEntity<ProblemDetail> conflict(Exception exception, HttpServletRequest request) {
    return ResponseEntity.status(409)
        .body(ProblemResponses.problem(HttpStatus.CONFLICT, "STATE_CONFLICT", request));
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ProblemDetail> unexpected(Exception exception, HttpServletRequest request) {
    LOG.error("Unhandled request failure type={}", exception.getClass().getSimpleName());
    return ResponseEntity.internalServerError()
        .body(
            ProblemResponses.problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", request));
  }
}
