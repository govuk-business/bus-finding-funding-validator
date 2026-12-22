package uk.gov.business.fundingvalidator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FundingDataPropertiesTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    https://funding-data.example          | https://funding-data.example
                    ' https://funding-data.example/ '     | https://funding-data.example
                    https://funding-data.example:8443//   | https://funding-data.example:8443
                    http://localhost:8080                 | http://localhost:8080
                    http://127.0.0.1                      | http://127.0.0.1
                    """)
    void secureAddressIsKeptWithoutTrailingSlash(String given, String kept) {
        assertThat(new FundingDataProperties(given, "token").address()).isEqualTo(kept);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://funding-data.example",
                "https://funding-data.example/v1",
                "https://user@funding-data.example",
                "funding-data.example",
                "http://localhost.example"
            })
    void otherAddressIsRefused(String address) {
        assertThatThrownBy(() -> new FundingDataProperties(address, "token"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("FUNDING_DATA_API_ADDRESS must be a secure web address with no path");
    }

    @Test
    void settingsThatAreNotGivenAreEmpty() {
        var properties = new FundingDataProperties(null, null);

        assertThat(properties.address()).isEmpty();
        assertThat(properties.token()).isEmpty();
        assertThat(new FundingDataProperties(" ", " token\n").token()).isEqualTo("token");
    }

    @ParameterizedTest
    @ValueSource(strings = {"part-one\npart-two", "part-one part-two", "part-one\tpart-two", "part-one\u0000"})
    void tokenWithSpaceOrControlCharacterIsRefusedWithoutBeingShown(String token) {
        assertThatThrownBy(() -> new FundingDataProperties("https://funding-data.example", token))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("FUNDING_DATA_API_TOKEN must be one token, with no spaces or line breaks in it")
                .message()
                .doesNotContain("part-one");
    }

    @Test
    void tokenIsNeverShown() {
        assertThat(new FundingDataProperties("https://funding-data.example", "secret-value"))
                .hasToString("FundingDataProperties[address=https://funding-data.example]");
    }
}
