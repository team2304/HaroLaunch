package com.harolaunch.auth;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeveloperAccountRepository extends JpaRepository<DeveloperAccount, UUID> {
    Optional<DeveloperAccount> findByEmail(String email);
    boolean existsByEmail(String email);
    Optional<DeveloperAccount> findByProfileSlug(String profileSlug);
}
