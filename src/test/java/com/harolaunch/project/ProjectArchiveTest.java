package com.harolaunch.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import com.harolaunch.support.Zips;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectArchiveTest {
    @TempDir Path dir;

    private ProjectArchive open(byte[] zip) throws Exception {
        return ProjectArchive.open(Files.write(dir.resolve("project.zip"), zip));
    }

    /** The publishable files of an archive with these paths. */
    private Set<String> files(String... paths) throws Exception {
        String[] withText = Arrays.stream(paths).flatMap(path -> java.util.stream.Stream.of(path, "content of " + path)).toArray(String[]::new);
        try (ProjectArchive archive = open(Zips.of(withText))) { return archive.files(); }
    }

    // ---- what is published -----------------------------------------------------------------------------------------

    @Test
    void removesTheSingleTopFolder() throws Exception {
        assertThat(files("app/pom.xml", "app/src/A.java")).containsExactly("pom.xml", "src/A.java");
    }

    @Test
    void keepsPathsWhenThereIsMoreThanOneTopLevelEntry() throws Exception {
        assertThat(files("app/pom.xml", "README.md")).containsExactly("README.md", "app/pom.xml");
        assertThat(files("index.html")).containsExactly("index.html");
    }

    @Test
    void skipsDependenciesCachesAndEditorFoldersAtAnyDepth() throws Exception {
        assertThat(files("node_modules/react/index.js", "web/node_modules/x.js", "api/.venv/lib/site.py", "src/__pycache__/a.pyc",
                "web/.next/server/page.js", ".git/config", ".idea/workspace.xml", ".DS_Store", "pom.xml", "src/build.js", "src/main/java/App.java"))
                .containsExactly("pom.xml", "src/build.js", "src/main/java/App.java");
    }

    @Test
    void macOsMetadataDoesNotPreventRemovingTheTopFolder() throws Exception {
        assertThat(files("myapp/index.html", "__MACOSX/myapp/._index.html", "myapp/._style.css", "myapp/style.css"))
                .containsExactly("index.html", "style.css");
    }

    @Test
    void skipsSecretsButKeepsExampleEnvironmentFiles() throws Exception {
        assertThat(files(".env", "app/.env.local", ".env.example", "app/.env.sample", "certs/server.pem", "certs/server.PFX", "keys/id_rsa",
                "keys/id_ed25519", "android/release.keystore", ".git-credentials", ".netrc", ".ssh/config", ".aws/credentials", "src/key.js"))
                .containsExactly(".env.example", "app/.env.sample", "src/key.js");
    }

    @Test
    void skipsBuildOutputAtTheRootAndNextToABuildFile() throws Exception {
        assertThat(files("api/pom.xml", "api/target/app.jar", "api/core/pom.xml", "api/core/target/core.jar", "api/web/package.json", "api/web/dist/app.js"))
                .containsExactly("core/pom.xml", "pom.xml", "web/package.json");
    }

    @Test
    void keepsSourceFoldersThatOnlyLookLikeBuildOutput() throws Exception {
        assertThat(files("api/pom.xml", "api/src/main/java/com/acme/build/BuildService.java", "api/web/dist/keep.js"))
                .containsExactly("pom.xml", "src/main/java/com/acme/build/BuildService.java", "web/dist/keep.js");
    }

    @Test
    void thousandsOfSkippedFilesDoNotCountTowardsTheLimit() throws Exception {
        String[] paths = IntStream.range(0, 6001).mapToObj(i -> i == 0 ? "web/package.json" : "web/node_modules/pkg" + i + "/index.js").toArray(String[]::new);
        assertThat(files(paths)).containsExactly("package.json");
    }

    // ---- archives written by different tools -----------------------------------------------------------------------

    @Test
    void windowsPowerShellArchive() throws Exception {
        byte[] zip = new Zips.Raw().stored("app\\empty\\".getBytes(), "").stored("app\\src\\Main.java".getBytes(), "class Main {}").build();
        try (ProjectArchive archive = open(zip)) {
            assertThat(archive.files()).containsExactly("src/Main.java");
            assertThat(archive.read("src/Main.java")).asString().isEqualTo("class Main {}");
        }
    }

    @Test
    void currentFolderPrefix() throws Exception {
        assertThat(files("./index.html", "./css/style.css")).containsExactly("css/style.css", "index.html");
    }

    @Test
    void namesInTheOldWindowsEncoding() throws Exception {
        try (ProjectArchive archive = open(new Zips.Raw().stored("résumé.txt".getBytes(Charset.forName("IBM437")), "hello").build())) {
            assertThat(archive.files()).containsExactly("résumé.txt");
        }
    }

    @Test
    void streamedArchiveWithSizesAfterTheData() throws Exception {
        try (ProjectArchive archive = open(new Zips.Raw().storedWithDescriptor("index.html", "<h1>Hi</h1>").build())) {
            archive.verify();
            assertThat(archive.read("index.html")).asString().isEqualTo("<h1>Hi</h1>");
        }
    }

    // ---- archives that must be refused -----------------------------------------------------------------------------

    private void assertRefused(byte[] zip, String... messageParts) {
        assertThatThrownBy(() -> { try (ProjectArchive archive = open(zip)) { archive.verify(); } })
                .isInstanceOf(IllegalArgumentException.class).message().contains(messageParts);
    }

    @Test
    void pathsThatLeaveTheProject() {
        assertRefused(Zips.of("../../etc/passwd", "x"), "unsafe path");
        assertRefused(Zips.of("/etc/passwd", "x"), "absolute path");
        assertRefused(Zips.of("C:\\Windows\\evil.dll", "x"), "absolute path");
    }

    @Test
    void twoFilesWithOnePath() { assertRefused(Zips.of("a/b.txt", "1", "a\\b.txt", "2"), "duplicate"); }

    @Test
    void nothingToPublish() { assertRefused(Zips.of("node_modules/x.js", "x", ".env", "y"), "any publishable files"); }

    @Test
    void notAZipOrCutOff() {
        byte[] whole = Zips.of("index.html", "<h1>Hello</h1>");
        assertRefused("this is not a zip".getBytes(), "not a ZIP archive, or it is damaged");
        assertRefused(Arrays.copyOf(whole, whole.length / 2), "not a ZIP archive, or it is damaged");
    }

    @Test
    void passwordProtected() { assertRefused(new Zips.Raw().encrypted("index.html").build(), "password"); }

    @Test
    void damagedProjectFile() { assertRefused(new Zips.Raw().unreadable("index.html").build(), "damaged", "index.html"); }

    @Test
    void contentThatDoesNotMatchItsChecksum() {
        byte[] zip = new Zips.Raw().stored("index.html".getBytes(), "<h1>Hello</h1>").build();
        zip[45] ^= 1; // inside the file's data
        assertRefused(zip, "damaged", "index.html");
    }

    @Test
    void moreThan250MegabytesUnpacked() {
        assertRefused(new Zips.Raw().claiming("a.bin", 150).claiming("b.bin", 101).build(), "250 MB");
    }

    @Test
    void fileThatUnpacksToMoreThanItClaims() { assertRefused(new Zips.Raw().bomb("data.bin", 2).build(), "damaged", "data.bin"); }

    @Test
    void skippedFilesAreNeverUnpacked() throws Exception {
        byte[] zip = new Zips.Raw().unreadable("node_modules/broken.js").claiming("target/huge.jar", 2000)
                .stored("index.html".getBytes(), "ok").build();
        try (ProjectArchive archive = open(zip)) {
            archive.verify();
            assertThat(archive.files()).containsExactly("index.html");
        }
    }

    @Test
    void missingArchive() {
        assertThatThrownBy(() -> ProjectArchive.open(dir.resolve("gone.zip")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("missing from storage");
    }

    // ---- reading text ----------------------------------------------------------------------------------------------

    @Test
    void readsTextInTheEncodingsWindowsToolsWrite() throws Exception {
        byte[] utf8WithMark = "\uFEFF# Título".getBytes(StandardCharsets.UTF_8);
        byte[] utf16 = "\uFEFFflask==3.0".getBytes(StandardCharsets.UTF_16LE); // "pip freeze > requirements.txt" in Windows PowerShell
        byte[] ansi = "café".getBytes(Charset.forName("windows-1252"));
        try (ProjectArchive archive = open(Zips.of(Map.of("README.md", utf8WithMark, "requirements.txt", utf16, "notes.txt", ansi)))) {
            assertThat(archive.text("README.md")).isEqualTo("# Título");
            assertThat(archive.text("requirements.txt")).isEqualTo("flask==3.0");
            assertThat(archive.text("notes.txt")).isEqualTo("café");
            assertThat(archive.text("missing.txt")).isEmpty();
        }
    }
}
