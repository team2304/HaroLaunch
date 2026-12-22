package com.harolaunch.project;

import java.util.Map;
import java.util.UUID;
import com.harolaunch.common.api.UpstreamException;
import com.harolaunch.github.GitHubPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/** Runs GitHub publishing off the request thread on a bounded pool; the token lives only for the job's duration. */
@Service
public class GitHubPublishingWorker {
    private static final System.Logger LOGGER = System.getLogger(GitHubPublishingWorker.class.getName());
    private final ProjectRepository projects;
    private final PublishingJobRepository jobs;
    private final GitHubPublisher github;

    public GitHubPublishingWorker(ProjectRepository projects, PublishingJobRepository jobs, GitHubPublisher github) {
        this.projects = projects; this.jobs = jobs; this.github = github;
    }

    @Async("publishingExecutor")
    public void publish(UUID ownerId, UUID projectId, UUID jobId, String token, GitHubPublisher.Options options,
                        Map<String, String> deployFiles) {
        PublishingJob job = jobs.findByIdAndOwnerId(jobId, ownerId).orElse(null);
        if (job == null) return;
        try {
            Project project = projects.findByIdAndOwnerId(projectId, ownerId)
                    .orElseThrow(() -> new IllegalArgumentException("Project was not found."));
            GitHubPublisher.Result result = github.publish(project, token, options, deployFiles);
            projects.savePublished(projectId, result.repositoryUrl(), result.pagesUrl());
            job.succeed(result.repositoryUrl(), result.pagesUrl(), result.pagesNote());
        } catch (IllegalArgumentException | UpstreamException exception) {
            LOGGER.log(System.Logger.Level.INFO, "Publishing project {0} was refused: {1}", projectId, exception.getMessage());
            String detail = exception.getMessage() == null ? "Publishing failed." : exception.getMessage();
            job.fail(detail.substring(0, Math.min(detail.length(), 1000)));
        } catch (Throwable problem) { // a job that never finishes would block the project until the next restart
            LOGGER.log(System.Logger.Level.ERROR, "Publishing project " + projectId + " failed", problem);
            job.fail("Publishing failed because of an unexpected problem. Please try again.");
        }
        jobs.save(job);
    }
}
