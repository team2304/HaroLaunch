package com.harolaunch.github;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import com.harolaunch.common.api.UpstreamException;
import com.harolaunch.project.Project;
import com.harolaunch.project.ProjectArchive;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes a stored project archive to GitHub as a single commit using the Git Data API (trees → commit → ref), then
 * enables GitHub Pages for public static sites. Text files travel inside the tree requests, many at a time; only files
 * that JSON cannot carry unchanged need a request of their own. Everything that can be refused is checked first, so a
 * project that cannot be published does not leave an empty repository behind.
 */
@Service
public class GitHubPublisher {
    private static final int MAX_FILES = 300;
    private static final long MAX_TOTAL_BYTES = 50L * 1024 * 1024;
    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;
    private static final int MAX_DESCRIPTION_LENGTH = 350;
    private static final int BATCH_FILES = 100;
    private static final int BATCH_BYTES = 2 * 1024 * 1024;
    private static final int CREATION_CHECKS = 6;
    private static final String README = "README.md", WORKFLOWS = ".github/workflows/";

    private final GitHubClient github;
    private final JsonMapper json;
    private final Duration retryDelay;

    public record Options(String repositoryName, String description, boolean isPrivate, String branch, String existingRepository) {}
    public record Result(String repositoryUrl, String fullName, String pagesUrl, String pagesNote) {}

    @Autowired
    public GitHubPublisher(GitHubClient github, JsonMapper json) { this(github, json, Duration.ofSeconds(1)); }

    GitHubPublisher(GitHubClient github, JsonMapper json, Duration retryDelay) {
        this.github = github;
        this.json = json;
        this.retryDelay = retryDelay;
    }

    public Result publish(Project project, String token, Options options, Map<String, String> extraFiles) throws IOException {
        if (token == null || token.isBlank() || token.length() > 500) throw new IllegalArgumentException("Provide a GitHub personal access token.");
        String existing = trimmed(options.existingRepository()), name = trimmed(options.repositoryName()), branch = trimmed(options.branch());
        boolean isNew = existing.isEmpty();
        if (!branch.isEmpty() && !validBranch(branch)) throw new IllegalArgumentException("Invalid branch name.");
        if (isNew && (!name.matches("[A-Za-z0-9._-]{1,100}") || name.matches("\\.{1,2}")))
            throw new IllegalArgumentException("Repository name may use letters, numbers, dots, underscores, and hyphens.");
        if (!isNew && !existing.matches("[A-Za-z0-9_-]+/[A-Za-z0-9._-]{1,100}")) throw new IllegalArgumentException("Enter an existing repository as owner/name.");

        try (ProjectArchive archive = ProjectArchive.open(Path.of(project.getArchivePath()))) {
            Map<String, Source> files = files(project, archive, extraFiles);
            Map<String, Object> repository = isNew ? createRepository(token, name, options) : github.call("GET", "/repos/" + existing, token, null);
            String fullName = string(repository, "full_name");
            try {
                String target = commit(project, files, repository, isNew, branch, token);
                return withPages(project, repository, target, token);
            } catch (UpstreamException exception) {
                if (!isNew) throw exception;
                throw new UpstreamException(exception.status(), sentence(exception) + " The repository " + fullName
                        + " was already created: choose it as the existing repository when you try again.");
            }
        }
    }

    // ---- files -----------------------------------------------------------------------------------------------------

    @FunctionalInterface
    private interface Source { byte[] read() throws IOException; }

    /** Every file to publish by its path in the repository. Contents are read later, one at a time. */
    private static Map<String, Source> files(Project project, ProjectArchive archive, Map<String, String> extraFiles) {
        byte[] readme = project.getReadmeContent().getBytes(StandardCharsets.UTF_8);
        Map<String, Source> files = new TreeMap<>(Map.of(README, () -> readme));
        Set<String> names = new HashSet<>(Set.of(README.toLowerCase(Locale.ROOT)));
        long total = readme.length;
        for (String file : archive.files()) {
            if (file.equalsIgnoreCase(README)) continue;
            if (archive.size(file) > MAX_FILE_BYTES) throw new IllegalArgumentException("Each GitHub file must be 20 MB or smaller. " + file + " is larger.");
            total += archive.size(file);
            files.put(file, () -> executable(file) ? unixLineEndings(archive.read(file)) : archive.read(file));
            names.add(file.toLowerCase(Locale.ROOT));
        }
        // The README is not counted: every project gets one.
        if (files.size() - 1 > MAX_FILES || total > MAX_TOTAL_BYTES)
            throw new IllegalArgumentException("GitHub publishing is limited to 300 files and 50 MB per project.");
        extraFiles.forEach((path, text) -> {
            if (names.add(path.toLowerCase(Locale.ROOT))) files.put(path, () -> text.getBytes(StandardCharsets.UTF_8));
        });
        return files;
    }

    private static boolean executable(String path) {
        String file = path.substring(path.lastIndexOf('/') + 1);
        return file.equals("mvnw") || file.equals("gradlew") || file.endsWith(".sh");
    }

    /** A script saved on Windows does not start on Linux: the shell looks for an interpreter called "sh\r". */
    private static byte[] unixLineEndings(byte[] script) {
        String text = new String(script, StandardCharsets.ISO_8859_1); // keeps every byte as it is
        return text.replace("\r\n", "\n").getBytes(StandardCharsets.ISO_8859_1);
    }

    /** The text of a file that JSON carries without changing a byte, otherwise null. */
    private static String inlineText(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > BATCH_BYTES) return null;
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return text.indexOf('\0') >= 0 || text.startsWith("\uFEFF") ? null : text;
        } catch (CharacterCodingException exception) { return null; }
    }

    // ---- repository ------------------------------------------------------------------------------------------------

    private Map<String, Object> createRepository(String token, String name, Options options) {
        String description = trimmed(options.description()).replaceAll("[\\s\\p{Cntrl}]+", " ");
        return github.call("POST", "/user/repos", token, Map.of("name", name,
                "description", description.substring(0, Math.min(description.length(), MAX_DESCRIPTION_LENGTH)),
                "private", options.isPrivate(), "auto_init", true));
    }

    /** Commits all files and returns the branch they are on. */
    private String commit(Project project, Map<String, Source> files, Map<String, Object> repository, boolean isNew,
                          String requestedBranch, String token) throws IOException {
        String fullName = string(repository, "full_name"), api = "/repos/" + fullName;
        String defaultBranch = repository.get("default_branch") instanceof String value ? value : "main";
        String branch = requestedBranch.isEmpty() ? defaultBranch : requestedBranch;

        String parent = isNew ? firstCommit(api, defaultBranch, token) : head(api, branch, token);
        boolean newBranch = isNew && !branch.equals(defaultBranch);
        if (parent == null) {
            if (!branch.equals(defaultBranch) && head(api, defaultBranch, token) != null)
                throw new IllegalArgumentException("Branch " + branch + " does not exist in " + fullName + ".");
            parent = initialize(project, api, token);
            newBranch = !branch.equals(defaultBranch);
        }

        String message = "Publish " + project.getName() + " with HaroLaunch";
        try {
            String tree = string(object(github.call("GET", api + "/git/commits/" + parent, token, null), "tree"), "sha");
            tree = upload(files, api, tree, token);
            String commit = string(github.call("POST", api + "/git/commits", token,
                    Map.of("message", message, "tree", tree, "parents", List.of(parent))), "sha");
            if (newBranch) github.call("POST", api + "/git/refs", token, Map.of("ref", "refs/heads/" + branch, "sha", commit));
            else github.call("PATCH", api + "/git/refs/heads/" + branch, token, Map.of("sha", commit, "force", false));
        } catch (UpstreamException exception) {
            // GitHub answers "Not Found" when a token may write files but not workflows.
            if ((exception.status() == 403 || exception.status() == 404) && files.keySet().stream().anyMatch(path -> path.startsWith(WORKFLOWS)))
                throw new UpstreamException(exception.status(), sentence(exception) + " The project contains .github/workflows files:"
                        + " give the token the Workflows permission (\"workflow\" scope for classic tokens) and try again.");
            throw exception;
        }
        if (newBranch) github.call("PATCH", api, token, Map.of("default_branch", branch));
        return branch;
    }

    /** The branch's latest commit, or null when the branch does not exist or the repository has no commits. */
    private String head(String api, String branch, String token) {
        try {
            return string(object(github.call("GET", api + "/git/ref/heads/" + branch, token, null), "object"), "sha");
        } catch (UpstreamException exception) {
            if (exception.status() == 404 || exception.status() == 409) return null;
            throw exception;
        }
    }

    /** GitHub answers before it has finished creating a repository, so its first commit can take a moment to appear. */
    private String firstCommit(String api, String branch, String token) {
        for (int check = 1; check <= CREATION_CHECKS; check++) {
            String commit = head(api, branch, token);
            if (commit != null) return commit;
            try { Thread.sleep(retryDelay.multipliedBy(check)); }
            catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new UpstreamException(0, "Publishing was interrupted.");
            }
        }
        throw new UpstreamException(0, "GitHub is still creating the repository.");
    }

    /** The Git Data API refuses repositories without commits; the Contents API can add the first one. */
    private String initialize(Project project, String api, String token) {
        String readme = Base64.getEncoder().encodeToString(project.getReadmeContent().getBytes(StandardCharsets.UTF_8));
        return string(object(github.call("PUT", api + "/contents/" + README, token,
                Map.of("message", "Initial commit", "content", readme)), "commit"), "sha");
    }

    /** Adds the files to a tree in batches, each building on the one before, and returns the final tree. */
    private String upload(Map<String, Source> files, String api, String baseTree, String token) throws IOException {
        String tree = baseTree;
        List<Map<String, Object>> batch = new ArrayList<>();
        long batchBytes = 0;
        for (var file : files.entrySet()) {
            byte[] bytes = file.getValue().read();
            String text = inlineText(bytes);
            int size = text == null ? 0 : bytes.length;
            if (batch.size() == BATCH_FILES || (batchBytes + size > BATCH_BYTES && !batch.isEmpty())) {
                tree = createTree(api, tree, batch, token);
                batch = new ArrayList<>();
                batchBytes = 0;
            }
            batch.add(Map.of("path", file.getKey(), "mode", executable(file.getKey()) ? "100755" : "100644", "type", "blob",
                    text == null ? "sha" : "content", text == null ? createBlob(api, bytes, token) : text));
            batchBytes += size;
        }
        return createTree(api, tree, batch, token);
    }

    private String createTree(String api, String baseTree, List<Map<String, Object>> entries, String token) {
        return string(github.call("POST", api + "/git/trees", token, Map.of("base_tree", baseTree, "tree", entries)), "sha");
    }

    private String createBlob(String api, byte[] bytes, String token) {
        return string(github.call("POST", api + "/git/blobs", token,
                Map.of("content", Base64.getEncoder().encodeToString(bytes), "encoding", "base64")), "sha");
    }

    // ---- GitHub Pages ----------------------------------------------------------------------------------------------

    private Result withPages(Project project, Map<String, Object> repository, String branch, String token) {
        String url = string(repository, "html_url"), fullName = string(repository, "full_name");
        if (!isStaticSite(project)) return new Result(url, fullName, null, null);
        if (!Boolean.FALSE.equals(repository.get("private")))
            return new Result(url, fullName, null, "GitHub Pages was skipped because the repository is private. Make it public to go live automatically.");
        try { return new Result(url, fullName, enablePages(fullName, branch, token), null); }
        catch (UpstreamException exception) {
            return new Result(url, fullName, null, "GitHub Pages could not be enabled (" + exception.getMessage() + ").");
        }
    }

    private String enablePages(String fullName, String branch, String token) {
        String api = "/repos/" + fullName + "/pages";
        Map<String, Object> pages;
        try { pages = github.call("POST", api, token, Map.of("source", Map.of("branch", branch, "path", "/"))); }
        catch (UpstreamException exception) {
            if (exception.status() != 409) throw exception; // 409: Pages is already enabled, perhaps with its own domain
            pages = github.call("GET", api, token, null);
        }
        if (pages.get("html_url") instanceof String url && url.startsWith("https://")) return url;
        String owner = fullName.substring(0, fullName.indexOf('/')).toLowerCase(Locale.ROOT);
        String name = fullName.substring(fullName.indexOf('/') + 1);
        return "https://" + owner + ".github.io/" + (name.equalsIgnoreCase(owner + ".github.io") ? "" : name + "/");
    }

    private boolean isStaticSite(Project project) {
        try { return json.readTree(project.getAnalysisJson()).path("staticSite").asBoolean(false); }
        catch (RuntimeException exception) { return false; }
    }

    // ---- values ----------------------------------------------------------------------------------------------------

    private static String sentence(UpstreamException exception) {
        String message = exception.getMessage();
        return message.endsWith(".") ? message : message + ".";
    }

    private static String trimmed(String value) { return value == null ? "" : value.trim(); }

    /** The rules of "git check-ref-format", limited to characters that need no escaping in an address. */
    private static boolean validBranch(String branch) {
        if (!branch.matches("[A-Za-z0-9._/-]{1,100}") || branch.startsWith("-") || branch.endsWith(".") || branch.contains("..")) return false;
        for (String part : branch.split("/", -1)) if (part.isEmpty() || part.startsWith(".") || part.endsWith(".lock")) return false;
        return true;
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
