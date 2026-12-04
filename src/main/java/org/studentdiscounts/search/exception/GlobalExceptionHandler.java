package org.studentdiscounts.search.exception;

import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import java.util.List;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleInvalidArgument(MethodArgumentNotValidException ex) {
        return validationProblem(ex.getStatusCode(), ex.getBindingResult().getAllErrors());
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ProblemDetail handleMethodValidation(HandlerMethodValidationException ex) {
        return validationProblem(ex.getStatusCode(), ex.getAllErrors());
    }

    private ProblemDetail validationProblem(HttpStatusCode status, List<? extends MessageSourceResolvable> errors) {
        String detail = errors.stream()
                .map(error -> error instanceof FieldError field && field.isBindingFailure()
                        ? "Invalid value for " + field.getField()
                        : error.getDefaultMessage())
                .collect(Collectors.joining(", "));

        return ProblemDetailsUtils.problemDetail(status, "Validation failed", detail);
    }
}
