package dev.banking.customerservice.profile;

import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name = "banking.customers.enabled", havingValue = "false", matchIfMissing = true)
class DisabledProfiles {
    @RequestMapping("/api/v1/customers/**")
    ResponseEntity<Map<String, Object>> disabled() {
        return ResponseEntity.status(503).header("Cache-Control", "no-store")
                .body(Map.of("status", 503, "detail", "Profile setup is not available yet."));
    }
}
