package com.harolaunch.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import com.harolaunch.github.GitHubClient;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs the whole application over real HTTP with a real PostgreSQL; only GitHub is replaced. All subclasses share one
 * running application, so each test signs up its own account instead of cleaning up after others.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "harolaunch.security.jwt-secret=" + IntegrationTest.JWT_SECRET,
        "spring.servlet.multipart.max-file-size=2MB",
        "spring.servlet.multipart.max-request-size=2MB",
        "logging.level.root=WARN"})
@Import(IntegrationTest.FakeGitHubConfiguration.class)
public abstract class IntegrationTest {
    protected static final String JWT_SECRET = "dGVzdC1zZWNyZXQtdGVzdC1zZWNyZXQtdGVzdC1zZWNyZXQtMDE=";
    protected static final String PASSWORD = "correct horse battery";
    protected static final FakeGitHub GITHUB = new FakeGitHub();
    protected static final Path STORAGE = temporaryDirectory();
    private static final EmbeddedPostgres POSTGRES = startPostgres();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort private int port;

    @TestConfiguration
    static class FakeGitHubConfiguration {
        @Bean @Primary GitHubClient fakeGitHub() { return GITHUB; }
    }

    @DynamicPropertySource
    static void connect(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
        registry.add("harolaunch.storage-root", STORAGE::toString);
    }

    @BeforeEach
    void resetGitHub() { GITHUB.reset(); }

    public record Reply(int status, HttpHeaders headers, byte[] body) {
        public String text() { return new String(body, StandardCharsets.UTF_8); }
        public JsonNode json() { return JSON.readTree(body); }
        public String header(String name) { return headers.firstValue(name).orElse(null); }
    }

    protected Reply get(String path, String token) { return send(request(path, token).GET()); }

    protected Reply delete(String path, String token) { return send(request(path, token).DELETE()); }

    protected Reply send(String method, String path, String token, Object body) {
        return send(request(path, token).header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body instanceof String text ? text : JSON.writeValueAsString(body))));
    }

    protected HttpRequest.Builder request(String path, String token) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        return token == null ? builder : builder.header("Authorization", "Bearer " + token);
    }

    protected Reply send(HttpRequest.Builder request) {
        try {
            HttpResponse<byte[]> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
            return new Reply(response.statusCode(), response.headers(), response.body());
        } catch (IOException exception) { throw new UncheckedIOException(exception);
        } catch (InterruptedException exception) { throw new IllegalStateException(exception); }
    }

    protected static String uniqueEmail() { return "dev-" + UUID.randomUUID() + "@example.com"; }

    /** Signs up a new developer and returns the registration response. */
    protected JsonNode signUp() {
        Reply reply = send("POST", "/api/v1/auth/register", null, Map.of("email", uniqueEmail(), "displayName", "Test Developer", "password", PASSWORD));
        if (reply.status() != 201) throw new AssertionError(reply.status() + " " + reply.text());
        return reply.json();
    }

    protected String newToken() { return signUp().path("accessToken").asString(); }

    protected Reply upload(String token, String filename, byte[] archive, Map<String, String> fields) {
        String boundary = "test-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        fields.forEach((name, value) -> body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n")
                .getBytes(StandardCharsets.UTF_8)));
        if (archive != null) {
            body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n"
                    + "Content-Type: application/zip\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.writeBytes(archive);
            body.writeBytes("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        body.writeBytes(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return send(request("/api/v1/projects", token).header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())));
    }

    /** Uploads files given as path, text, path, text… and returns the created project. */
    protected JsonNode uploadProject(String token, String... pathsAndTexts) {
        Reply reply = upload(token, "project.zip", Zips.of(pathsAndTexts), Map.of("name", "My project"));
        if (reply.status() != 201) throw new AssertionError(reply.status() + " " + reply.text());
        return reply.json();
    }

    private static EmbeddedPostgres startPostgres() {
        try { return EmbeddedPostgres.start(); } catch (IOException exception) { throw new UncheckedIOException(exception); }
    }

    private static Path temporaryDirectory() {
        try { return Files.createTempDirectory("harolaunch-test-storage"); } catch (IOException exception) { throw new UncheckedIOException(exception); }
    }
}
