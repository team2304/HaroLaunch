package com.harolaunch.github;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import com.harolaunch.common.api.UpstreamException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class HttpGitHubClient implements GitHubClient {
    private static final String API = "https://api.github.com";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private final JsonMapper json;

    public HttpGitHubClient(JsonMapper json) { this.json = json; }

    @Override
    public Map<String, Object> call(String method, String path, String token, Object body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(API + path))
                .timeout(Duration.ofSeconds(60))
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("Authorization", "Bearer " + token);
        if (body == null) builder.method(method, HttpRequest.BodyPublishers.noBody());
        else builder.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        HttpResponse<String> response;
        try {
            response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException exception) {
            throw new UpstreamException(0, "Could not reach GitHub: " + exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new UpstreamException(0, "Publishing was interrupted.");
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String detail;
            try { detail = json.readTree(response.body()).path("message").asString("GitHub request failed"); }
            catch (RuntimeException ignored) { detail = "GitHub request failed"; }
            throw new UpstreamException(response.statusCode(), "GitHub returned " + response.statusCode() + ": " + detail);
        }
        if (response.body() == null || response.body().isBlank()) return Map.of();
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) (Map<?, ?>) json.readValue(response.body(), Map.class);
        return result;
    }
}
