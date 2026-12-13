package dev.banking.bankingcore.accounts;

import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "banking.accounts.enabled", havingValue = "false", matchIfMissing = true)
class DisabledAccounts {
    @RequestMapping("/api/v1/banking/accounts/**")
    ResponseEntity<Map<String, Object>> disabled() {
        return ResponseEntity.status(503).header("Cache-Control", "no-store")
                .body(Map.of("status", 503, "detail", "Account storage is not available yet."));
    }
}
