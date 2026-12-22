package com.harolaunch.github;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.harolaunch.common.api.UpstreamException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class HttpGitHubClient implements GitHubClient {
    private static final int MAX_REDIRECTS = 3, MAX_WAITS = 3;
    private static final long LONGEST_WAIT_SECONDS = 60;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private final JsonMapper json;
    private final String api;

    /** @param api the REST API's address; a GitHub Enterprise Server has its own, such as https://git.example.com/api/v3 */
    public HttpGitHubClient(JsonMapper json, @Value("${harolaunch.github.api-url:https://api.github.com}") String api) {
        this.json = json;
        this.api = api.replaceAll("/+$", "");
    }

    @Override
    public Map<String, Object> call(String method, String path, String token, Object body) {
        URI target = URI.create(api + path);
        String content = body == null ? null : json.writeValueAsString(body);
        for (int redirects = 0, waits = 0; ; ) {
            HttpResponse<String> response = send(method, target, token, content);
            int status = response.statusCode();
            if (status >= 200 && status < 300) return result(response.body());

            // A renamed repository answers with its new address. The token must not follow to any other server.
            URI moved = status == 301 || status == 302 || status == 307 || status == 308 ? sameServer(target, response) : null;
            if (moved != null && redirects++ < MAX_REDIRECTS) { target = moved; continue; }

            long wait = status == 403 || status == 429 ? secondsToWait(response) : -1;
            if (wait >= 0 && wait <= LONGEST_WAIT_SECONDS && waits++ < MAX_WAITS) { pause(wait); continue; }
            throw new UpstreamException(status, "GitHub returned " + status + ": " + reason(response.body())
                    + (wait > LONGEST_WAIT_SECONDS ? " Try again in " + (wait + 59) / 60 + " minutes." : ""));
        }
    }

    private HttpResponse<String> send(String method, URI target, String token, String content) {
        HttpRequest.Builder request = HttpRequest.newBuilder(target)
                .timeout(Duration.ofSeconds(60))
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("Authorization", "Bearer " + token);
        if (content == null) request.method(method, HttpRequest.BodyPublishers.noBody());
        else request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(content));
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException exception) {
            throw new UpstreamException(0, "Could not reach GitHub: " + (exception.getMessage() == null ? "no connection" : exception.getMessage()));
        } catch (InterruptedException exception) { throw interrupted(); }
    }

    private static URI sameServer(URI current, HttpResponse<?> response) {
        try {
            URI next = current.resolve(response.headers().firstValue("Location").orElse(""));
            return current.getScheme().equalsIgnoreCase(next.getScheme()) && current.getAuthority().equalsIgnoreCase(next.getAuthority())
                    && !next.equals(current) ? next : null;
        } catch (IllegalArgumentException exception) { return null; }
    }

    private static long secondsToWait(HttpResponse<?> response) {
        try { return Long.parseLong(response.headers().firstValue("Retry-After").orElse("-1").trim()); }
        catch (NumberFormatException exception) { return -1; }
    }

    private static void pause(long seconds) {
        try { Thread.sleep(Duration.ofSeconds(seconds)); }
        catch (InterruptedException exception) { throw interrupted(); }
    }

    private static UpstreamException interrupted() {
        Thread.currentThread().interrupt();
        return new UpstreamException(0, "Publishing was interrupted.");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> result(String body) {
        if (body == null || body.isBlank()) return Map.of();
        try { return json.readValue(body, Map.class); }
        catch (JacksonException exception) { throw new UpstreamException(0, "GitHub sent an answer that could not be read."); }
    }

    /** GitHub's message, with the details it lists separately ("name already exists on this account"). */
    private String reason(String body) {
        try {
            JsonNode answer = json.readTree(body);
            List<String> details = new ArrayList<>();
            for (JsonNode error : answer.path("errors")) {
                String detail = error.isString() ? error.asString() : error.path("message").asString("");
                if (!detail.isBlank()) details.add(detail);
            }
            return answer.path("message").asString("GitHub request failed") + (details.isEmpty() ? "" : " (" + String.join("; ", details) + ")");
        } catch (JacksonException exception) { return "GitHub request failed"; }
    }
}
