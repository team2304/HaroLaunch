package com.harolaunch.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CopyOnWriteArrayList;
import com.harolaunch.common.api.UpstreamException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class HttpGitHubClientTest {
    private record Answer(int status, Map<String, String> headers, String body) {}

    private final Queue<Answer> answers = new ArrayDeque<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private HttpGitHubClient client;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("Authorization") + " " + body);
            Answer answer = answers.remove();
            answer.headers().forEach(exchange.getResponseHeaders()::set);
            byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(answer.status(), bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        client = new HttpGitHubClient(JsonMapper.builder().build(), "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v3/");
    }

    @AfterEach
    void stop() { server.stop(0); }

    private void answer(int status, Map<String, String> headers, String body) { answers.add(new Answer(status, headers, body)); }

    private UpstreamException failure() {
        return catchThrowableOfType(UpstreamException.class, () -> client.call("GET", "/repos/dev/site", "secret", null));
    }

    @Test
    void sendsTheTokenAndBodyToTheConfiguredServer() {
        answer(201, Map.of(), "{\"sha\":\"abc\"}");
        assertThat(client.call("POST", "/repos/dev/site/git/trees", "secret", Map.of("a", "b"))).isEqualTo(Map.of("sha", "abc"));
        assertThat(requests).containsExactly("POST /api/v3/repos/dev/site/git/trees Bearer secret {\"a\":\"b\"}");
    }

    @Test
    void anEmptyAnswerIsAnEmptyObject() {
        answer(204, Map.of(), "");
        assertThat(client.call("PATCH", "/x", "secret", Map.of())).isEmpty();
    }

    @Test
    void followsTheRedirectOfARenamedRepositoryWithTheSameRequest() {
        answer(307, Map.of("Location", "/api/v3/repositories/42/git/trees"), "{\"message\":\"Moved\"}");
        answer(201, Map.of(), "{\"sha\":\"abc\"}");
        assertThat(client.call("POST", "/repos/dev/old/git/trees", "secret", Map.of("a", "b"))).containsEntry("sha", "abc");
        assertThat(requests.get(1)).isEqualTo("POST /api/v3/repositories/42/git/trees Bearer secret {\"a\":\"b\"}");
    }

    @Test
    void neverSendsTheTokenToAnotherServer() {
        answer(302, Map.of("Location", "http://localhost:" + server.getAddress().getPort() + "/steal"), "");
        assertThat(failure().status()).isEqualTo(302);
        assertThat(requests).hasSize(1);
    }

    @Test
    void givesUpOnARedirectLoop() {
        for (int i = 0; i < 10; i++) answer(301, Map.of("Location", "/api/v3/again"), "");
        assertThat(failure().status()).isEqualTo(301);
        assertThat(requests).hasSizeLessThan(6);
    }

    @Test
    void showsTheReasonGitHubGives() {
        answer(422, Map.of(), "{\"message\":\"Repository creation failed.\",\"errors\":[{\"resource\":\"Repository\",\"message\":\"name already exists on this account\"}]}");
        assertThat(failure()).hasMessage("GitHub returned 422: Repository creation failed. (name already exists on this account)");
    }

    @Test
    void acceptsErrorsThatArePlainTextAndAnswersThatAreNotJson() {
        answer(422, Map.of(), "{\"message\":\"Invalid request.\",\"errors\":[\"No subschema matched.\"]}");
        assertThat(failure()).hasMessage("GitHub returned 422: Invalid request. (No subschema matched.)");
        answer(502, Map.of(), "<html>Bad gateway</html>");
        assertThat(failure()).hasMessage("GitHub returned 502: GitHub request failed");
    }

    @Test
    void anUnreadableSuccessIsAGitHubProblemToo() {
        answer(200, Map.of(), "<html>proxy login</html>");
        assertThat(failure()).isNotNull().hasMessageContaining("GitHub");
    }

    @Test
    void waitsAsLongAsGitHubAsksWhenItLimitsRequests() {
        answer(403, Map.of("Retry-After", "0"), "{\"message\":\"You have exceeded a secondary rate limit.\"}");
        answer(429, Map.of("Retry-After", "0"), "{\"message\":\"Too many requests\"}");
        answer(200, Map.of(), "{\"ok\":true}");
        assertThat(client.call("GET", "/x", "secret", null)).containsEntry("ok", true);
    }

    @Test
    void saysHowLongToWaitWhenTheLimitLastsLonger() {
        answer(429, Map.of("Retry-After", "1800"), "{\"message\":\"Too many requests\"}");
        assertThat(failure()).hasMessageContaining("Too many requests").hasMessageContaining("30 minutes");
        assertThat(requests).hasSize(1);
    }

    @Test
    void reportsAnUnreachableServer() {
        server.stop(0);
        assertThatThrownBy(() -> client.call("GET", "/x", "secret", null)).isInstanceOf(UpstreamException.class).hasMessageStartingWith("Could not reach GitHub");
    }
}
