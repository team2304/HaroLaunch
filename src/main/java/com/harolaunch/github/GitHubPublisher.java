package com.harolaunch.github;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import tools.jackson.databind.json.JsonMapper;
import com.harolaunch.project.Project;
import com.harolaunch.project.ZipProjectStorage;
import org.springframework.stereotype.Service;

@Service
public class GitHubPublisher {
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    public record Result(String repositoryUrl, String fullName) {}
    public record Options(String repositoryName, String description, boolean isPrivate, String branch, String existingRepository) {}

    public GitHubPublisher(JsonMapper json) { this.json = json; }

    public Result publish(Project project, String token, Options options) throws IOException, InterruptedException {
        if (token == null || token.isBlank() || token.length() > 500) throw new IllegalArgumentException("Provide a GitHub personal access token.");
        String existing = options.existingRepository() == null ? "" : options.existingRepository().trim();
        Map<String, Object> repo;
        if (existing.isBlank()) {
            String repoName = options.repositoryName().trim();
            if (!repoName.matches("[A-Za-z0-9._-]{1,100}")) throw new IllegalArgumentException("Repository name may use letters, numbers, dots, underscores, and hyphens.");
            repo = call("POST", "/user/repos", token, Map.of("name", repoName,
                    "description", options.description() == null ? "" : options.description(), "private", options.isPrivate(), "auto_init", true));
        } else {
            if (!existing.matches("[A-Za-z0-9-]+/[A-Za-z0-9._-]{1,100}")) throw new IllegalArgumentException("Enter an existing repository as owner/name.");
            repo = call("GET", "/repos/" + existing, token, null);
        }
        String requestedBranch = options.branch() == null ? "" : options.branch().trim();
        if (!requestedBranch.isBlank() && (!requestedBranch.matches("[A-Za-z0-9._/-]{1,100}") || requestedBranch.startsWith("/") || requestedBranch.contains("..")))
            throw new IllegalArgumentException("Invalid default branch name.");
        String fullName = string(repo, "full_name");
        String apiBase = "/repos/" + fullName;

        String defaultBranch = repo.get("default_branch") instanceof String name ? name : "main";
        String branch = requestedBranch.isBlank() ? (existing.isBlank() ? "main" : defaultBranch) : requestedBranch;
        String parentCommit;
        String baseTree;
        if (existing.isBlank() && repo.get("size") instanceof Number size && size.intValue() == 0) {
            parentCommit = null;
            baseTree = null;
        } else if (existing.isBlank()) {
            Map<String, Object> ref = call("GET", apiBase + "/git/ref/heads/" + defaultBranch, token, null);
            parentCommit = string((Map<String, Object>) ref.get("object"), "sha");
            Map<String, Object> currentCommit = call("GET", apiBase + "/git/commits/" + parentCommit, token, null);
            baseTree = string((Map<String, Object>) currentCommit.get("tree"), "sha");
            if (!branch.equals(defaultBranch)) call("POST", apiBase + "/git/refs", token, Map.of("ref", "refs/heads/" + branch, "sha", parentCommit));
        } else {
            try {
                Map<String, Object> ref = call("GET", apiBase + "/git/ref/heads/" + branch, token, null);
                parentCommit = string((Map<String, Object>) ref.get("object"), "sha");
                Map<String, Object> currentCommit = call("GET", apiBase + "/git/commits/" + parentCommit, token, null);
                baseTree = string((Map<String, Object>) currentCommit.get("tree"), "sha");
            } catch (IllegalStateException missingBranch) {
                if (!branch.equals(defaultBranch)) throw missingBranch;
                parentCommit = null;
                baseTree = null;
            }
        }

        List<Map<String, Object>> tree = new ArrayList<>();
        long total = 0;
        int count = 0;
        boolean hasReadme = false;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(java.nio.file.Path.of(project.getArchivePath())))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String path = ZipProjectStorage.safeName(entry.getName());
                if (ZipProjectStorage.ignored(path)) continue;
                byte[] bytes = zip.readNBytes(20 * 1024 * 1024 + 1);
                if (bytes.length > 20 * 1024 * 1024) throw new IllegalArgumentException("Each GitHub file must be 20 MB or smaller.");
                total += bytes.length;
                if (++count > 300 || total > 50L * 1024 * 1024) throw new IllegalArgumentException("GitHub publishing is limited to 300 files and 50 MB per project.");
                if (path.equalsIgnoreCase("README.md")) {
                    hasReadme = true;
                    bytes = project.getReadmeContent().getBytes(StandardCharsets.UTF_8);
                }
                String sha = string(call("POST", apiBase + "/git/blobs", token, Map.of(
                        "content", Base64.getEncoder().encodeToString(bytes), "encoding", "base64")), "sha");
                tree.add(Map.of("path", path, "mode", "100644", "type", "blob", "sha", sha));
                zip.closeEntry();
            }
        }
        if (!hasReadme) {
            String sha = string(call("POST", apiBase + "/git/blobs", token, Map.of(
                    "content", Base64.getEncoder().encodeToString(project.getReadmeContent().getBytes(StandardCharsets.UTF_8)), "encoding", "base64")), "sha");
            tree.add(Map.of("path", "README.md", "mode", "100644", "type", "blob", "sha", sha));
        }
        Map<String, Object> treeRequest = baseTree == null ? Map.of("tree", tree) : Map.of("base_tree", baseTree, "tree", tree);
        Map<String, Object> newTree = call("POST", apiBase + "/git/trees", token, treeRequest);
        Map<String, Object> commitRequest = parentCommit == null
                ? Map.of("message", "Publish " + project.getName() + " with HaroLaunch", "tree", string(newTree, "sha"))
                : Map.of("message", "Publish " + project.getName() + " with HaroLaunch", "tree", string(newTree, "sha"), "parents", List.of(parentCommit));
        Map<String, Object> commit = call("POST", apiBase + "/git/commits", token, commitRequest);
        if (parentCommit == null) call("POST", apiBase + "/git/refs", token, Map.of("ref", "refs/heads/" + branch, "sha", string(commit, "sha")));
        else call("PATCH", apiBase + "/git/refs/heads/" + branch, token, Map.of("sha", string(commit, "sha"), "force", false));
        return new Result(string(repo, "html_url"), fullName);
    }

    private Map<String, Object> call(String method, String path, String token, Object body) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("https://api.github.com" + path))
                .timeout(Duration.ofSeconds(60)).header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28").header("Authorization", "Bearer " + token);
        if (body == null) builder.method(method, HttpRequest.BodyPublishers.noBody());
        else builder.header("Content-Type", "application/json").method(method,
                HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String detail;
            try { detail = json.readTree(response.body()).path("message").asText("GitHub request failed"); }
            catch (Exception ignored) { detail = "GitHub request failed"; }
            throw new IllegalStateException("GitHub returned " + response.statusCode() + ": " + detail);
        }
        @SuppressWarnings("unchecked") Map<String, Object> result = (Map<String, Object>) (Map<?, ?>) json.readValue(response.body(), Map.class);
        return result;
    }

    private static String string(Map<String, Object> object, String key) {
        Object value = object.get(key);
        if (!(value instanceof String text)) throw new IllegalStateException("GitHub response is missing " + key + ".");
        return text;
    }
}
