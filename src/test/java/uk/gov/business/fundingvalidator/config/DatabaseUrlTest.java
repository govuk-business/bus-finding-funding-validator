package uk.gov.business.fundingvalidator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DatabaseUrlTest {

    @Test
    void databaseAddressInHerokusFormatIsSplitIntoItsParts() {
        var settings = DatabaseUrl.settings("postgres://a-user:s3cret%2Fpass@db.example.com:5433/funding");

        assertThat(settings)
                .isEqualTo(Map.of(
                        "DATABASE_HOST", "db.example.com",
                        "DATABASE_PORT", "5433",
                        "DATABASE_NAME", "funding",
                        "DATABASE_USERNAME", "a-user",
                        "DATABASE_PASSWORD", "s3cret/pass"));
    }

    @Test
    void usualPortIsUsedWhenNoneIsGiven() {
        var settings = DatabaseUrl.settings("postgresql://user:pass@db.example.com/funding");

        assertThat(settings).containsEntry("DATABASE_PORT", "5432");
    }

    @Test
    void plusSignInPasswordIsKeptNotReadAsSpace() {
        var settings = DatabaseUrl.settings("postgres://a+user:pa+ss%2Bw%20rd@db.example.com/funding");

        assertThat(settings)
                .containsEntry("DATABASE_USERNAME", "a+user")
                .containsEntry("DATABASE_PASSWORD", "pa+ss+w rd");
    }

    @Test
    void addressThatCannotBeReadIsRefusedWithoutRepeatingThePassword() {
        var addresses = List.of(
                "postgres://user:s3cret pass@db.example.com/funding",
                "postgres://user:s3cret%zz@db.example.com/funding",
                "postgres://user:s3cret%@db.example.com/funding",
                "postgres://user:s3cret[@db.example.com/funding");

        for (var address : addresses) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> DatabaseUrl.settings(address))
                    .withMessage("DATABASE_URL is not a valid address")
                    .withNoCause();
        }
    }

    @Test
    void addressThatIsNotPostgresDatabaseIsRefusedWithoutRepeatingThePassword() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> DatabaseUrl.settings("mysql://user:s3cret@db.example.com/funding"))
                .withMessage("DATABASE_URL must start with postgres://");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> DatabaseUrl.settings("postgres://user:s3cret@db.example.com"))
                .withMessage("DATABASE_URL has no database name");
    }
}
