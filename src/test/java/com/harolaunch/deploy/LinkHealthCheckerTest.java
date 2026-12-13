package com.harolaunch.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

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
}
