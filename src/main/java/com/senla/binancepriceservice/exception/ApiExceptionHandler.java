package com.senla.binancepriceservice.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns errors of our REST API into RFC 9457 problem details ({@code application/problem+json}).
 *
 * <p>The base class already maps Spring MVC's own errors to 400: a missing parameter, a value that is not
 * a valid instant or number, and a failed {@code @Min}/{@code @Max} check. Here we add our own exceptions.
 *
 * <p>Binance failures are not handled here: they happen in the scheduler thread, not in a request.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(InvalidPriceRangeException.class)
    public ProblemDetail handleInvalidRange(InvalidPriceRangeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(PriceNotFoundException.class)
    public ProblemDetail handleNotFound(PriceNotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }
}
