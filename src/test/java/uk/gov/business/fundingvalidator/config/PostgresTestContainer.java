package uk.gov.business.fundingvalidator.config;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * A real Postgres database for the tests, started once in Docker and shared by every test class. It is the
 * same major version as the database the validator runs on.
 */
public final class PostgresTestContainer {

    // Started when a test first asks for it. Testcontainers removes it when the tests end.
    private static final PostgreSQLContainer DATABASE = start();

    private PostgresTestContainer() {}

    /** Points the validator under test at this database. */
    public static void setupProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    private static PostgreSQLContainer start() {
        var database = new PostgreSQLContainer(DockerImageName.parse("postgres").withTag("18"))
                .withDatabaseName("validator_test")
                .withUsername("validator")
                .withPassword("validator");
        database.start();
        return database;
    }
}
