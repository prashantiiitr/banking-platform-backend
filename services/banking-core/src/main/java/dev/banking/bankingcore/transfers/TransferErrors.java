package dev.banking.bankingcore.transfers;

import dev.banking.bankingcore.accounts.BankingFailure;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {BeneficiaryController.class, TransferController.class})
class TransferErrors {
    @ExceptionHandler(BankingFailure.class)
    ResponseEntity<ProblemDetail> domain(BankingFailure error) { return problem(error.status(), error.getMessage()); }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<ProblemDetail> conflict() { return problem(409, "This beneficiary or transfer already exists."); }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ProblemDetail> invalid() { return problem(400, "Check the transfer details and try again."); }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ProblemDetail> unavailable() { return problem(503, "Transfer storage is temporarily unavailable."); }

    private ResponseEntity<ProblemDetail> problem(int status, String detail) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store")
                .body(ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), detail));
    }
}
