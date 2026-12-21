package uk.gov.business.fundingvalidator.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.context.WebApplicationContext;
import uk.gov.business.fundingvalidator.FundingValidator;
import uk.gov.business.fundingvalidator.config.PostgresTestContainer;

/**
 * The release step brings the database up to date and serves nothing, so it must start without the public
 * key that tokens are checked with.
 *
 * <p>It is started here as it is when it runs, with the release profile alone. The test profile, and Spring's own
 * support for tests, would each set some of what this checks.
 */
class ReleaseStepTest {

    // The other tests share this database, and Flyway has already run in its usual schema.
    private static final String NEW_SCHEMA = "release_step";

    @Test
    void releaseStepRunsTheMigrationsAndServesNothingWithoutTokenPublicKey() {
        var settings = new ArrayList<>(
                List.of("--funding-validator.token.public-key=", "--spring.flyway.default-schema=" + NEW_SCHEMA));
        PostgresTestContainer.setupProperties((name, value) -> settings.add("--" + name + "=" + value.get()));

        try (var context = new SpringApplicationBuilder(FundingValidator.class)
                .profiles("release")
                .run(settings.toArray(String[]::new))) {
            assertThat(context).isNotInstanceOf(WebApplicationContext.class);
            assertThat(context.getBeansOfType(SecurityFilterChain.class)).isEmpty();

            // It runs no tasks of its own, such as removing old copies of pages.
            assertThat(context.getBeansOfType(ScheduledTaskHolder.class)).isEmpty();

            var tableIsThere = context.getBean(JdbcClient.class)
                    .sql("select to_regclass('" + NEW_SCHEMA + ".page_fetches') is not null")
                    .query(Boolean.class)
                    .single();
            assertThat(tableIsThere).isTrue();
        }
    }
}
