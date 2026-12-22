package com.harolaunch.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class LinkHealthCheckerTest {
    private final LinkHealthChecker checker = new LinkHealthChecker();

    @Test
    void refusesPlainHttp() {
        var health = checker.check("http://example.com");
        assertThat(health.live()).isFalse();
        assertThat(health.statusCode()).isZero();
    }

    @Test
    void refusesInternalHostsToPreventSsrf() {
        assertThat(checker.check("https://localhost:8080/actuator").live()).isFalse();
        assertThat(checker.check("https://127.0.0.1/").live()).isFalse();
        assertThat(checker.check("https://169.254.169.254/latest/meta-data").live()).isFalse();
        assertThat(checker.check("https://10.0.0.5/").live()).isFalse();
    }

    @Test
    void handlesMissingUrl() {
        assertThat(checker.check(null).live()).isFalse();
    }

    @Test
    void privateAndReservedRangesAreNotPublic() throws Exception {
        for (String ip : new String[]{"fd00::1", "fc00::5", "100.64.0.1", "100.127.255.1", "0.0.0.1", "192.168.1.1", "::1"})
            assertThat(LinkHealthChecker.isPublicAddress(java.net.InetAddress.getByName(ip))).as(ip).isFalse();
        assertThat(LinkHealthChecker.isPublicAddress(java.net.InetAddress.getByName("8.8.8.8"))).isTrue();
    }

    @Test
    void redirectsToInternalHostsAreRefused() {
        assertThat(LinkHealthChecker.safeRedirect(java.net.URI.create("https://example.com/a"), "https://10.0.0.5:8443/admin")).isNull();
        assertThat(LinkHealthChecker.safeRedirect(java.net.URI.create("https://example.com/a"), "http://example.com/")).isNull();
        assertThat(LinkHealthChecker.safeRedirect(java.net.URI.create("https://example.com/a"), "/b"))
                .isEqualTo(java.net.URI.create("https://example.com/b"));
    }

    /** A live stream or a stalled download: the headers arrive at once, the end never does. */
    @Test
    @Timeout(20)
    void answersAsSoonAsTheHeadersArrive() throws Exception {
        var release = new java.util.concurrent.CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(task -> { Thread thread = new Thread(task); thread.setDaemon(true); return thread; }));
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write('x');
            exchange.getResponseBody().flush();
            try { release.await(); } catch (InterruptedException ignored) { }
            exchange.close();
        });
        server.start();
        try {
            var answer = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try { return checker.request(java.net.URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/")).statusCode(); }
                catch (Exception exception) { throw new IllegalStateException(exception); }
            });
            assertThat(answer.get(3, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(200);
        } finally { release.countDown(); server.stop(0); }
    }
}
