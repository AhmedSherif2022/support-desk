package com.supportdesk;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Locale;
import java.util.Map;

/**
 * Tests never touch a real database. The local profile reads .env.local, which may hold the Neon production
 * credentials, so every test context is pointed at the Docker Postgres from compose.yaml (localhost:5434) instead.
 * <p>
 * To use another test database, set TEST_DB_URL (and TEST_DB_USERNAME / TEST_DB_PASSWORD). A URL that is not on
 * localhost / 127.0.0.1, or that names neon.tech, stops the tests before any connection is opened.
 * <p>
 * Registered in src/test/resources/META-INF/spring.factories, so it only exists on the test classpath.
 */
public class TestDatabaseGuard implements EnvironmentPostProcessor, Ordered
{
    static final String DOCKER_URL = "jdbc:postgresql://localhost:5434/supportdesk";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application)
    {
        String url = System.getenv().getOrDefault("TEST_DB_URL", DOCKER_URL);
        check(url);
        environment.getPropertySources().addFirst(new MapPropertySource("testDatabaseGuard", Map.of(
                "spring.datasource.url", url,
                "spring.datasource.username", System.getenv().getOrDefault("TEST_DB_USERNAME", "supportdesk"),
                "spring.datasource.password", System.getenv().getOrDefault("TEST_DB_PASSWORD", "supportdesk"))));
    }

    static void check(String url)
    {
        String lower = url.toLowerCase(Locale.ROOT);
        boolean local = lower.startsWith("jdbc:postgresql://localhost:") || lower.startsWith("jdbc:postgresql://localhost/")
                || lower.startsWith("jdbc:postgresql://127.0.0.1:") || lower.startsWith("jdbc:postgresql://127.0.0.1/");
        if (!local || lower.contains("neon.tech")) {
            throw new IllegalStateException("Tests refuse to run against a non-local database. Start Docker "
                    + "(docker compose up -d) or set TEST_DB_URL to a localhost database.");
        }
    }

    /** After Spring Boot's own config loading (which runs at HIGHEST_PRECEDENCE + 10), so this source wins. */
    @Override
    public int getOrder()
    {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
