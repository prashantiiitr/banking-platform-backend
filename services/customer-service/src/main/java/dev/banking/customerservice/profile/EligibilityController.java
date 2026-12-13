package dev.banking.customerservice.profile;

import dev.banking.security.IdentityProvider.Identity;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/customers/me/eligibility")
@ConditionalOnProperty(name = "banking.customers.enabled", havingValue = "true")
public class EligibilityController {
    private final KycService kyc;
    public EligibilityController(KycService kyc) { this.kyc = kyc; }

    @GetMapping
    public ResponseEntity<Map<String, Boolean>> eligibility(@AuthenticationPrincipal Identity identity) {
        kyc.requireApproved(identity);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(Map.of("eligible", true));
    }
}
