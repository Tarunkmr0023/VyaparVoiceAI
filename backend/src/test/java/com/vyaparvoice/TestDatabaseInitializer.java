package com.vyaparvoice;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StringUtils;

/**
 * Ensures all Spring Boot integration tests run against an isolated PostgreSQL test database
 * (default: vyaparvoice_test) so test cleanup and resets can NEVER modify or erase business data
 * in the development database (vyaparvoice).
 */
public class TestDatabaseInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static volatile String initializedJdbcUrl;

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        ConfigurableEnvironment env = context.getEnvironment();
        String host = resolveSetting(env, "POSTGRES_HOST", "localhost");
        String port = resolveSetting(env, "POSTGRES_PORT", "5432");
        String user = resolveSetting(env, "DB_USERNAME", resolveSetting(env, "POSTGRES_USER", "vyaparvoice"));
        String password = resolveSetting(env, "DB_PASSWORD", resolveSetting(env, "POSTGRES_PASSWORD", ""));
        String testDb = resolveSetting(env, "POSTGRES_TEST_DB", "vyaparvoice_test");

        String jdbcUrl = ensureIsolatedTestDatabase(host, port, user, password, testDb);

        Map<String, Object> overrides = new LinkedHashMap<>();
        overrides.put("spring.datasource.url", jdbcUrl);
        overrides.put("spring.datasource.username", user);
        overrides.put("spring.datasource.password", password);
        env.getPropertySources().addFirst(new MapPropertySource("vyaparvoiceTestDatasourceOverrides", overrides));
    }

    public static synchronized String ensureIsolatedTestDatabase(
        String host,
        String port,
        String user,
        String password,
        String testDb
    ) {
        if (!testDb.matches("^[a-zA-Z0-9_]+_test$")) {
            throw new IllegalStateException(
                "Refusing to run integration tests against non-isolated database name: '" + testDb
                    + "'. Test database name must end with '_test'."
            );
        }
        String targetUrl = "jdbc:postgresql://" + host + ":" + port + "/" + testDb;
        if (targetUrl.equals(initializedJdbcUrl)) {
            return targetUrl;
        }

        String adminUrl = "jdbc:postgresql://" + host + ":" + port + "/postgres";
        try (Connection conn = openAdminConnection(adminUrl, host, port, user, password)) {
            boolean exists;
            try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM pg_database WHERE datname = ?")) {
                ps.setString(1, testDb);
                try (ResultSet rs = ps.executeQuery()) {
                    exists = rs.next();
                }
            }
            if (!exists) {
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute("CREATE DATABASE " + testDb);
                }
            }
            initializedJdbcUrl = targetUrl;
            return targetUrl;
        } catch (SQLException ex) {
            throw new IllegalStateException(
                "Unable to verify or create isolated PostgreSQL test database '" + testDb + "' at " + host + ":" + port,
                ex
            );
        }
    }

    /**
     * Safety guard for test cleanup methods: aborts immediately if a JdbcTemplate is connected
     * to any database other than an explicit *_test database.
     */
    public static void assertIsolatedTestDatabase(JdbcTemplate jdbcTemplate) {
        String currentDb = jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        if (!StringUtils.hasText(currentDb) || !currentDb.endsWith("_test")) {
            throw new IllegalStateException(
                "SAFETY ABORT: Test cleanup refused to run on non-test database '" + currentDb
                    + "'. Development business data cannot be deleted by test suites."
            );
        }
    }

    private static Connection openAdminConnection(
        String primaryAdminUrl,
        String host,
        String port,
        String user,
        String password
    ) throws SQLException {
        try {
            return DriverManager.getConnection(primaryAdminUrl, user, password);
        } catch (SQLException first) {
            String fallbackUrl = "jdbc:postgresql://" + host + ":" + port + "/template1";
            return DriverManager.getConnection(fallbackUrl, user, password);
        }
    }

    private static String resolveSetting(ConfigurableEnvironment env, String key, String fallback) {
        String value = env.getProperty(key);
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }
}
