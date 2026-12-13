package com.harolaunch.deploy;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** Checks whether a saved deployment URL responds. Only public HTTPS hosts are contacted (SSRF guard). */
@Component
public class LinkHealthChecker {
    public record Health(String url, boolean live, int statusCode, Instant checkedAt) {}

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public Health check(String url) {
        if (url == null || !url.startsWith("https://")) return new Health(url, false, 0, Instant.now());
        try {
            URI uri = URI.create(url);
            if (uri.getHost() == null || !isPublic(uri.getHost())) return new Health(url, false, 0, Instant.now());
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5))
                    .header("User-Agent", "HaroLaunch-LinkCheck/1.0").GET().build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            return new Health(url, status >= 200 && status < 400, status, Instant.now());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return new Health(url, false, 0, Instant.now());
        } catch (Exception exception) {
            return new Health(url, false, 0, Instant.now());
        }
    }

    private static boolean isPublic(String host) {
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()
                        || address.isAnyLocalAddress() || address.isMulticastAddress()) return false;
            }
            return true;
        } catch (Exception exception) {
            return false;
        }
    }
}
