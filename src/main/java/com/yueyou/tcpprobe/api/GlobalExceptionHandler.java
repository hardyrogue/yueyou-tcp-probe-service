package com.yueyou.tcpprobe.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.HttpMediaTypeNotSupportedException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<?> api(ApiException ex, HttpServletRequest request) {
        var response = ResponseEntity.status(ex.status());
        if (ex.retryAfter()!=null) response.header("Retry-After",ex.retryAfter().toString());
        return response.body(body(ex.code(),ex.getMessage(),Map.of(),request));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<?> validation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<Map<String,String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> Map.of("field",error.getField(),"message",String.valueOf(error.getDefaultMessage()))).toList();
        return ResponseEntity.badRequest().body(body("INVALID_REQUEST","Request validation failed",Map.of("fields",errors),request));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<?> invalid(Exception ex, HttpServletRequest request) {
        return ResponseEntity.badRequest().body(body("INVALID_REQUEST","Invalid JSON, field type or identifier",Map.of(),request));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<?> missing(Exception ex, HttpServletRequest request) {
        return ResponseEntity.status(404).body(body("NOT_FOUND","Resource not found",Map.of(),request));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<?> method(Exception ex, HttpServletRequest request) {
        return ResponseEntity.status(405).body(body("METHOD_NOT_ALLOWED","HTTP method not allowed",Map.of(),request));
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<?> database(Exception ex, HttpServletRequest request) {
        log.error("event=database_request_failed",ex);
        return ResponseEntity.status(503).body(body("DATABASE_UNAVAILABLE","Database operation unavailable",Map.of(),request));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<?> contentType(Exception ex,HttpServletRequest request) {
        return ResponseEntity.status(415).body(body("UNSUPPORTED_MEDIA_TYPE","Content-Type must be application/json",Map.of(),request));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> unexpected(Exception ex, HttpServletRequest request) {
        log.error("event=request_failed",ex);
        return ResponseEntity.internalServerError().body(body("INTERNAL_ERROR","Unexpected service error",Map.of(),request));
    }

    private Map<String,Object> body(String code,String message,Map<String,?> details,HttpServletRequest request) {
        return Map.of("error",Map.of("code",code,"message",message,"details",details),
                "request_id",String.valueOf(request.getAttribute("request_id")));
    }
}
