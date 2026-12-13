package dev.banking.bankingcore.lending;

import dev.banking.bankingcore.accounts.BankingFailure;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = LoanController.class)
class LoanErrors {
    @ExceptionHandler(BankingFailure.class)
    ResponseEntity<ProblemDetail> domain(BankingFailure failure) { return problem(failure.status(), failure.getMessage()); }

    @ExceptionHandler({DataAccessException.class, java.net.ConnectException.class})
    ResponseEntity<ProblemDetail> unavailable() { return problem(503, "Loan services are temporarily unavailable."); }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> invalid() { return problem(400, "Check the loan request fields and try again."); }

    private ResponseEntity<ProblemDetail> problem(int status, String detail) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store")
                .body(ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), detail));
    }
}
