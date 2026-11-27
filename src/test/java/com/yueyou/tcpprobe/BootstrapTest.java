package com.yueyou.tcpprobe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yueyou.tcpprobe.config.ProbeProperties;
import jakarta.validation.Validation;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.web.client.TestRestTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:bootstrap;DB_CLOSE_DELAY=-1")
class BootstrapTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired TestRestTemplate http;

    @Test
    void realHttpServerReportsDatabaseReady() {
        var response = http.getForEntity("/health", String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("\"database\":\"up\"");
    }

    @Test
    void secondJvmCannotOpenSameFile(@TempDir Path dir) throws Exception {
        String url = "jdbc:h2:file:" + dir.resolve("exclusive");
        try (var connection = DriverManager.getConnection(url,"sa","")) {
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                    "-cp",System.getProperty("java.class.path"), DatabaseOpenProcess.class.getName(),url)
                    .redirectErrorStream(true).redirectOutput(dir.resolve("child.log").toFile()).start();
            try {
                assertThat(process.waitFor(15, TimeUnit.SECONDS)).isTrue();
                assertThat(process.exitValue()).isEqualTo(7);
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        }
    }

    @Test
    void migrationIsRepeatableAndCreatesRealConstraints() {
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM probe_task", Integer.class)).isZero();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO probe_task(id,status,timeout_ms,total_count,created_at) VALUES(RANDOM_UUID(),'pending',0,1,CURRENT_TIMESTAMP)"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void invalidCrossFieldConfigurationIsRejected() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var invalid = new ProbeProperties("./data/test",100,10,3000,10000,1000,1,10,1000,2,20,15);
            assertThat(factory.getValidator().validate(invalid)).isNotEmpty();
        }
    }

    @Test
    void fileDatabaseSurvivesClose(@TempDir Path dir) throws Exception {
        String url = "jdbc:h2:file:" + dir.resolve("persistent");
        var migration = Flyway.configure().dataSource(url,"sa","").load();
        migration.migrate();
        try (var connection = DriverManager.getConnection(url,"sa",""); var statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO probe_task(id,status,timeout_ms,total_count,created_at) VALUES(RANDOM_UUID(),'pending',3000,1,CURRENT_TIMESTAMP)");
        }
        try (var connection = DriverManager.getConnection(url,"sa",""); var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM probe_task")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getInt(1)).isEqualTo(1);
        }
    }
}
