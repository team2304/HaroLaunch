package com.harolaunch.project;

import java.io.IOException;
import java.util.UUID;
import com.harolaunch.github.GitHubPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
public class GitHubPublishingWorker {
    private final ProjectRepository projects;
    private final PublishingJobRepository jobs;
    private final GitHubPublisher github;

    public GitHubPublishingWorker(ProjectRepository projects, PublishingJobRepository jobs, GitHubPublisher github) {
        this.projects = projects; this.jobs = jobs; this.github = github;
    }

    @Async("publishingExecutor")
    public void publish(UUID ownerId, UUID projectId, UUID jobId, String token, GitHubPublisher.Options options) {
        PublishingJob job = jobs.findByIdAndOwnerId(jobId, ownerId).orElse(null);
        if (job == null) return;
        try {
            Project project = projects.findByIdAndOwnerId(projectId, ownerId)
                    .orElseThrow(() -> new IllegalArgumentException("Project was not found."));
            GitHubPublisher.Result result = github.publish(project, token, options);
            project.setRepositoryUrl(result.repositoryUrl());
            projects.save(project);
            job.succeed(result.repositoryUrl());
        } catch (IOException | InterruptedException | RuntimeException exception) {
            String detail = exception instanceof IllegalArgumentException || exception instanceof IllegalStateException
                    ? exception.getMessage() : "Publishing failed while communicating with GitHub.";
            job.fail(detail == null ? "Publishing failed." : detail.substring(0, Math.min(detail.length(), 1000)));
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
        }
        jobs.save(job);
    }
}
