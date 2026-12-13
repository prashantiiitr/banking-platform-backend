package dev.banking.bankingcore.lending;

import dev.banking.bankingcore.accounts.CustomerEligibilityClient;
import dev.banking.security.IdentityProvider.Identity;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/banking/loans")
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "true")
public class LoanController {
    private static final Set<String> REVIEW_ROLES = Set.of("OPERATIONS_OFFICER", "ADMIN");
    private final LoanService loans;
    private final CustomerEligibilityClient customer;

    public LoanController(LoanService loans, CustomerEligibilityClient customer) {
        this.loans = loans;
        this.customer = customer;
    }

    public record Application(@NotBlank @Pattern(regexp = "^(?:[1-9][0-9]{0,3}|5000)(?:\\.[0-9]{1,2})?$") String principal,
            @Min(3) @Max(6) int termMonths) {}
    public record Decision(@NotBlank @Pattern(regexp = "APPROVE|REJECT") String decision,
            @Size(max = 300) String note, @NotNull @Min(0) Long version) {}

    @GetMapping("/me")
    public ResponseEntity<List<LoanService.LoanSummary>> mine(@AuthenticationPrincipal Identity identity) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(loans.myLoans(identity));
    }

    @PostMapping("/me")
    public ResponseEntity<LoanService.LoanSummary> apply(@AuthenticationPrincipal Identity identity,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody Application application,
            HttpServletRequest request) {
        customer.requireEligible(request);
        var result = loans.apply(identity, new BigDecimal(application.principal()), application.termMonths(), key);
        return ResponseEntity.status(HttpStatus.CREATED).header("Cache-Control", "no-store").body(result);
    }

    @GetMapping("/review-queue")
    public ResponseEntity<List<LoanService.ReviewItem>> queue(HttpServletRequest request) {
        customer.requireAnyRole(request, REVIEW_ROLES);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(loans.reviewQueue());
    }

    @PostMapping("/{loanId}/decision")
    public ResponseEntity<LoanService.LoanSummary> decide(@AuthenticationPrincipal Identity identity,
            @PathVariable UUID loanId, @Valid @RequestBody Decision decision, HttpServletRequest request) {
        customer.requireAnyRole(request, REVIEW_ROLES);
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(loans.decide(identity, loanId, decision.decision(), decision.note(), decision.version()));
    }

    @PostMapping("/{loanId}/installments/{installmentNumber}/repayments")
    public ResponseEntity<LoanService.RepaymentReceipt> repay(@AuthenticationPrincipal Identity identity,
            @PathVariable UUID loanId, @PathVariable @Min(1) int installmentNumber,
            @RequestHeader("Idempotency-Key") UUID key) {
        return ResponseEntity.status(HttpStatus.CREATED).header("Cache-Control", "no-store")
                .body(loans.repay(identity, loanId, installmentNumber, key));
    }
}
