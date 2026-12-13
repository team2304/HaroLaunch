package com.harolaunch.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

class ZipProjectStorageTest {

    @TempDir Path storageRoot;

    static byte[] zip(String... paths) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (String path : paths) {
                out.putNextEntry(new ZipEntry(path));
                out.write(("content of " + path).getBytes());
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    @Test
    void ignoresDependencyAndBuildFoldersAtAnyDepth() {
        assertThat(ZipProjectStorage.ignored("node_modules/react/index.js")).isTrue();
        assertThat(ZipProjectStorage.ignored("web/node_modules/x.js")).isTrue();
        assertThat(ZipProjectStorage.ignored("target/app.jar")).isTrue();
        assertThat(ZipProjectStorage.ignored("api/.venv/lib/site.py")).isTrue();
        assertThat(ZipProjectStorage.ignored("src/__pycache__/a.pyc")).isTrue();
        assertThat(ZipProjectStorage.ignored(".DS_Store")).isTrue();
        assertThat(ZipProjectStorage.ignored("src/main/java/App.java")).isFalse();
        assertThat(ZipProjectStorage.ignored("src/build.js")).isFalse();
    }

    @Test
    void keepsEnvExampleButDropsSecrets() {
        assertThat(ZipProjectStorage.ignored(".env.example")).isFalse();
        assertThat(ZipProjectStorage.ignored("app/.env.local")).isTrue();
        assertThat(ZipProjectStorage.ignored("certs/server.pem")).isTrue();
    }

    @Test
    void commonRootDetectedWhenEverythingSitsInOneFolder() {
        assertThat(ZipProjectStorage.commonRoot(List.of("app/pom.xml", "app/src/A.java"))).isEqualTo("app/");
    }

    @Test
    void noCommonRootForMixedTopLevel() {
        assertThat(ZipProjectStorage.commonRoot(List.of("app/pom.xml", "README.md"))).isEmpty();
    }

    @Test
    void noCommonRootForSingleRootFile() {
        assertThat(ZipProjectStorage.commonRoot(List.of("index.html"))).isEmpty();
    }

    @Test
    void stripRemovesRootPrefix() {
        assertThat(ZipProjectStorage.strip("app/src/A.java", "app/")).isEqualTo("src/A.java");
        assertThat(ZipProjectStorage.strip("index.html", "")).isEqualTo("index.html");
    }

    @Test
    void executableDetection() {
        assertThat(ZipProjectStorage.executable("mvnw")).isTrue();
        assertThat(ZipProjectStorage.executable("backend/gradlew")).isTrue();
        assertThat(ZipProjectStorage.executable("scripts/deploy.sh")).isTrue();
        assertThat(ZipProjectStorage.executable("mvnw.cmd")).isFalse();
        assertThat(ZipProjectStorage.executable("src/App.java")).isFalse();
    }

    @Test
    void storeReturnsRootStrippedPathsWithoutJunk() throws Exception {
        var storage = new ZipProjectStorage(storageRoot.toString());
        var upload = new MockMultipartFile("file", "myapp.zip", "application/zip",
                zip("myapp/pom.xml", "myapp/src/main/java/App.java", "myapp/node_modules/x.js"));
        var stored = storage.store(upload, UUID.randomUUID());
        assertThat(stored.files()).isEqualTo(Set.of("pom.xml", "src/main/java/App.java"));
        assertThat(stored.path()).exists();
    }

    @Test
    void rejectsZipSlip() throws Exception {
        var storage = new ZipProjectStorage(storageRoot.toString());
        var upload = new MockMultipartFile("file", "evil.zip", "application/zip", zip("../../etc/passwd"));
        assertThatThrownBy(() -> storage.store(upload, UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unsafe");
    }
}
