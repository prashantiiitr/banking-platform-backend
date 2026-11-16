package dev.banking.reportingservice;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
@RestController
class PlatformController {
 @GetMapping("/api/v1/platform/reporting-service")
 Map<String, String> metadata() {
  return Map.of("service", "reporting-service", "version", "0.1.0-SNAPSHOT", "stage", "foundation");
 }
}
