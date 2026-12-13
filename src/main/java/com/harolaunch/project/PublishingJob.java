package com.harolaunch.project;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "publishing_jobs")
public class PublishingJob {
    @Id private UUID id;
    @Column(name = "project_id", nullable = false) private UUID projectId;
    @Column(name = "owner_id", nullable = false) private UUID ownerId;
    @Column(nullable = false, length = 20) private String status;
    @Column(name = "repository_url", length = 500) private String repositoryUrl;
    @Column(name = "error_message", columnDefinition = "text") private String errorMessage;
    @Column(name = "deployment_url", length = 500) private String deploymentUrl;
    @Column(columnDefinition = "text") private String note;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "completed_at") private Instant completedAt;
    protected PublishingJob() {}
    public PublishingJob(UUID projectId, UUID ownerId) {
        this.id = UUID.randomUUID(); this.projectId = projectId; this.ownerId = ownerId;
        this.status = "RUNNING"; this.createdAt = Instant.now();
    }
    public UUID getId() { return id; }
    public UUID getProjectId() { return projectId; }
    public UUID getOwnerId() { return ownerId; }
    public String getStatus() { return status; }
    public String getRepositoryUrl() { return repositoryUrl; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCompletedAt() { return completedAt; }
    public String getDeploymentUrl() { return deploymentUrl; }
    public String getNote() { return note; }
    public void succeed(String url, String liveUrl, String note) {
        status = "SUCCEEDED"; repositoryUrl = url; deploymentUrl = liveUrl; this.note = note; completedAt = Instant.now();
    }
    public void fail(String message) { status = "FAILED"; errorMessage = message; completedAt = Instant.now(); }
}
