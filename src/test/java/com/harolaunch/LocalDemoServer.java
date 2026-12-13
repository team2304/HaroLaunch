package com.harolaunch;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.SpringApplication;

/**
 * Runs HaroLaunch against an embedded PostgreSQL — no Docker or local database needed.
 * Used for local demos and screenshots: run from the IDE, or see README "Run without Docker".
 */
public final class LocalDemoServer {
    public static void main(String[] args) throws Exception {
        EmbeddedPostgres postgres = EmbeddedPostgres.builder().setPort(54329).start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { try { postgres.close(); } catch (Exception ignored) { } }));
        System.setProperty("DATABASE_URL", "jdbc:postgresql://localhost:54329/postgres");
        System.setProperty("DATABASE_USERNAME", "postgres");
        System.setProperty("DATABASE_PASSWORD", "postgres");
        if (System.getenv("JWT_SECRET") == null && System.getProperty("JWT_SECRET") == null)
            System.setProperty("JWT_SECRET", java.util.Base64.getEncoder().encodeToString(java.security.SecureRandom.getSeed(48)));
        SpringApplication.run(HaroLaunchApplication.class, args);
    }
}
