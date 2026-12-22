package com.harolaunch.project;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;
import com.harolaunch.support.IntegrationTest;
import com.harolaunch.support.Zips;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ProjectApiTest extends IntegrationTest {

    private static long storedArchives() throws Exception {
        try (var files = Files.list(STORAGE)) { return files.count(); }
    }

    private static String path(JsonNode project) { return "/api/v1/projects/" + project.path("id").asString(); }

    @Test
    void uploadedProjectCanBeReadBack() {
        String token = newToken();
        JsonNode created = uploadProject(token, "site/index.html", "<h1>Hi</h1>", "site/app.css", "h1{}");
        JsonNode project = get(path(created), token).json();
        assertThat(project).isEqualTo(created);
        assertThat(project.path("name").asString()).isEqualTo("My project");
        assertThat(project.path("originalFilename").asString()).isEqualTo("project.zip");
        assertThat(project.path("analysis").path("framework").asString()).isEqualTo("Static website");
        assertThat(project.path("readme").asString()).startsWith("# My project");
    }

    @Test
    void listIsNewestFirstAndLeavesOutTheReadmes() {
        String token = newToken();
        JsonNode first = uploadProject(token, "index.html", "1");
        JsonNode second = uploadProject(token, "index.html", "2");
        JsonNode list = get("/api/v1/projects", token).json();
        assertThat(list).hasSize(2);
        assertThat(list.get(0).path("id")).isEqualTo(second.path("id"));
        assertThat(list.get(1).path("id")).isEqualTo(first.path("id"));
        assertThat(list.get(0).has("readme")).isFalse();
        assertThat(list.get(0).path("analysis")).isEqualTo(second.path("analysis"));
        assertThat(list.get(0).has("repositoryUrl")).isTrue();
    }

    @Test
    void projectsOfOtherPeopleDoNotExist() {
        JsonNode theirs = uploadProject(newToken(), "index.html", "x");
        String token = newToken();
        assertThat(get("/api/v1/projects", token).json()).isEmpty();
        assertThat(get(path(theirs), token).status()).isEqualTo(404);
        assertThat(get(path(theirs) + "/archive", token).status()).isEqualTo(404);
        assertThat(get(path(theirs) + "/deployment-guide", token).status()).isEqualTo(404);
        assertThat(delete(path(theirs), token).status()).isEqualTo(404);
        assertThat(send("PUT", path(theirs) + "/readme", token, Map.of("readme", "mine now")).status()).isEqualTo(404);
        assertThat(send("POST", path(theirs) + "/publish/github", token, Map.of("githubToken", "t", "repositoryName", "r", "isPrivate", true)).status()).isEqualTo(404);
    }

    @Test
    void downloadReturnsTheUploadedFileUnderItsOwnName() {
        String token = newToken();
        byte[] zip = Zips.of("index.html", "x");
        JsonNode project = upload(token, "résumé 项目.zip", zip, Map.of()).json();
        assertThat(project.path("name").asString()).isEqualTo("résumé 项目");
        Reply download = get(path(project) + "/archive", token);
        assertThat(download.status()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(zip);
        assertThat(download.header("Content-Disposition")).startsWith("attachment")
                .contains("filename*=UTF-8''r%C3%A9sum%C3%A9%20%E9%A1%B9%E7%9B%AE.zip");
    }

    @Test
    void namesTakenFromTheFileNameAreCleanedAndShortened() {
        String token = newToken();
        JsonNode fromPath = upload(token, "C:/Users/me/task_tracker-api.zip", Zips.of("index.html", "x"), Map.of()).json();
        assertThat(fromPath.path("originalFilename").asString()).isEqualTo("task_tracker-api.zip");
        assertThat(fromPath.path("name").asString()).isEqualTo("task tracker api");

        JsonNode longName = upload(token, "x".repeat(300) + ".zip", Zips.of("index.html", "x"), Map.of()).json();
        assertThat(longName.path("name").asString()).hasSize(120);
        assertThat(longName.path("originalFilename").asString()).hasSize(255).endsWith(".zip");
    }

    @Test
    void refusesNamesAndDescriptionsThatAreTooLong() {
        String token = newToken();
        byte[] zip = Zips.of("index.html", "x");
        Reply name = upload(token, "a.zip", zip, Map.of("name", "n".repeat(121)));
        assertThat(name.status()).isEqualTo(400);
        assertThat(name.json().path("detail").asString()).contains("120 characters");
        Reply description = upload(token, "a.zip", zip, Map.of("description", "d".repeat(1001)));
        assertThat(description.status()).isEqualTo(400);
        assertThat(description.json().path("detail").asString()).contains("1000 characters");
    }

    @Test
    void refusedUploadLeavesNothingInStorage() throws Exception {
        String token = newToken();
        long before = storedArchives();
        Reply reply = upload(token, "broken.zip", new Zips.Raw().unreadable("index.html").build(), Map.of());
        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.json().path("detail").asString()).contains("index.html cannot be read");
        assertThat(get("/api/v1/projects", token).json()).isEmpty();
        assertThat(storedArchives()).isEqualTo(before);
    }

    @Test
    void ownReadmeIsKeptUntilItIsRegenerated() {
        String token = newToken();
        JsonNode project = uploadProject(token, "app/readme.md", "# Hand written\n", "app/index.html", "x");
        assertThat(project.path("readme").asString()).isEqualTo("# Hand written\n");
        Reply regenerated = send("POST", path(project) + "/readme/regenerate", token, "");
        assertThat(regenerated.json().path("readme").asString()).startsWith("# My project").contains("Static website");
    }

    @Test
    void readmeCanBeEdited() {
        String token = newToken();
        JsonNode project = uploadProject(token, "index.html", "x");
        assertThat(send("PUT", path(project) + "/readme", token, Map.of("readme", "# Edited")).status()).isEqualTo(200);
        assertThat(get(path(project), token).json().path("readme").asString()).isEqualTo("# Edited");
        Reply blank = send("PUT", path(project) + "/readme", token, Map.of("readme", " "));
        assertThat(blank.status()).isEqualTo(400);
        assertThat(blank.json().path("detail").asString()).contains("README");
        assertThat(send("PUT", path(project) + "/readme", token, Map.of("readme", "x".repeat(50_001))).status()).isEqualTo(400);
    }

    @Test
    void deploymentUrlMustBeAnHttpsAddress() {
        String token = newToken();
        JsonNode project = uploadProject(token, "index.html", "x");
        for (String bad : new String[]{"http://example.com", "https://", "https:///path", "https://exa mple.com", "javascript:alert(1)", "example.com"})
            assertThat(send("PUT", path(project) + "/deployment", token, Map.of("deploymentUrl", bad)).status()).as(bad).isEqualTo(400);
        Reply saved = send("PUT", path(project) + "/deployment", token, Map.of("deploymentUrl", "https://example.com/app?x=1#top"));
        assertThat(saved.json().path("deploymentUrl").asString()).isEqualTo("https://example.com/app?x=1#top");
    }

    @Test
    void deletingAProjectRemovesItsArchive() throws Exception {
        String token = newToken();
        JsonNode project = uploadProject(token, "index.html", "x");
        long before = storedArchives();
        assertThat(delete(path(project), token).status()).isEqualTo(204);
        assertThat(get(path(project), token).status()).isEqualTo(404);
        assertThat(storedArchives()).isEqualTo(before - 1);
    }

    @Test
    void portfolioShowsOnlyListedProjects() {
        JsonNode account = signUp();
        String token = account.path("accessToken").asString();
        String portfolio = "/api/v1/portfolio/" + account.path("user").path("profileSlug").asString();
        JsonNode listed = uploadProject(token, "index.html", "x");
        uploadProject(token, "index.html", "hidden");
        assertThat(get(portfolio, null).json().path("projects")).isEmpty();

        send("PUT", path(listed) + "/portfolio", token, Map.of("publiclyVisible", true));
        JsonNode page = get(portfolio, null).json();
        assertThat(page.path("displayName").asString()).isEqualTo("Test Developer");
        assertThat(page.path("projects")).hasSize(1);
        assertThat(page.path("projects").get(0).path("name").asString()).isEqualTo("My project");
        assertThat(page.path("projects").get(0).path("framework").asString()).isEqualTo("Static website");
        assertThat(get("/api/v1/portfolio/nobody-" + UUID.randomUUID(), null).status()).isEqualTo(404);
    }

    @Test
    void unicodeSurvivesTheRoundTrip() {
        String token = newToken();
        JsonNode project = uploadProject(token, "README.md", "# नमस्ते 🚀", "main.py", "print('hi')");
        assertThat(get(path(project), token).json().path("readme").asString()).isEqualTo("# नमस्ते 🚀");
        assertThat(new String(get(path(project), token).body(), StandardCharsets.UTF_8)).contains("🚀");
    }
}
