package com.harolaunch.deploy;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * Checks whether a saved deployment URL responds. Only public HTTPS hosts are contacted, and redirects are
 * followed manually (max 3 hops) so every hop passes the same SSRF guard.
 */
@Component
public class LinkHealthChecker {
    public record Health(String url, boolean live, int statusCode, Instant checkedAt) {}

    private static final int MAX_REDIRECTS = 3;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public Health check(String url) {
        if (url == null || !url.startsWith("https://")) return down(url);
        try {
            URI target = URI.create(url);
            if (!isPublicHost(target.getHost())) return down(url);
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                HttpResponse<?> response = request(target);
                int status = response.statusCode();
                if (status < 300 || status >= 400) return new Health(url, status >= 200 && status < 300, status, Instant.now());
                URI next = safeRedirect(target, response.headers().firstValue("Location").orElse(null));
                if (next == null) return new Health(url, false, status, Instant.now());
                target = next;
            }
            return down(url);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return down(url);
        } catch (Exception exception) {
            return down(url);
        }
    }

    /** Reads only the headers: the page itself could be a download or stream that takes longer than any timeout. */
    HttpResponse<?> request(URI target) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(5))
                .header("User-Agent", "HaroLaunch-LinkCheck/1.0").GET().build();
        HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        response.body().close();
        return response;
    }

    /** Resolves a redirect Location against the current URL; null unless it is HTTPS to a public host. */
    static URI safeRedirect(URI current, String location) {
        if (location == null || location.isBlank()) return null;
        try {
            URI next = current.resolve(location.trim());
            return "https".equalsIgnoreCase(next.getScheme()) && isPublicHost(next.getHost()) ? next : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    static boolean isPublicHost(String host) {
        if (host == null || host.isBlank()) return false;
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) if (!isPublicAddress(address)) return false;
            return true;
        } catch (Exception exception) {
            return false;
        }
    }

    static boolean isPublicAddress(InetAddress address) {
        if (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()
                || address.isAnyLocalAddress() || address.isMulticastAddress()) return false;
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = b[0] & 0xff, second = b[1] & 0xff;
            if (first == 0) return false;                                 // 0.0.0.0/8
            if (first == 100 && second >= 64 && second <= 127) return false; // 100.64.0.0/10 carrier-grade NAT
        }
        if (address instanceof Inet6Address && (b[0] & 0xfe) == 0xfc) return false; // fc00::/7 unique local
        return true;
    }

    private static Health down(String url) { return new Health(url, false, 0, Instant.now()); }
}
