package dev.banking.bankingcore.transfers;

import dev.banking.security.IdentityProvider.Identity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/banking/beneficiaries")
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "true")
public class BeneficiaryController {
    private final BeneficiaryService beneficiaries;
    public BeneficiaryController(BeneficiaryService beneficiaries) { this.beneficiaries = beneficiaries; }

    public record AddBeneficiary(@NotBlank @Size(max = 24) String accountReference,
            @NotBlank @Size(min = 2, max = 60) String nickname) {}

    @GetMapping
    public ResponseEntity<List<BeneficiaryService.Beneficiary>> list(@AuthenticationPrincipal Identity identity) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(beneficiaries.list(identity));
    }

    @PostMapping
    public ResponseEntity<BeneficiaryService.Beneficiary> add(@AuthenticationPrincipal Identity identity,
            @Valid @RequestBody AddBeneficiary request) {
        var result = beneficiaries.add(identity, request.accountReference(), request.nickname());
        return ResponseEntity.created(URI.create("/api/v1/banking/beneficiaries/" + result.id()))
                .header("Cache-Control", "no-store").body(result);
    }
}
