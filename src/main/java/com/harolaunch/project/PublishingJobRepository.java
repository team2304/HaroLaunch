package com.harolaunch.project;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PublishingJobRepository extends JpaRepository<PublishingJob, UUID> {
    List<PublishingJob> findAllByOwnerIdOrderByCreatedAtDesc(UUID ownerId);
    Optional<PublishingJob> findByIdAndOwnerId(UUID id, UUID ownerId);
    List<PublishingJob> findAllByStatus(String status);
    boolean existsByProjectIdAndStatus(UUID projectId, String status);
}
