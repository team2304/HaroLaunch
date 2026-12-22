package com.harolaunch.project;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ProjectRepository extends JpaRepository<Project, UUID> {
    List<ProjectSummary> findSummariesByOwnerIdOrderByCreatedAtDesc(UUID ownerId);
    List<ProjectSummary> findSummariesByOwnerIdAndPortfolioPublicTrueOrderByCreatedAtDesc(UUID ownerId);
    Optional<Project> findByIdAndOwnerId(UUID id, UUID ownerId);

    /** Touches nothing but the addresses: the owner may have edited the project while it was being published. */
    @Modifying
    @Transactional
    @Query("update Project p set p.repositoryUrl = :repositoryUrl, p.deploymentUrl = coalesce(:deploymentUrl, p.deploymentUrl) where p.id = :id")
    void savePublished(@Param("id") UUID id, @Param("repositoryUrl") String repositoryUrl, @Param("deploymentUrl") String deploymentUrl);
}
