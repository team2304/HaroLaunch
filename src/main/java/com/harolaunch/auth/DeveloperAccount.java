package com.harolaunch.auth;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

@Entity
@Table(name = "users")
public class DeveloperAccount {
    public enum Role { USER, ADMIN }

    @Id
    private UUID id;
    @Column(nullable = false, unique = true, length = 320)
    private String email;
    @Column(name = "display_name", nullable = false, length = 80)
    private String displayName;
    @Column(name = "profile_slug", nullable = false, unique = true, length = 100)
    private String profileSlug;
    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Role role = Role.USER;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DeveloperAccount() {}

    public DeveloperAccount(String email, String displayName, String passwordHash) {
        this.email = email;
        this.displayName = displayName;
        String base = displayName.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        this.profileSlug = (base.isBlank() ? "developer" : base) + "-" + UUID.randomUUID().toString().substring(0, 8);
        this.passwordHash = passwordHash;
    }

    @PrePersist
    void initialize() { id = UUID.randomUUID(); createdAt = Instant.now(); }

    public UUID getId() { return id; }
    public String getEmail() { return email; }
    public String getDisplayName() { return displayName; }
    public String getProfileSlug() { return profileSlug; }
    public String getPasswordHash() { return passwordHash; }
    public Role getRole() { return role; }
    public Instant getCreatedAt() { return createdAt; }
}
