package com.harolaunch.project;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import com.harolaunch.common.api.UpstreamException;
import com.harolaunch.github.GitHubPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/** Runs GitHub publishing off the request thread on a bounded pool; the token lives only for the job's duration. */
@Service
public class GitHubPublishingWorker {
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
            project.setRepositoryUrl(result.repositoryUrl());
            if (result.pagesUrl() != null) project.setDeploymentUrl(result.pagesUrl());
            projects.save(project);
            job.succeed(result.repositoryUrl(), result.pagesUrl(), result.pagesNote());
        } catch (IOException | RuntimeException exception) {
            String detail = exception instanceof IllegalArgumentException || exception instanceof UpstreamException
                    ? exception.getMessage() : "Publishing failed while communicating with GitHub.";
            job.fail(detail == null ? "Publishing failed." : detail.substring(0, Math.min(detail.length(), 1000)));
        }
        jobs.save(job);
    }
}
