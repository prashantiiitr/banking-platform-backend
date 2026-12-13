package dev.banking.bankingcore.payments;

import dev.banking.bankingcore.accounts.CustomerEligibilityClient;
import dev.banking.security.IdentityProvider.Identity;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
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
@RequestMapping("/api/v1/banking/payments")
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "true")
public class SimulatedPaymentController {
    private static final Set<String> REVIEW_ROLES = Set.of("OPERATIONS_OFFICER", "ADMIN");
    private final SimulatedPaymentService payments;
    private final CustomerEligibilityClient customers;

    public SimulatedPaymentController(SimulatedPaymentService payments, CustomerEligibilityClient customers) {
        this.payments = payments;
        this.customers = customers;
    }

    public record CreatePayment(@NotBlank @Pattern(regexp = "EXTERNAL_TRANSFER|CHEQUE") String channel,
            @NotBlank @Size(min = 2, max = 80) String counterparty,
            @NotNull @DecimalMin("1.00") @DecimalMax("10000.00") BigDecimal amount) {}
    public record Decision(@NotBlank @Pattern(regexp = "APPROVE|REJECT") String decision,
            @Size(max = 300) String note, @NotNull @Min(0) Long version) {}

    @GetMapping("/me")
    public ResponseEntity<List<SimulatedPaymentService.Payment>> mine(@AuthenticationPrincipal Identity identity) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(payments.mine(identity));
    }

    @PostMapping("/simulated")
    public ResponseEntity<SimulatedPaymentService.Payment> submit(@AuthenticationPrincipal Identity identity,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody CreatePayment request) {
        var result = payments.submit(identity, request.channel(), request.counterparty(), request.amount(), key);
        return ResponseEntity.status(result.status().equals("PENDING_REVIEW") ? HttpStatus.ACCEPTED : HttpStatus.CREATED)
                .header("Cache-Control", "no-store").body(result);
    }

    @GetMapping("/review-queue")
    public ResponseEntity<List<SimulatedPaymentService.ReviewItem>> reviewQueue(HttpServletRequest request) {
        customers.requireAnyRole(request, REVIEW_ROLES);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(payments.reviewQueue());
    }

    @GetMapping("/risk-signals")
    public ResponseEntity<List<SimulatedPaymentService.ReviewItem>> riskSignals(HttpServletRequest request) {
        customers.requireAnyRole(request, REVIEW_ROLES);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(payments.riskSignals());
    }

    @PostMapping("/{paymentId}/decision")
    public ResponseEntity<SimulatedPaymentService.Payment> decide(@AuthenticationPrincipal Identity identity,
            @PathVariable UUID paymentId, @Valid @RequestBody Decision request, HttpServletRequest servletRequest) {
        customers.requireAnyRole(servletRequest, REVIEW_ROLES);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(payments.decide(identity,
                paymentId, request.decision(), request.note(), request.version()));
    }
}
