package dev.banking.bankingcore.accounts;

import dev.banking.security.IdentityProvider.Identity;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/banking/accounts/me")
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "true")
public class AccountController {
    private final AccountService accounts;
    private final CustomerEligibilityClient eligibility;

    public AccountController(AccountService accounts, CustomerEligibilityClient eligibility) {
        this.accounts = accounts;
        this.eligibility = eligibility;
    }

    @GetMapping
    public ResponseEntity<AccountService.AccountSummary> mine(@AuthenticationPrincipal Identity identity) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(accounts.findMine(identity));
    }

    @PostMapping
    public ResponseEntity<AccountService.AccountSummary> open(@AuthenticationPrincipal Identity identity,
            @RequestHeader("Idempotency-Key") UUID idempotencyKey, HttpServletRequest request) {
        eligibility.requireEligible(request);
        var result = accounts.openDemoAccount(identity, idempotencyKey);
        return ResponseEntity.status(HttpStatus.CREATED).header("Cache-Control", "no-store").body(result);
    }
}
