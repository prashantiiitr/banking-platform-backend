package dev.banking.bankingcore;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
@RestController
class PlatformController {
 @GetMapping("/api/v1/platform/banking-core")
 Map<String, String> metadata() {
  return Map.of("service", "banking-core", "version", "0.1.0-SNAPSHOT", "stage", "foundation");
 }
}
