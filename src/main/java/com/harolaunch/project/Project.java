package com.harolaunch.project;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;

/** Updates write only the changed columns, so changes made at the same time to different fields are all kept. */
@Entity
@DynamicUpdate
@Table(name = "projects")
public class Project implements ProjectSummary {
    @Id private UUID id;
    @Column(name = "owner_id", nullable = false) private UUID ownerId;
    @Column(nullable = false, length = 120) private String name;
    @Column(length = 1000) private String description;
    @Column(name = "original_filename", nullable = false, length = 255) private String originalFilename;
    @Column(name = "archive_path", nullable = false, length = 1000) private String archivePath;
    @Column(name = "analysis_json", nullable = false, columnDefinition = "text") private String analysisJson;
    @Column(name = "readme_content", nullable = false, columnDefinition = "text") private String readmeContent;
    @Column(name = "repository_url", length = 500) private String repositoryUrl;
    @Column(name = "deployment_url", length = 500) private String deploymentUrl;
    @Column(name = "portfolio_public", nullable = false) private boolean portfolioPublic;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;

    protected Project() {}
    public Project(UUID ownerId, String name, String description, String originalFilename,
                   String archivePath, String analysisJson, String readmeContent) {
        this.ownerId = ownerId; this.name = name; this.description = description;
        this.originalFilename = originalFilename; this.archivePath = archivePath;
        this.analysisJson = analysisJson; this.readmeContent = readmeContent;
    }
    /** The database keeps microseconds; rounding here means the first response already shows the stored value. */
    @PrePersist void initialize() { id = UUID.randomUUID(); createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS); }
    public UUID getId() { return id; }
    public UUID getOwnerId() { return ownerId; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getOriginalFilename() { return originalFilename; }
    public String getArchivePath() { return archivePath; }
    public String getAnalysisJson() { return analysisJson; }
    public String getReadmeContent() { return readmeContent; }
    public String getRepositoryUrl() { return repositoryUrl; }
    public String getDeploymentUrl() { return deploymentUrl; }
    public boolean isPortfolioPublic() { return portfolioPublic; }
    public Instant getCreatedAt() { return createdAt; }
    public void setReadmeContent(String value) { readmeContent = value; }
    public void setDeploymentUrl(String value) { deploymentUrl = value; }
    public void setPortfolioPublic(boolean value) { portfolioPublic = value; }
}
