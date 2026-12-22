package com.harolaunch.common.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import java.util.Map;
import com.harolaunch.support.IntegrationTest;
import com.harolaunch.support.Zips;
import org.junit.jupiter.api.Test;

/** Every failure must be an RFC 9457 problem with a readable {@code detail}: that text is what the browser shows. */
class ApiErrorsTest extends IntegrationTest {

    private static void assertProblem(Reply reply, int status, String detail) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(status);
        assertThat(reply.header("Content-Type")).startsWith("application/problem+json");
        assertThat(reply.json().path("detail").asString()).contains(detail);
    }

    @Test
    void unknownPath() { assertProblem(get("/api/v1/nope", newToken()), 404, "api/v1/nope"); }

    @Test
    void unsupportedMethod() { assertProblem(delete("/api/v1/projects", newToken()), 405, "DELETE"); }

    @Test
    void malformedJson() { assertProblem(send("POST", "/api/v1/auth/login", null, "{\"email\": "), 400, "read"); }

    @Test
    void malformedId() { assertProblem(get("/api/v1/projects/not-a-uuid", newToken()), 400, "id"); }

    @Test
    void uploadWithoutAFile() { assertProblem(upload(newToken(), null, null, Map.of("name", "x")), 400, "file"); }

    @Test
    void brokenMultipartBody() {
        Reply reply = send(request("/api/v1/projects", newToken()).header("Content-Type", "multipart/form-data")
                .POST(HttpRequest.BodyPublishers.ofString("no boundary here")));
        assertProblem(reply, 400, "upload");
    }

    @Test
    void uploadOverTheLimitNamesTheLimit() {
        byte[] noise = new byte[2 * 1024 * 1024 + 50_000];
        new java.util.Random(1).nextBytes(noise);
        assertProblem(upload(newToken(), "big.zip", Zips.of(Map.of("big.bin", noise)), Map.of()), 413, "2 MB");
    }

    @Test
    void metricsAreForAdministratorsOnly() {
        assertProblem(get("/actuator/metrics", newToken()), 403, "not allowed");
        assertThat(get("/actuator/health", null).status()).isEqualTo(200);
    }
}
