package dev.banking.gateway.auth;

import dev.banking.security.*;

import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = AuthController.class)
class AuthErrors {
    @ExceptionHandler(AuthFailure.class)
    ResponseEntity<ProblemDetail> handle(AuthFailure failure) {
        var problem = ProblemDetail.forStatusAndDetail(org.springframework.http.HttpStatusCode.valueOf(failure.status()), failure.getMessage());
        problem.setTitle("Authentication request failed");
        return ResponseEntity.status(failure.status()).header("Cache-Control", "no-store").body(problem);
    }
}
