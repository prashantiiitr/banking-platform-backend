package dev.banking.notificationservice;
import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import static org.assertj.core.api.Assertions.assertThat;
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FoundationTests {
 @LocalServerPort int port;
 HttpResponse<String> get(String path) throws Exception {
  return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:"+port+path)).GET().build(), HttpResponse.BodyHandlers.ofString());
 }
 @Test void exposesOnlyBasicHealth() throws Exception {
  var response=get("/actuator/health");
  assertThat(response.statusCode()).isEqualTo(200);
  assertThat(response.body()).contains("UP").doesNotContain("components");
 }
 @Test void exposesVersionedServiceMetadata() throws Exception {
  var response=get("/api/v1/platform/notification-service");
  assertThat(response.statusCode()).isEqualTo(200);
  assertThat(response.body()).contains("notification-service","foundation");
 }
 @Test void rejectsUnimplementedBusinessRoutes() throws Exception {
  assertThat(get("/api/v1/accounts").statusCode()).isEqualTo(403);
 }
 @Test void keepsManagementEndpointsPrivate() throws Exception {
  assertThat(get("/actuator/env").statusCode()).isEqualTo(403);
 }
}
