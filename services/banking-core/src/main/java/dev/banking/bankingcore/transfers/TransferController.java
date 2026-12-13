package dev.banking.bankingcore.transfers;

import dev.banking.bankingcore.accounts.CustomerEligibilityClient;
import dev.banking.security.IdentityProvider.Identity;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
@RequestMapping("/api/v1/banking/transfers")
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "true")
public class TransferController {
    private static final Set<String> REVIEW_ROLES = Set.of("OPERATIONS_OFFICER", "ADMIN");
    private final TransferService transfers;
    private final CustomerEligibilityClient customerProfiles;

    public TransferController(TransferService transfers, CustomerEligibilityClient customerProfiles) {
        this.transfers = transfers;
        this.customerProfiles = customerProfiles;
    }

    public record CreateTransfer(@NotNull UUID beneficiaryId, @NotBlank
            @Pattern(regexp = "(?:0|[1-9][0-9]{0,7})\\.[0-9]{2}") String amount) {}
    public record Decision(@NotBlank @Size(max = 12) String decision,
            @Size(max = 300) String note, @NotNull @Min(0) Long version) {}

    @GetMapping("/me")
    public ResponseEntity<List<TransferService.TransferReceipt>> history(@AuthenticationPrincipal Identity identity) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(transfers.history(identity));
    }

    @PostMapping
    public ResponseEntity<TransferService.TransferReceipt> create(@AuthenticationPrincipal Identity identity,
            @RequestHeader("Idempotency-Key") UUID idempotencyKey, @Valid @RequestBody CreateTransfer request) {
        var result = transfers.submit(identity, request.beneficiaryId(), request.amount(), idempotencyKey);
        var response = ResponseEntity.status(result.status().equals("PENDING_APPROVAL")
                        ? org.springframework.http.HttpStatus.ACCEPTED : org.springframework.http.HttpStatus.CREATED)
                .header("Cache-Control", "no-store").body(result);
        return response;
    }

    @GetMapping("/review-queue")
    public ResponseEntity<List<TransferService.ReviewItem>> reviewQueue(@AuthenticationPrincipal Identity identity,
            HttpServletRequest request) {
        customerProfiles.requireAnyRole(request, REVIEW_ROLES);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(transfers.reviewQueue());
    }

    @PostMapping("/{transferId}/decision")
    public ResponseEntity<TransferService.ReviewItem> decide(@AuthenticationPrincipal Identity identity,
            @PathVariable UUID transferId, @Valid @RequestBody Decision request, HttpServletRequest servletRequest) {
        customerProfiles.requireAnyRole(servletRequest, REVIEW_ROLES);
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(transfers.decide(identity, transferId, request.decision(), request.note(), request.version()));
    }
}
