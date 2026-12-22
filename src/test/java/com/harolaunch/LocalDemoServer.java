package com.harolaunch;

import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.SpringApplication;

/**
 * Runs HaroLaunch with an embedded PostgreSQL, so neither Docker nor a database has to be installed. Accounts and
 * projects are kept in ~/.harolaunch/postgres (or HAROLAUNCH_DEMO_DATA) between starts. Started by run-local.ps1 -Demo.
 */
public final class LocalDemoServer {
    /**
     * Held while the server runs. The system releases it however the server ends, so it tells a running server from one
     * that was killed. A field, because a lock that nothing refers to is released by the garbage collector.
     */
    private static FileLock lock;

    public static void main(String[] args) throws Exception {
        String chosen = System.getenv("HAROLAUNCH_DEMO_DATA");
        Path data = chosen == null || chosen.isBlank() ? Path.of(System.getProperty("user.home"), ".harolaunch", "postgres") : Path.of(chosen);
        Files.createDirectories(data);
        lock = FileChannel.open(data.resolveSibling(data.getFileName() + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE).tryLock();
        if (lock == null) throw new IllegalStateException("HaroLaunch is already running with the data in " + data);
        stopLeftoverDatabase(data);
        EmbeddedPostgres postgres = EmbeddedPostgres.builder().setDataDirectory(data).setCleanDataDirectory(false).start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { try { postgres.close(); } catch (Exception ignored) { } }));
        System.setProperty("DATABASE_URL", postgres.getJdbcUrl("postgres", "postgres"));
        System.setProperty("DATABASE_USERNAME", "postgres");
        System.setProperty("DATABASE_PASSWORD", "postgres");
        if (System.getenv("JWT_SECRET") == null && System.getProperty("JWT_SECRET") == null) {
            byte[] secret = new byte[48];
            new SecureRandom().nextBytes(secret);
            System.setProperty("JWT_SECRET", Base64.getEncoder().encodeToString(secret));
        }
        SpringApplication.run(HaroLaunchApplication.class, args);
    }

    /** A killed server leaves its database running, and that would keep the next one from starting. */
    private static void stopLeftoverDatabase(Path data) throws Exception {
        Path running = data.resolve("postmaster.pid");
        if (!Files.exists(running)) return;
        long pid = Long.parseLong(Files.readAllLines(running).getFirst().trim());
        ProcessHandle database = ProcessHandle.of(pid).filter(process -> process.info().command().orElse("").contains("postgres")).orElse(null);
        if (database == null) return;
        List<ProcessHandle> helpers = database.descendants().toList();
        database.destroy();
        database.onExit().get(10, TimeUnit.SECONDS);
        for (ProcessHandle helper : helpers) helper.onExit().get(10, TimeUnit.SECONDS);
    }
}
