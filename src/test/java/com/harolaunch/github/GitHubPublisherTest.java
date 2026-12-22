package com.harolaunch.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import com.harolaunch.common.api.UpstreamException;
import com.harolaunch.project.Project;
import com.harolaunch.support.FakeGitHub;
import com.harolaunch.support.Zips;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class GitHubPublisherTest {
    private static final String STATIC_SITE = "{\"staticSite\":true}";

    @TempDir Path dir;
    private final FakeGitHub github = new FakeGitHub();
    private final GitHubPublisher publisher = new GitHubPublisher(github, JsonMapper.builder().build(), Duration.ZERO);

    private Project project(String analysisJson, byte[] zip) throws Exception {
        Path archive = Files.write(dir.resolve(UUID.randomUUID() + ".zip"), zip);
        return new Project(UUID.randomUUID(), "Site", "", "p.zip", archive.toString(), analysisJson, "# My README");
    }

    private Project project(String... pathsAndTexts) throws Exception { return project("{}", Zips.of(pathsAndTexts)); }

    private static GitHubPublisher.Options newRepository(boolean isPrivate, String branch) {
        return new GitHubPublisher.Options("site", "demo", isPrivate, branch, "");
    }

    private static GitHubPublisher.Options existing(String branch) {
        return new GitHubPublisher.Options("", "", false, branch, "dev/site");
    }

    private GitHubPublisher.Result publish(Project project, GitHubPublisher.Options options) throws Exception {
        return publisher.publish(project, FakeGitHub.TOKEN, options, Map.of());
    }

    private Map<String, FakeGitHub.File> published() { return github.files("dev/site", github.repository("dev/site").defaultBranch); }

    private long calls(String call) { return github.calls.stream().filter(call::equals).count(); }

    // ---- what is published -----------------------------------------------------------------------------------------

    @Test
    void publishesTheProjectFolderAtTheRepositoryRoot() throws Exception {
        var result = publish(project("site/index.html", "<h1>Hi</h1>", "site/css/app.css", "b{}"), newRepository(true, ""));
        assertThat(result.repositoryUrl()).isEqualTo("https://github.com/dev/site");
        assertThat(published()).containsOnlyKeys("index.html", "css/app.css", "README.md");
        assertThat(published().get("index.html").text()).isEqualTo("<h1>Hi</h1>");
        assertThat(github.history("dev/site", "main")).containsExactly("Publish Site with HaroLaunch", "Initial commit");
    }

    @Test
    void leavesOutMetadataAndBuildOutput() throws Exception {
        publish(project("site/index.html", "x", "__MACOSX/site/._index.html", "x", "site/dist/bundle.js", "x", "site/src/build/tool.js", "x"),
                newRepository(true, ""));
        assertThat(published()).containsOnlyKeys("index.html", "src/build/tool.js", "README.md");
    }

    @Test
    void publishesTheEditedReadmeOnceHoweverItsNameIsWritten() throws Exception {
        publish(project("README.md", "old", "readme.md", "older", "index.html", "x"), newRepository(true, ""));
        assertThat(published()).containsOnlyKeys("README.md", "index.html");
        assertThat(published().get("README.md").text()).isEqualTo("# My README");
    }

    @Test
    void addsDeploymentFilesUnlessTheProjectHasThem() throws Exception {
        publisher.publish(project("index.html", "x", "vercel.json", "mine"), FakeGitHub.TOKEN, newRepository(true, ""),
                Map.of("netlify.toml", "[build]\n", "vercel.json", "generated"));
        assertThat(published().get("netlify.toml").text()).isEqualTo("[build]\n");
        assertThat(published().get("vercel.json").text()).isEqualTo("mine");
    }

    @Test
    void scriptsAreExecutableAndHaveUnixLineEndings() throws Exception {
        publish(project("mvnw", "#!/bin/sh\r\nexec mvn\r\n", "run/start.sh", "#!/bin/sh\r\n", "notes.txt", "a\r\nb"), newRepository(true, ""));
        assertThat(published().get("mvnw").mode()).isEqualTo("100755");
        assertThat(published().get("mvnw").text()).isEqualTo("#!/bin/sh\nexec mvn\n");
        assertThat(published().get("run/start.sh").text()).isEqualTo("#!/bin/sh\n");
        assertThat(published().get("notes.txt").mode()).isEqualTo("100644");
        assertThat(published().get("notes.txt").text()).isEqualTo("a\r\nb");
    }

    @Test
    void everyByteOfBinaryAndEmptyFilesSurvives() throws Exception {
        byte[] image = {(byte) 0x89, 'P', 'N', 'G', 0, (byte) 0xff, 13, 10};
        byte[] utf16 = "caf\u00e9".getBytes(StandardCharsets.UTF_16);
        byte[] withMark = "\uFEFFtext".getBytes(StandardCharsets.UTF_8);
        publish(project("{}", Zips.of(Map.of("logo.png", image, "utf16.txt", utf16, "bom.txt", withMark, "pkg/__init__.py", new byte[0],
                "caf\u00e9.txt", "\u20ac \uD83D\uDE80".getBytes(StandardCharsets.UTF_8)))), newRepository(true, ""));
        assertThat(published().get("logo.png").bytes()).isEqualTo(image);
        assertThat(published().get("utf16.txt").bytes()).isEqualTo(utf16);
        assertThat(published().get("bom.txt").bytes()).isEqualTo(withMark);
        assertThat(published().get("pkg/__init__.py").bytes()).isEmpty();
        assertThat(published().get("caf\u00e9.txt").text()).isEqualTo("\u20ac \uD83D\uDE80");
    }

    // ---- how much it asks of GitHub --------------------------------------------------------------------------------

    @Test
    void textFilesTravelTogetherInsteadOfOneRequestEach() throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>(Map.of("pom.xml", new byte[]{'x'}));
        for (int i = 0; i < 250; i++) files.put("src/File" + i + ".java", ("class File" + i + " {}").getBytes(StandardCharsets.UTF_8));
        publish(project("{}", Zips.of(files)), newRepository(true, ""));
        assertThat(published()).hasSize(252);
        assertThat(published().get("src/File249.java").text()).isEqualTo("class File249 {}");
        assertThat(calls("POST /repos/dev/site/git/blobs")).isZero();
        assertThat(calls("POST /repos/dev/site/git/trees")).isEqualTo(3);
    }

    @Test
    void largeTextFilesAreSplitOverSeveralRequests() throws Exception {
        String megabyte = "x".repeat(1024 * 1024);
        publish(project("a.txt", megabyte, "b.txt", megabyte, "c.txt", megabyte), newRepository(true, ""));
        assertThat(published()).containsOnlyKeys("a.txt", "b.txt", "c.txt", "README.md");
        assertThat(calls("POST /repos/dev/site/git/trees")).isEqualTo(2);
    }

    // ---- problems found before anything is created -----------------------------------------------------------------

    @Test
    void refusesTooManyFilesBeforeCreatingARepository() throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (int i = 0; i < 301; i++) files.put("f" + i, new byte[]{1});
        Project project = project("{}", Zips.of(files));
        assertThatThrownBy(() -> publish(project, newRepository(true, ""))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("300 files");
        assertThat(github.calls).isEmpty();
    }

    @Test
    void refusesAFileThatIsTooLargeBeforeCreatingARepositoryAndNamesIt() throws Exception {
        Project project = project("{}", Zips.of(Map.of("video.mp4", new byte[20 * 1024 * 1024 + 1])));
        assertThatThrownBy(() -> publish(project, newRepository(true, ""))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("video.mp4").hasMessageContaining("20 MB");
        assertThat(github.calls).isEmpty();
    }

    @Test
    void refusesInvalidNamesWithoutCallingGitHub() throws Exception {
        Project project = project("index.html", "x");
        for (String branch : new String[]{"/main", "a..b", "a b", "main/", "a//b", "main.lock", "-main", ".main", "a/.b", "main."})
            assertThatThrownBy(() -> publish(project, newRepository(true, branch))).as(branch).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("branch");
        for (String name : new String[]{"", "my site", ".", ".."})
            assertThatThrownBy(() -> publish(project, new GitHubPublisher.Options(name, "", true, "", ""))).as(name)
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Repository name");
        assertThat(github.calls).isEmpty();
    }

    @Test
    void shortensTheDescriptionToWhatGitHubAccepts() throws Exception {
        publish(project("index.html", "x"), new GitHubPublisher.Options("site", "Line one\r\nline two " + "x".repeat(400), true, "", ""));
        assertThat(github.repository("dev/site").description).startsWith("Line one line two xxx").hasSize(350);
    }

    // ---- branches and repositories ---------------------------------------------------------------------------------

    @Test
    void usesTheDefaultBranchOfTheAccount() throws Exception {
        github.newRepositoryBranch = "master";
        publish(project("index.html", "x"), newRepository(true, ""));
        assertThat(github.repository("dev/site").branches()).containsOnly("master");
        assertThat(published()).containsKey("index.html");
    }

    @Test
    void aChosenBranchBecomesTheDefaultOfANewRepository() throws Exception {
        publish(project("index.html", "x"), newRepository(true, "release/v1"));
        assertThat(github.repository("dev/site").defaultBranch).isEqualTo("release/v1");
        assertThat(published()).containsKey("index.html");
    }

    @Test
    void waitsUntilGitHubHasFinishedCreatingTheRepository() throws Exception {
        github.slowCreationLookups = 3;
        publish(project("index.html", "x"), newRepository(true, ""));
        assertThat(published()).containsKey("index.html");
    }

    @Test
    void keepsFilesAndHistoryOfAnExistingRepository() throws Exception {
        github.repositoryWith("dev/site", false, Map.of("LICENSE", "MIT", "index.html", "old"));
        publish(project("index.html", "new"), existing(""));
        assertThat(published()).containsOnlyKeys("LICENSE", "index.html", "README.md");
        assertThat(published().get("index.html").text()).isEqualTo("new");
        assertThat(github.history("dev/site", "main")).containsExactly("Publish Site with HaroLaunch", "Earlier work");
    }

    @Test
    void publishesToAnExistingRepositoryWithoutCommits() throws Exception {
        github.emptyRepository("dev/site", false);
        publish(project("index.html", "x"), existing(""));
        assertThat(published()).containsOnlyKeys("index.html", "README.md");
        assertThat(published().get("README.md").text()).isEqualTo("# My README");
    }

    @Test
    void explainsThatAChosenBranchDoesNotExist() throws Exception {
        github.repositoryWith("dev/site", false, Map.of("LICENSE", "MIT"));
        Project project = project("index.html", "x");
        assertThatThrownBy(() -> publish(project, existing("gh-pages"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Branch gh-pages does not exist in dev/site.");
    }

    @Test
    void explainsWhichPermissionWorkflowFilesNeed() throws Exception {
        Project project = project("index.html", "x", ".github/workflows/ci.yml", "on: push");
        assertThatThrownBy(() -> publisher.publish(project, FakeGitHub.TOKEN_WITHOUT_WORKFLOWS, newRepository(true, ""), Map.of()))
                .isInstanceOf(UpstreamException.class).hasMessageContaining(".github/workflows").hasMessageContaining("Workflows permission")
                .hasMessageContaining("dev/site was already created");
    }

    // ---- GitHub Pages ----------------------------------------------------------------------------------------------

    private Project website() throws Exception { return project(STATIC_SITE, Zips.of("index.html", "x")); }

    @Test
    void putsAPublicWebsiteOnline() throws Exception {
        var result = publish(website(), newRepository(false, "live"));
        assertThat(result.pagesUrl()).isEqualTo("https://dev.github.io/site/");
        assertThat(result.pagesNote()).isNull();
        assertThat(github.repository("dev/site").pagesBranch).isEqualTo("live");
    }

    @Test
    void doesNotTryPagesForAPrivateRepository() throws Exception {
        var result = publish(website(), newRepository(true, ""));
        assertThat(result.pagesUrl()).isNull();
        assertThat(result.pagesNote()).contains("private");
        assertThat(calls("POST /repos/dev/site/pages")).isZero();
    }

    @Test
    void aPagesProblemDoesNotFailThePublish() throws Exception {
        github.pagesFailure = 403;
        var result = publish(website(), newRepository(false, ""));
        assertThat(result.repositoryUrl()).isEqualTo("https://github.com/dev/site");
        assertThat(result.pagesUrl()).isNull();
        assertThat(result.pagesNote()).contains("403");
    }

    @Test
    void keepsTheAddressOfAWebsiteThatIsAlreadyOnline() throws Exception {
        github.repositoryWith("dev/site", false, Map.of("index.html", "old")).pagesUrl = "https://www.example.com/";
        assertThat(publish(website(), existing("")).pagesUrl()).isEqualTo("https://www.example.com/");
    }
}
