package com.harolaunch.project;

import java.time.Instant;
import java.util.UUID;

/** The columns shown in lists. Queries returning this type do not load READMEs. */
public interface ProjectSummary {
    UUID getId();
    String getName();
    String getDescription();
    String getOriginalFilename();
    String getAnalysisJson();
    String getRepositoryUrl();
    String getDeploymentUrl();
    boolean isPortfolioPublic();
    Instant getCreatedAt();
}
