package com.harolaunch.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import com.harolaunch.common.api.UpstreamException;
import com.harolaunch.project.Project;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

@SuppressWarnings("unchecked")
class GitHubPublisherTest {
    private static final String API = "/repos/dev/site";
    private static final String TOKEN = "ghp_test";

    @TempDir Path dir;
    private GitHubClient client;
    private GitHubPublisher publisher;
    private final Map<String, String> blobContents = new HashMap<>();

    @BeforeEach
    void setUp() {
        client = mock(GitHubClient.class);
        publisher = new GitHubPublisher(client, JsonMapper.builder().build());
        AtomicInteger blobs = new AtomicInteger();
        when(client.call(eq("POST"), eq(API + "/git/blobs"), eq(TOKEN), any())).thenAnswer(call -> {
            Map<String, Object> body = call.getArgument(3);
            String sha = "blob" + blobs.incrementAndGet();
            blobContents.put(sha, new String(Base64.getDecoder().decode((String) body.get("content")), StandardCharsets.UTF_8));
            return Map.of("sha", sha);
        });
        when(client.call(eq("POST"), eq(API + "/git/trees"), eq(TOKEN), any())).thenReturn(Map.of("sha", "tree1"));
        when(client.call(eq("POST"), eq(API + "/git/commits"), eq(TOKEN), any())).thenReturn(Map.of("sha", "commit2"));
    }

    private void newRepo(boolean isPrivate, boolean emptyRepo) {
        when(client.call(eq("POST"), eq("/user/repos"), eq(TOKEN), any())).thenReturn(Map.of(
                "full_name", "dev/site", "html_url", "https://github.com/dev/site",
                "default_branch", "main", "private", isPrivate));
        if (emptyRepo) {
            when(client.call("GET", API + "/git/ref/heads/main", TOKEN, null))
                    .thenThrow(new UpstreamException(409, "Git Repository is empty."));
        } else {
            when(client.call("GET", API + "/git/ref/heads/main", TOKEN, null)).thenReturn(Map.of("object", Map.of("sha", "commit1")));
            when(client.call("GET", API + "/git/commits/commit1", TOKEN, null)).thenReturn(Map.of("tree", Map.of("sha", "tree0")));
        }
    }

    private Project project(String analysisJson, String... paths) throws Exception {
        Path archive = dir.resolve("p.zip");
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(archive.toFile()))) {
            for (String path : paths) {
                out.putNextEntry(new ZipEntry(path));
                out.write(("original " + path).getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return new Project(java.util.UUID.randomUUID(), "Site", "", "p.zip", archive.toString(), analysisJson, "# Generated README");
    }

    private static GitHubPublisher.Options options(boolean isPrivate) {
        return new GitHubPublisher.Options("site", "demo", isPrivate, "", "");
    }

    private Map<String, Map<String, Object>> publishedTree() {
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(client).call(eq("POST"), eq(API + "/git/trees"), eq(TOKEN), body.capture());
        List<Map<String, Object>> tree = (List<Map<String, Object>>) ((Map<String, Object>) body.getValue()).get("tree");
        return tree.stream().collect(Collectors.toMap(entry -> (String) entry.get("path"), entry -> entry));
    }

    @Test
    void publishesAtRepoRootWhenZipHasSingleFolder() throws Exception {
        newRepo(true, false);
        publisher.publish(project("{}", "site/index.html", "site/css/app.css"), TOKEN, options(true), Map.of());
        assertThat(publishedTree()).containsOnlyKeys("index.html", "css/app.css", "README.md");
    }

    @Test
    void replacesNestedReadmeInsteadOfDuplicatingIt() throws Exception {
        newRepo(true, false);
        publisher.publish(project("{}", "site/README.md", "site/index.html"), TOKEN, options(true), Map.of());
        var tree = publishedTree();
        assertThat(tree).containsOnlyKeys("README.md", "index.html");
        assertThat(blobContents.get((String) tree.get("README.md").get("sha"))).isEqualTo("# Generated README");
    }

    @Test
    void marksWrapperScriptsExecutable() throws Exception {
        newRepo(true, false);
        publisher.publish(project("{}", "api/mvnw", "api/pom.xml"), TOKEN, options(true), Map.of());
        var tree = publishedTree();
        assertThat(tree.get("mvnw").get("mode")).isEqualTo("100755");
        assertThat(tree.get("pom.xml").get("mode")).isEqualTo("100644");
    }

    @Test
    void addsDeployConfigFilesUnlessProjectHasThem() throws Exception {
        newRepo(true, false);
        publisher.publish(project("{}", "index.html", "vercel.json"), TOKEN, options(true),
                Map.of("netlify.toml", "[build]\n", "vercel.json", "{}"));
        var tree = publishedTree();
        assertThat(tree).containsKeys("netlify.toml", "vercel.json");
        assertThat(blobContents.get((String) tree.get("vercel.json").get("sha"))).isEqualTo("original vercel.json");
    }

    @Test
    void enablesPagesForPublicStaticSite() throws Exception {
        newRepo(false, false);
        when(client.call(eq("POST"), eq(API + "/pages"), eq(TOKEN), any()))
                .thenReturn(Map.of("html_url", "https://dev.github.io/site/"));
        var result = publisher.publish(project("{\"staticSite\":true}", "index.html"), TOKEN, options(false), Map.of());
        assertThat(result.pagesUrl()).isEqualTo("https://dev.github.io/site/");
        assertThat(result.pagesNote()).isNull();
    }

    @Test
    void skipsPagesForPrivateRepo() throws Exception {
        newRepo(true, false);
        var result = publisher.publish(project("{\"staticSite\":true}", "index.html"), TOKEN, options(true), Map.of());
        verify(client, never()).call(anyString(), eq(API + "/pages"), anyString(), any());
        assertThat(result.pagesUrl()).isNull();
        assertThat(result.pagesNote()).contains("private");
    }

    @Test
    void pagesFailureDoesNotFailPublish() throws Exception {
        newRepo(false, false);
        when(client.call(eq("POST"), eq(API + "/pages"), eq(TOKEN), any()))
                .thenThrow(new UpstreamException(403, "GitHub returned 403: Resource not accessible by personal access token"));
        var result = publisher.publish(project("{\"staticSite\":true}", "index.html"), TOKEN, options(false), Map.of());
        assertThat(result.repositoryUrl()).isEqualTo("https://github.com/dev/site");
        assertThat(result.pagesUrl()).isNull();
        assertThat(result.pagesNote()).contains("403");
    }

    @Test
    void pagesAlreadyEnabledUsesComputedUrl() throws Exception {
        newRepo(false, false);
        when(client.call(eq("POST"), eq(API + "/pages"), eq(TOKEN), any()))
                .thenThrow(new UpstreamException(409, "GitHub Pages is already enabled."));
        var result = publisher.publish(project("{\"staticSite\":true}", "index.html"), TOKEN, options(false), Map.of());
        assertThat(result.pagesUrl()).isEqualTo("https://dev.github.io/site/");
    }

    @Test
    void emptyNewRepoCreatesBranchRef() throws Exception {
        newRepo(true, true);
        publisher.publish(project("{}", "index.html"), TOKEN, options(true), Map.of());
        verify(client).call(eq("POST"), eq(API + "/git/refs"), eq(TOKEN),
                eq(Map.of("ref", "refs/heads/main", "sha", "commit2")));
    }

    @Test
    void existingHistoryIsFastForwarded() throws Exception {
        newRepo(true, false);
        publisher.publish(project("{}", "index.html"), TOKEN, options(true), Map.of());
        verify(client).call(eq("PATCH"), eq(API + "/git/refs/heads/main"), eq(TOKEN),
                eq(Map.of("sha", "commit2", "force", false)));
    }

    @Test
    void newRepoWithoutBranchPublishesToItsDefaultBranch() throws Exception {
        when(client.call(eq("POST"), eq("/user/repos"), eq(TOKEN), any())).thenReturn(Map.of(
                "full_name", "dev/site", "html_url", "https://github.com/dev/site", "default_branch", "master", "private", true));
        when(client.call("GET", API + "/git/ref/heads/master", TOKEN, null)).thenReturn(Map.of("object", Map.of("sha", "commit1")));
        when(client.call("GET", API + "/git/commits/commit1", TOKEN, null)).thenReturn(Map.of("tree", Map.of("sha", "tree0")));
        publisher.publish(project("{}", "index.html"), TOKEN, options(true), Map.of());
        verify(client).call(eq("PATCH"), eq(API + "/git/refs/heads/master"), eq(TOKEN), eq(Map.of("sha", "commit2", "force", false)));
        verify(client, never()).call(eq("POST"), eq(API + "/git/refs"), anyString(), any());
    }

    @Test
    void publishSkipsMacMetadataAndRootBuildOutput() throws Exception {
        newRepo(true, false);
        publisher.publish(project("{}", "site/index.html", "__MACOSX/site/._index.html", "site/dist/bundle.js", "site/src/build/tool.js"),
                TOKEN, options(true), Map.of());
        assertThat(publishedTree()).containsOnlyKeys("index.html", "src/build/tool.js", "README.md");
    }
}
