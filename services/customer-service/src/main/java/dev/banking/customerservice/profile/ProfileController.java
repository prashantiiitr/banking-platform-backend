package dev.banking.customerservice.profile;

import dev.banking.security.IdentityProvider.Identity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/customers")
@ConditionalOnProperty(name = "banking.customers.enabled", havingValue = "true")
public class ProfileController {
    private final ProfileService service;
    public ProfileController(ProfileService service) { this.service = service; }
    public record CreateProfile(@NotBlank @Size(min = 2, max = 100) String displayName) {}
    public record UpdateProfile(@NotBlank @Size(min = 2, max = 100) String displayName, @NotNull @Min(0) Long version) {}

    @GetMapping("/csrf")
    public ResponseEntity<Map<String, String>> csrf(CsrfToken token) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(Map.of("token", token.getToken(), "headerName", token.getHeaderName()));
    }
    @GetMapping("/me")
    public ResponseEntity<CustomerProfile> me(@AuthenticationPrincipal Identity identity) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(service.read(identity));
    }
    @PostMapping("/me")
    public ResponseEntity<CustomerProfile> create(@AuthenticationPrincipal Identity identity, @Valid @RequestBody CreateProfile request) {
        return ResponseEntity.created(URI.create("/api/v1/customers/me")).header("Cache-Control", "no-store")
                .body(service.create(identity, request.displayName()));
    }
    @PutMapping("/me")
    public ResponseEntity<CustomerProfile> update(@AuthenticationPrincipal Identity identity, @Valid @RequestBody UpdateProfile request) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(service.update(identity, request.displayName(), request.version()));
    }
    @GetMapping("/admin/summary")
    public ResponseEntity<Map<String, Long>> summary(@AuthenticationPrincipal Identity identity) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(Map.of("customerCount", service.adminCount(identity)));
    }
}
