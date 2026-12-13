package dev.banking.bankingcore.accounts;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = AccountController.class)
class AccountErrors {
    @ExceptionHandler(BankingFailure.class)
    ResponseEntity<ProblemDetail> domain(BankingFailure error) { return problem(error.status(), error.getMessage()); }

    @ExceptionHandler({DataAccessException.class, RestClientException.class})
    ResponseEntity<ProblemDetail> unavailable() { return problem(503, "Account services are temporarily unavailable."); }

    private ResponseEntity<ProblemDetail> problem(int status, String detail) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store")
                .body(ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), detail));
    }
}
