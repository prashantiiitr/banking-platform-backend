package dev.banking.customerservice.profile;

import dev.banking.security.IdentityProvider.Identity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/customers/kyc")
@ConditionalOnProperty(name = "banking.customers.enabled", havingValue = "true")
public class KycController {
    private final KycService service;

    public KycController(KycService service) { this.service = service; }

    public record Submission(Long version, @NotNull Boolean confirmsAdult,
            @NotNull Boolean confirmsInformationAccurate, @NotNull Boolean consentsToSimulatedChecks) {}
    public record Review(@NotNull @Size(min = 1, max = 32) String decision,
            @Size(max = 500) String note, @NotNull @Min(0) Long version) {}

    @GetMapping("/me")
    public ResponseEntity<KycService.KycStatus> status(@AuthenticationPrincipal Identity identity) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(service.customerStatus(identity));
    }

    @PostMapping("/me")
    public ResponseEntity<KycService.KycStatus> submit(@AuthenticationPrincipal Identity identity,
            @Valid @RequestBody Submission submission) {
        var result = service.submit(identity, submission.version(), Boolean.TRUE.equals(submission.confirmsAdult()),
                Boolean.TRUE.equals(submission.confirmsInformationAccurate()), Boolean.TRUE.equals(submission.consentsToSimulatedChecks()));
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(result);
    }

    @GetMapping("/review-queue")
    public ResponseEntity<List<KycService.ReviewCase>> queue(@AuthenticationPrincipal Identity identity) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(service.reviewQueue(identity));
    }

    @PostMapping("/{caseId}/review")
    public ResponseEntity<KycService.ReviewCase> review(@AuthenticationPrincipal Identity identity,
            @PathVariable UUID caseId, @Valid @RequestBody Review request) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(service.decide(identity, caseId, request.decision(), request.note(), request.version()));
    }
}
