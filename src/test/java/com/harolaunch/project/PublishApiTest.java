package com.harolaunch.project;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import com.harolaunch.support.FakeGitHub;
import com.harolaunch.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class PublishApiTest extends IntegrationTest {
    private final CountDownLatch release = new CountDownLatch(1);
    private final List<JsonNode> started = new ArrayList<>();
    private String token;

    private static String path(JsonNode project) { return "/api/v1/projects/" + project.path("id").asString(); }

    private JsonNode project() {
        if (token == null) token = newToken();
        return uploadProject(token, "index.html", "<h1>Hi</h1>");
    }

    private Reply publish(JsonNode project, String repository) {
        Reply reply = send("POST", path(project) + "/publish/github", token,
                Map.of("githubToken", FakeGitHub.TOKEN, "repositoryName", repository, "isPrivate", false));
        if (reply.status() == 202) synchronized (started) { started.add(reply.json()); }
        return reply;
    }

    private JsonNode finished(JsonNode job) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (true) {
            JsonNode current = get("/api/v1/publishing-jobs/" + job.path("id").asString(), token).json();
            if (!current.path("status").asString().equals("RUNNING")) return current;
            if (System.nanoTime() > deadline) throw new AssertionError("Still running: " + current);
            try { Thread.sleep(20); } catch (InterruptedException exception) { throw new IllegalStateException(exception); }
        }
    }

    /** Publishes wait at the chosen request until the test releases them. */
    private CountDownLatch holdAt(String call) {
        CountDownLatch reached = new CountDownLatch(1);
        GITHUB.onCall = current -> {
            if (!current.startsWith(call)) return;
            reached.countDown();
            try { release.await(20, TimeUnit.SECONDS); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
        };
        return reached;
    }

    @AfterEach
    void letEverythingFinish() {
        release.countDown();
        started.forEach(this::finished);
    }

    @Test
    void publishesAndSavesTheAddresses() {
        JsonNode project = project();
        JsonNode job = finished(publish(project, "site").json());
        assertThat(job.path("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(job.path("repositoryUrl").asString()).isEqualTo("https://github.com/dev/site");
        JsonNode saved = get(path(project), token).json();
        assertThat(saved.path("repositoryUrl").asString()).isEqualTo("https://github.com/dev/site");
        assertThat(saved.path("deploymentUrl").asString()).isEqualTo("https://dev.github.io/site/");
        assertThat(GITHUB.files("dev/site", "main")).containsKeys("index.html", "README.md", ".nojekyll");
    }

    @Test
    void changesMadeWhilePublishingAreKept() throws Exception {
        JsonNode project = project();
        CountDownLatch reached = holdAt("POST /repos/dev/site/git/commits");
        JsonNode job = publish(project, "site").json();
        assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(send("PUT", path(project) + "/readme", token, Map.of("readme", "# Edited meanwhile")).status()).isEqualTo(200);
        assertThat(send("PUT", path(project) + "/portfolio", token, Map.of("publiclyVisible", true)).status()).isEqualTo(200);
        release.countDown();
        assertThat(finished(job).path("status").asString()).isEqualTo("SUCCEEDED");
        JsonNode saved = get(path(project), token).json();
        assertThat(saved.path("readme").asString()).isEqualTo("# Edited meanwhile");
        assertThat(saved.path("portfolioPublic").asBoolean()).isTrue();
        assertThat(saved.path("repositoryUrl").asString()).isEqualTo("https://github.com/dev/site");
    }

    @Test
    void aProjectIsPublishedOnceAtATime() throws Exception {
        JsonNode project = project();
        holdAt("POST /user/repos");
        List<CompletableFuture<Reply>> attempts = IntStream.range(0, 6).mapToObj(i -> CompletableFuture.supplyAsync(() -> publish(project, "site" + i))).toList();
        List<Reply> replies = attempts.stream().map(CompletableFuture::join).toList();
        assertThat(replies).extracting(Reply::status).containsOnlyOnce(202).containsOnly(202, 409);
        assertThat(replies).filteredOn(reply -> reply.status() == 409).extracting(reply -> reply.json().path("detail").asString())
                .containsOnly("This project is already being published. Wait until it has finished.");
        release.countDown();
        finished(started.getFirst());
        assertThat(finished(publish(project, "again").json()).path("status").asString()).isEqualTo("SUCCEEDED");
    }

    @Test
    void aRefusalByGitHubIsShown() {
        JsonNode project = project();
        finished(publish(project, "site").json());
        JsonNode job = finished(publish(project, "site").json());
        assertThat(job.path("status").asString()).isEqualTo("FAILED");
        assertThat(job.path("errorMessage").asString()).contains("Repository creation failed");
    }

    @Test
    void anUnexpectedErrorStillFinishesTheJobWithoutDetails() {
        JsonNode project = project();
        for (Throwable problem : new Throwable[]{new IllegalStateException("secret detail"), new StackOverflowError("secret detail")}) {
            GITHUB.onCall = call -> { if (problem instanceof Error error) throw error; throw (RuntimeException) problem; };
            JsonNode job = finished(publish(project, "site").json());
            assertThat(job.path("status").asString()).isEqualTo("FAILED");
            assertThat(job.path("errorMessage").asString()).isNotBlank().doesNotContain("secret");
        }
    }

    @Test
    void saysWhenTheQueueIsFull() {
        holdAt("POST /user/repos");
        for (int i = 0; i < 22; i++) assertThat(publish(project(), "site" + i).json().path("status").asString()).isEqualTo("RUNNING");
        JsonNode refused = project();
        JsonNode job = publish(refused, "one-too-many").json();
        assertThat(job.path("status").asString()).isEqualTo("FAILED");
        assertThat(job.path("errorMessage").asString()).contains("queue is full");
    }

    @Test
    void changesToDifferentFieldsAtTheSameTimeAreBothKept() {
        JsonNode project = project();
        for (int i = 0; i < 40; i++) {
            String readme = "# Version " + i;
            boolean visible = i % 2 == 0;
            var first = CompletableFuture.supplyAsync(() -> send("PUT", path(project) + "/readme", token, Map.of("readme", readme)));
            var second = CompletableFuture.supplyAsync(() -> send("PUT", path(project) + "/portfolio", token, Map.of("publiclyVisible", visible)));
            assertThat(first.join().status()).isEqualTo(200);
            assertThat(second.join().status()).isEqualTo(200);
            JsonNode saved = get(path(project), token).json();
            assertThat(saved.path("readme").asString()).isEqualTo(readme);
            assertThat(saved.path("portfolioPublic").asBoolean()).isEqualTo(visible);
        }
    }
}
