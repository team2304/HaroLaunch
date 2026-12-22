package com.harolaunch.support;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.harolaunch.common.api.UpstreamException;
import com.harolaunch.github.GitHubClient;

/**
 * An in-memory GitHub that follows the documented rules of the endpoints HaroLaunch uses, including the awkward ones:
 * the Git Data API answers 409 while a repository has no commits, refs only move forward, and workflow files need an
 * extra permission. Tests can assert on what ends up in the repository instead of on which calls were made.
 */
public final class FakeGitHub implements GitHubClient {
    public static final String TOKEN = "github_pat_valid";
    /** A valid token that lacks the "Workflows" permission. */
    public static final String TOKEN_WITHOUT_WORKFLOWS = "github_pat_no_workflows";

    private static final Pattern REPOSITORY = Pattern.compile("/repos/([^/]+/[^/]+)(/.*)?");

    public record File(String mode, byte[] bytes) {
        public String text() { return new String(bytes, StandardCharsets.UTF_8); }
    }
    private record Commit(String message, String tree, List<String> parents) {}

    public static final class Repository {
        public final String fullName;
        public String description = "";
        public String defaultBranch = "main";
        public String pagesBranch;
        public String pagesUrl;
        private final boolean isPrivate;
        private final Map<String, String> branches = new ConcurrentHashMap<>();
        private int unavailableLookups;

        private Repository(String fullName, boolean isPrivate) { this.fullName = fullName; this.isPrivate = isPrivate; }
        public boolean isPrivate() { return isPrivate; }
        public java.util.Set<String> branches() { return branches.keySet(); }
        private String name() { return fullName.substring(fullName.indexOf('/') + 1); }
    }

    /** Every request as "METHOD /path", in order. */
    public final List<String> calls = new CopyOnWriteArrayList<>();
    /** Runs before each request is answered; lets a test hold a publish at a chosen point. */
    public volatile Consumer<String> onCall = call -> {};
    /** When set, POST /pages fails with this status. */
    public volatile int pagesFailure;
    /** Default branch given to repositories created through the API. */
    public volatile String newRepositoryBranch = "main";
    /** How many ref lookups on a new repository answer 409 because "GitHub is in the process of creating" it. */
    public volatile int slowCreationLookups;

    private final Map<String, Repository> repositories = new ConcurrentHashMap<>();
    private final Map<String, byte[]> blobs = new ConcurrentHashMap<>();
    private final Map<String, Map<String, File>> trees = new ConcurrentHashMap<>();
    private final Map<String, Commit> commits = new ConcurrentHashMap<>();
    private final AtomicInteger ids = new AtomicInteger();

    public void reset() {
        repositories.clear(); blobs.clear(); trees.clear(); commits.clear(); calls.clear();
        onCall = call -> {}; pagesFailure = 0; newRepositoryBranch = "main"; slowCreationLookups = 0;
    }

    // ---- set-up and inspection -------------------------------------------------------------------------------------

    public Repository emptyRepository(String fullName, boolean isPrivate) {
        Repository repository = new Repository(fullName, isPrivate);
        repositories.put(fullName, repository);
        return repository;
    }

    public Repository repositoryWith(String fullName, boolean isPrivate, Map<String, String> files) {
        Repository repository = emptyRepository(fullName, isPrivate);
        commitFiles(repository, repository.defaultBranch, "Earlier work", files);
        return repository;
    }

    public java.util.Set<String> repositories() { return repositories.keySet(); }

    public Repository repository(String fullName) { return repositories.get(fullName); }

    public Map<String, File> files(String fullName, String branch) {
        return new TreeMap<>(trees.get(commits.get(repositories.get(fullName).branches.get(branch)).tree()));
    }

    /** Commit messages on a branch, newest first. */
    public List<String> history(String fullName, String branch) {
        List<String> messages = new java.util.ArrayList<>();
        for (String sha = repositories.get(fullName).branches.get(branch); sha != null; ) {
            Commit commit = commits.get(sha);
            messages.add(commit.message());
            sha = commit.parents().isEmpty() ? null : commit.parents().getFirst();
        }
        return messages;
    }

    // ---- the API ---------------------------------------------------------------------------------------------------

    @Override
    public Map<String, Object> call(String method, String path, String token, Object body) {
        String call = method + " " + path;
        calls.add(call);
        onCall.accept(call);
        if (!TOKEN.equals(token) && !TOKEN_WITHOUT_WORKFLOWS.equals(token)) throw error(401, "Bad credentials");
        @SuppressWarnings("unchecked") Map<String, Object> request = body == null ? Map.of() : (Map<String, Object>) body;

        if (call.equals("POST /user/repos")) return createRepository(request);
        Matcher matcher = REPOSITORY.matcher(path);
        if (!matcher.matches()) throw error(404, "Not Found");
        Repository repository = repositories.get(matcher.group(1));
        if (repository == null) throw error(404, "Not Found");
        String action = matcher.group(2) == null ? "" : matcher.group(2);

        if (action.startsWith("/git/")) requireCommits(repository, action);
        return switch (method + " " + action.replaceFirst("^(/git/refs?/heads|/git/commits|/contents)/.+", "$1/*")) {
            case "GET " -> describe(repository);
            case "PATCH " -> changeDefaultBranch(repository, request);
            case "GET /git/ref/heads/*" -> Map.of("object", Map.of("sha", head(repository, action.substring("/git/ref/heads/".length()), 404, "Not Found")));
            case "GET /git/commits/*" -> Map.of("tree", Map.of("sha", commits.get(action.substring("/git/commits/".length())).tree()));
            case "POST /git/blobs" -> createBlob(request);
            case "POST /git/trees" -> createTree(request, token);
            case "POST /git/commits" -> createCommit(request);
            case "POST /git/refs" -> createRef(repository, request);
            case "PATCH /git/refs/heads/*" -> moveRef(repository, action.substring("/git/refs/heads/".length()), request);
            case "PUT /contents/*" -> putContents(repository, action.substring("/contents/".length()), request);
            case "POST /pages" -> enablePages(repository, request);
            case "GET /pages" -> {
                if (repository.pagesUrl == null) throw error(404, "Not Found");
                yield Map.of("html_url", repository.pagesUrl);
            }
            default -> throw error(404, "Not Found");
        };
    }

    private Map<String, Object> createRepository(Map<String, Object> request) {
        String fullName = "dev/" + request.get("name");
        if (repositories.containsKey(fullName)) throw error(422, "Repository creation failed.");
        if (String.valueOf(request.get("description")).length() > 350) throw error(422, "Validation Failed");
        Repository repository = emptyRepository(fullName, Boolean.TRUE.equals(request.get("private")));
        repository.defaultBranch = newRepositoryBranch;
        repository.description = String.valueOf(request.getOrDefault("description", ""));
        repository.unavailableLookups = slowCreationLookups;
        if (Boolean.TRUE.equals(request.get("auto_init")))
            commitFiles(repository, repository.defaultBranch, "Initial commit", Map.of("README.md", "# " + request.get("name")));
        return describe(repository);
    }

    private Map<String, Object> describe(Repository repository) {
        return Map.of("full_name", repository.fullName, "html_url", "https://github.com/" + repository.fullName,
                "default_branch", repository.defaultBranch, "private", repository.isPrivate);
    }

    private Map<String, Object> changeDefaultBranch(Repository repository, Map<String, Object> request) {
        String branch = (String) request.get("default_branch");
        if (!repository.branches.containsKey(branch)) throw error(422, "Validation Failed");
        repository.defaultBranch = branch;
        return describe(repository);
    }

    /** "The REST API will return a 409 Conflict if the Git repository is empty or unavailable." */
    private void requireCommits(Repository repository, String action) {
        if (repository.branches.isEmpty()) throw error(409, "Git Repository is empty.");
        if (action.startsWith("/git/ref/") && repository.unavailableLookups > 0) {
            repository.unavailableLookups--;
            throw error(409, "Git Repository is empty.");
        }
    }

    private Map<String, Object> createBlob(Map<String, Object> request) {
        String sha = id();
        byte[] text = ((String) request.get("content")).getBytes(StandardCharsets.UTF_8);
        blobs.put(sha, "base64".equals(request.get("encoding")) ? Base64.getDecoder().decode(text) : text);
        return Map.of("sha", sha);
    }

    private Map<String, Object> createTree(Map<String, Object> request, String token) {
        Map<String, File> files = new HashMap<>();
        if (request.get("base_tree") != null) files.putAll(trees.get((String) request.get("base_tree")));
        for (Object item : (List<?>) request.get("tree")) {
            Map<?, ?> entry = (Map<?, ?>) item;
            String path = (String) entry.get("path");
            if (path.isEmpty() || path.startsWith("/") || path.endsWith("/") || path.contains("//")) throw error(422, "tree.path contains a malformed path component");
            if (path.startsWith(".github/workflows/") && TOKEN_WITHOUT_WORKFLOWS.equals(token)) throw error(404, "Not Found");
            if (entry.containsKey("sha") == entry.containsKey("content")) throw error(422, "Must supply either tree.sha or tree.content");
            byte[] bytes = entry.containsKey("content") ? ((String) entry.get("content")).getBytes(StandardCharsets.UTF_8) : blobs.get((String) entry.get("sha"));
            if (bytes == null) throw error(422, "tree.sha " + entry.get("sha") + " is not a valid blob");
            files.put(path, new File((String) entry.get("mode"), bytes));
        }
        String sha = id();
        trees.put(sha, files);
        return Map.of("sha", sha);
    }

    private Map<String, Object> createCommit(Map<String, Object> request) {
        @SuppressWarnings("unchecked") List<String> parents = (List<String>) request.getOrDefault("parents", List.of());
        return Map.of("sha", commit((String) request.get("message"), (String) request.get("tree"), parents));
    }

    private Map<String, Object> createRef(Repository repository, Map<String, Object> request) {
        String branch = ((String) request.get("ref")).substring("refs/heads/".length());
        if (repository.branches.putIfAbsent(branch, (String) request.get("sha")) != null) throw error(422, "Reference already exists");
        return Map.of("ref", "refs/heads/" + branch);
    }

    private Map<String, Object> moveRef(Repository repository, String branch, Map<String, Object> request) {
        String current = head(repository, branch, 422, "Reference does not exist");
        String next = (String) request.get("sha");
        if (!Boolean.TRUE.equals(request.get("force")) && !commits.get(next).parents().contains(current)) throw error(422, "Update is not a fast forward");
        repository.branches.put(branch, next);
        return Map.of("ref", "refs/heads/" + branch);
    }

    /** Works on an empty repository, where it creates the default branch. */
    private Map<String, Object> putContents(Repository repository, String path, Map<String, Object> request) {
        String branch = (String) request.getOrDefault("branch", repository.defaultBranch);
        if (!repository.branches.isEmpty()) head(repository, branch, 404, "Branch " + branch + " not found");
        String text = new String(Base64.getDecoder().decode((String) request.get("content")), StandardCharsets.UTF_8);
        return Map.of("commit", Map.of("sha", commitFiles(repository, branch, (String) request.get("message"), Map.of(path, text))));
    }

    private Map<String, Object> enablePages(Repository repository, Map<String, Object> request) {
        if (pagesFailure != 0) throw error(pagesFailure, "Resource not accessible by personal access token");
        if (repository.isPrivate) throw error(422, "Your current plan does not support GitHub Pages for this repository.");
        if (repository.pagesUrl != null) throw error(409, "GitHub Pages is already enabled.");
        repository.pagesBranch = (String) ((Map<?, ?>) request.get("source")).get("branch");
        head(repository, repository.pagesBranch, 422, "The " + repository.pagesBranch + " branch must exist before GitHub Pages can be built.");
        repository.pagesUrl = "https://" + repository.fullName.substring(0, repository.fullName.indexOf('/')).toLowerCase(Locale.ROOT)
                + ".github.io/" + repository.name() + "/";
        return Map.of("html_url", repository.pagesUrl);
    }

    private String head(Repository repository, String branch, int status, String message) {
        String sha = repository.branches.get(branch);
        if (sha == null) throw error(status, message);
        return sha;
    }

    private String commitFiles(Repository repository, String branch, String message, Map<String, String> added) {
        String parent = repository.branches.get(branch);
        Map<String, File> files = new HashMap<>(parent == null ? Map.of() : trees.get(commits.get(parent).tree()));
        added.forEach((path, text) -> files.put(path, new File("100644", text.getBytes(StandardCharsets.UTF_8))));
        String tree = id();
        trees.put(tree, files);
        String sha = commit(message, tree, parent == null ? List.of() : List.of(parent));
        repository.branches.put(branch, sha);
        return sha;
    }

    private String commit(String message, String tree, List<String> parents) {
        String sha = id();
        commits.put(sha, new Commit(message, tree, parents));
        return sha;
    }

    private String id() { return "%040x".formatted(ids.incrementAndGet()); }

    private static UpstreamException error(int status, String message) {
        return new UpstreamException(status, "GitHub returned " + status + ": " + message);
    }
}
