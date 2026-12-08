package com.supportdesk;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Tests are pinned to the local Docker database, whatever .env.local says. */
@SpringBootTest
class TestDatabaseGuardTest
{
    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Test
    void theTestContextUsesTheLocalDockerDatabase()
    {
        assertThat(datasourceUrl).startsWith("jdbc:postgresql://localhost").doesNotContain("neon.tech");
    }

    @Test
    void remoteDatabasesAreRefused()
    {
        assertThatThrownBy(() -> TestDatabaseGuard.check(
                "jdbc:postgresql://ep-x.c-7.eu-central-1.aws.neon.tech/supportdesk?sslmode=require"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TestDatabaseGuard.check("jdbc:postgresql://db.example.com:5432/supportdesk"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TestDatabaseGuard.check("jdbc:postgresql://localhost.neon.tech:5432/x"))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> TestDatabaseGuard.check(TestDatabaseGuard.DOCKER_URL)).doesNotThrowAnyException();
    }
}
