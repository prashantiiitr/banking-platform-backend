package dev.banking.customerservice.profile;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes = {ProfileController.class, KycController.class, EligibilityController.class})
class ProfileErrors {
    @ExceptionHandler(ProfileFailure.class)
    ResponseEntity<ProblemDetail> domain(ProfileFailure error) { return problem(error.status(), error.getMessage()); }
    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<ProblemDetail> duplicate() { return problem(409, "A profile already exists. Reload it to continue."); }
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ProblemDetail> invalid() { return problem(400, "Check the profile fields and try again."); }
    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ProblemDetail> unavailable() { return problem(503, "Profile storage is temporarily unavailable."); }
    private ResponseEntity<ProblemDetail> problem(int status, String detail) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store")
                .body(ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), detail));
    }
}
