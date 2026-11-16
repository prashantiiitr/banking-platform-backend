package dev.banking.notificationservice;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
@Configuration
class SecurityConfiguration {
 @Bean
 UserDetailsService noLocalUsers() { return new InMemoryUserDetailsManager(); }
 @Bean
 SecurityFilterChain security(HttpSecurity http) throws Exception {
  // No business endpoints are public. Firebase identity integration arrives in Phase 2.
  return http.authorizeHttpRequests(auth -> auth
   .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**", "/api/v1/platform/**").permitAll()
   .anyRequest().denyAll()).build();
 }
}
