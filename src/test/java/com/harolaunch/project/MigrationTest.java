package com.harolaunch.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** An existing database may hold what newer rules forbid, such as two unfinished publishes of one project. */
class MigrationTest {
    private static final String ID = "00000000-0000-0000-0000-00000000000";

    private static void job(Statement sql, int id, String status) throws SQLException {
        sql.execute("INSERT INTO publishing_jobs(id, project_id, owner_id, status, created_at) VALUES ('" + ID + id + "', '" + ID + "1', '" + ID + "1', '" + status + "', now())");
    }

    @Test
    void unfinishedPublishesFromBeforeTheUpdateDoNotStopIt() throws Exception {
        try (EmbeddedPostgres postgres = EmbeddedPostgres.start(); Connection connection = postgres.getPostgresDatabase().getConnection();
             Statement sql = connection.createStatement()) {
            Flyway.configure().dataSource(postgres.getPostgresDatabase()).target("4").load().migrate();
            sql.execute("INSERT INTO users(id, email, display_name, password_hash, created_at, profile_slug) VALUES ('" + ID + "1', 'a@example.com', 'A', 'x', now(), 'a')");
            sql.execute("INSERT INTO projects(id, owner_id, name, original_filename, archive_path, analysis_json, readme_content, created_at) VALUES ('"
                    + ID + "1', '" + ID + "1', 'P', 'p.zip', 'p.zip', '{}', '#', now())");
            job(sql, 1, "RUNNING"); job(sql, 2, "RUNNING"); job(sql, 3, "SUCCEEDED");

            Flyway.configure().dataSource(postgres.getPostgresDatabase()).load().migrate();

            try (ResultSet failed = sql.executeQuery("SELECT count(*) FROM publishing_jobs WHERE status = 'FAILED' AND error_message IS NOT NULL AND completed_at IS NOT NULL")) {
                failed.next();
                assertThat(failed.getInt(1)).isEqualTo(2);
            }
            job(sql, 4, "RUNNING");
            assertThatThrownBy(() -> job(sql, 5, "RUNNING")).isInstanceOf(SQLException.class).hasMessageContaining("uq_publishing_jobs_running");
        }
    }
}
