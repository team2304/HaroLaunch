package com.harolaunch.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import com.harolaunch.support.IntegrationTest;
import org.junit.jupiter.api.Test;

class PageDeliveryTest extends IntegrationTest {

    @Test
    void pagesAndScriptsAreCompressed() throws Exception {
        for (String path : new String[]{"/", "/app.js", "/app.css", "/u/someone"}) {
            Reply plain = get(path, null), packed = send(request(path, null).header("Accept-Encoding", "gzip").GET());
            assertThat(packed.header("Content-Encoding")).as(path).isEqualTo("gzip");
            assertThat(packed.body().length).as(path).isLessThan(plain.body().length / 2);
            assertThat(new GZIPInputStream(new ByteArrayInputStream(packed.body())).readAllBytes()).as(path).isEqualTo(plain.body());
        }
    }

    @Test
    void unchangedFilesAreNotSentAgainButAlwaysChecked() {
        for (String path : new String[]{"/", "/app.js", "/app.css", "/portfolio.js", "/lib.js"}) {
            Reply first = get(path, null);
            assertThat(first.status()).as(path).isEqualTo(200);
            assertThat(first.header("Cache-Control")).as(path).isEqualTo("no-cache");
            Reply second = send(request(path, null).header("If-Modified-Since", first.header("Last-Modified")).GET());
            assertThat(second.status()).as(path).isEqualTo(304);
        }
    }

    @Test
    void answersWithPersonalDataAreNeverStored() {
        assertThat(get("/api/v1/projects", newToken()).header("Cache-Control")).contains("no-store");
    }

    @Test
    void pagesRunOnlyTheirOwnScripts() {
        Pattern inlineScript = Pattern.compile("<script(?![^>]*\\bsrc=)|\\son[a-z]+\\s*=", Pattern.CASE_INSENSITIVE);
        for (String path : new String[]{"/", "/u/someone"}) {
            Reply page = get(path, null);
            assertThat(page.header("Content-Security-Policy")).as(path).contains("script-src 'self';").contains("object-src 'none'").contains("frame-ancestors 'none'");
            String html = new String(page.body(), StandardCharsets.UTF_8);
            assertThat(inlineScript.matcher(html).find()).as(path).isFalse();
        }
    }
}
