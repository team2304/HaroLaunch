package com.harolaunch.github;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import com.harolaunch.common.api.UpstreamException;
import com.harolaunch.project.Project;
import com.harolaunch.project.ZipProjectStorage;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes a stored project archive to GitHub as a single commit using the Git Data API
 * (blobs → tree → commit → ref), then enables GitHub Pages for public static sites.
 */
@Service
public class GitHubPublisher {
    private static final int MAX_FILES = 300;
    private static final long MAX_TOTAL_BYTES = 50L * 1024 * 1024;
    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;

    private final GitHubClient github;
    private final JsonMapper json;

    public record Options(String repositoryName, String description, boolean isPrivate, String branch, String existingRepository) {}
    public record Result(String repositoryUrl, String fullName, String pagesUrl, String pagesNote) {}

    public GitHubPublisher(GitHubClient github, JsonMapper json) {
        this.github = github;
        this.json = json;
    }

    public Result publish(Project project, String token, Options options, Map<String, String> extraFiles) throws IOException {
        if (token == null || token.isBlank() || token.length() > 500) throw new IllegalArgumentException("Provide a GitHub personal access token.");
        String existing = options.existingRepository() == null ? "" : options.existingRepository().trim();
        String requestedBranch = options.branch() == null ? "" : options.branch().trim();
        if (!requestedBranch.isBlank() && (!requestedBranch.matches("[A-Za-z0-9._/-]{1,100}") || requestedBranch.startsWith("/") || requestedBranch.contains("..")))
            throw new IllegalArgumentException("Invalid branch name.");

        Map<String, Object> repo = existing.isBlank() ? createRepository(token, options) : findRepository(token, existing);
        String fullName = string(repo, "full_name");
        String apiBase = "/repos/" + fullName;
        String defaultBranch = repo.get("default_branch") instanceof String name ? name : "main";
        String branch = requestedBranch.isBlank() ? defaultBranch : requestedBranch;

        // A brand-new repo starts from its default branch; an existing repo publishes onto the chosen branch.
        String sourceBranch = existing.isBlank() ? defaultBranch : branch;
        String parentCommit = headCommit(apiBase, sourceBranch, token);
        String baseTree = null;
        if (parentCommit != null) {
            Map<String, Object> commit = github.call("GET", apiBase + "/git/commits/" + parentCommit, token, null);
            baseTree = string(object(commit, "tree"), "sha");
            if (existing.isBlank() && !branch.equals(defaultBranch))
                github.call("POST", apiBase + "/git/refs", token, Map.of("ref", "refs/heads/" + branch, "sha", parentCommit));
        } else if (!existing.isBlank() && !branch.equals(defaultBranch)) {
            throw new IllegalArgumentException("Branch " + branch + " does not exist in " + fullName + ".");
        }

        List<Map<String, Object>> tree = uploadFiles(project, apiBase, token, extraFiles);
        Map<String, Object> treeRequest = baseTree == null ? Map.of("tree", tree) : Map.of("base_tree", baseTree, "tree", tree);
        String treeSha = string(github.call("POST", apiBase + "/git/trees", token, treeRequest), "sha");
        String message = "Publish " + project.getName() + " with HaroLaunch";
        Map<String, Object> commitRequest = parentCommit == null
                ? Map.of("message", message, "tree", treeSha)
                : Map.of("message", message, "tree", treeSha, "parents", List.of(parentCommit));
        String commitSha = string(github.call("POST", apiBase + "/git/commits", token, commitRequest), "sha");
        boolean branchExists = parentCommit != null;
        if (branchExists) github.call("PATCH", apiBase + "/git/refs/heads/" + branch, token, Map.of("sha", commitSha, "force", false));
        else github.call("POST", apiBase + "/git/refs", token, Map.of("ref", "refs/heads/" + branch, "sha", commitSha));

        boolean isPrivate = !Boolean.FALSE.equals(repo.get("private"));
        String pagesUrl = null;
        String pagesNote = null;
        if (isStaticSite(project)) {
            if (isPrivate) pagesNote = "GitHub Pages was skipped because the repository is private. Make it public to go live automatically.";
            else {
                try { pagesUrl = enablePages(apiBase, fullName, branch, token); }
                catch (UpstreamException exception) { pagesNote = "GitHub Pages could not be enabled (" + exception.getMessage() + ")."; }
            }
        }
        return new Result(string(repo, "html_url"), fullName, pagesUrl, pagesNote);
    }

    private Map<String, Object> createRepository(String token, Options options) {
        String name = options.repositoryName() == null ? "" : options.repositoryName().trim();
        if (!name.matches("[A-Za-z0-9._-]{1,100}")) throw new IllegalArgumentException("Repository name may use letters, numbers, dots, underscores, and hyphens.");
        return github.call("POST", "/user/repos", token, Map.of("name", name,
                "description", options.description() == null ? "" : options.description(),
                "private", options.isPrivate(), "auto_init", true));
    }

    private Map<String, Object> findRepository(String token, String existing) {
        if (!existing.matches("[A-Za-z0-9-]+/[A-Za-z0-9._-]{1,100}")) throw new IllegalArgumentException("Enter an existing repository as owner/name.");
        return github.call("GET", "/repos/" + existing, token, null);
    }

    /** Returns the branch head SHA, or null when the branch (or the whole repository) is still empty. */
    private String headCommit(String apiBase, String branch, String token) {
        try {
            return string(object(github.call("GET", apiBase + "/git/ref/heads/" + branch, token, null), "object"), "sha");
        } catch (UpstreamException exception) {
            if (exception.status() == 404 || exception.status() == 409) return null;
            throw exception;
        }
    }

    private List<Map<String, Object>> uploadFiles(Project project, String apiBase, String token, Map<String, String> extraFiles) throws IOException {
        Path archive = Path.of(project.getArchivePath());
        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                String path = ZipProjectStorage.safeName(entry.getName());
                if (!entry.isDirectory() && !ZipProjectStorage.ignored(path)) names.add(path);
            }
        }
        String root = ZipProjectStorage.commonRoot(names);
        List<Map<String, Object>> tree = new ArrayList<>();
        Set<String> published = new HashSet<>();
        long total = 0;
        try (InputStream raw = Files.newInputStream(archive); ZipInputStream zip = new ZipInputStream(raw)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                String original = ZipProjectStorage.safeName(entry.getName());
                if (entry.isDirectory() || ZipProjectStorage.ignored(original)) continue;
                String path = ZipProjectStorage.strip(original, root);
                if (ZipProjectStorage.buildOutput(path)) continue;
                byte[] bytes = zip.readNBytes(MAX_FILE_BYTES + 1);
                if (bytes.length > MAX_FILE_BYTES) throw new IllegalArgumentException("Each GitHub file must be 20 MB or smaller.");
                if (path.equalsIgnoreCase("README.md")) { path = "README.md"; bytes = project.getReadmeContent().getBytes(StandardCharsets.UTF_8); }
                total += bytes.length;
                if (published.size() + 1 > MAX_FILES || total > MAX_TOTAL_BYTES)
                    throw new IllegalArgumentException("GitHub publishing is limited to 300 files and 50 MB per project.");
                tree.add(blob(apiBase, token, path, bytes));
                published.add(path.toLowerCase(Locale.ROOT));
            }
        }
        Map<String, String> additions = new HashMap<>(extraFiles);
        additions.putIfAbsent("README.md", project.getReadmeContent());
        for (var file : additions.entrySet())
            if (published.add(file.getKey().toLowerCase(Locale.ROOT)))
                tree.add(blob(apiBase, token, file.getKey(), file.getValue().getBytes(StandardCharsets.UTF_8)));
        return tree;
    }

    private Map<String, Object> blob(String apiBase, String token, String path, byte[] bytes) {
        String sha = string(github.call("POST", apiBase + "/git/blobs", token,
                Map.of("content", Base64.getEncoder().encodeToString(bytes), "encoding", "base64")), "sha");
        return Map.of("path", path, "mode", ZipProjectStorage.executable(path) ? "100755" : "100644", "type", "blob", "sha", sha);
    }

    private String enablePages(String apiBase, String fullName, String branch, String token) {
        try {
            Map<String, Object> pages = github.call("POST", apiBase + "/pages", token,
                    Map.of("source", Map.of("branch", branch, "path", "/")));
            if (pages.get("html_url") instanceof String url && url.startsWith("https://")) return url;
        } catch (UpstreamException exception) {
            if (exception.status() != 409) throw exception; // 409: Pages is already enabled for this repository
        }
        String owner = fullName.substring(0, fullName.indexOf('/')).toLowerCase(Locale.ROOT);
        String name = fullName.substring(fullName.indexOf('/') + 1);
        return name.equalsIgnoreCase(owner + ".github.io") ? "https://" + owner + ".github.io/" : "https://" + owner + ".github.io/" + name + "/";
    }

    private boolean isStaticSite(Project project) {
        try { return json.readTree(project.getAnalysisJson()).path("staticSite").asBoolean(false); }
        catch (RuntimeException exception) { return false; }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Map<String, Object> source, String key) {
        if (!(source.get(key) instanceof Map<?, ?> value)) throw new UpstreamException(0, "GitHub response is missing " + key + ".");
        return (Map<String, Object>) value;
    }

    private static String string(Map<String, Object> source, String key) {
        if (!(source.get(key) instanceof String text)) throw new UpstreamException(0, "GitHub response is missing " + key + ".");
        return text;
    }
}
