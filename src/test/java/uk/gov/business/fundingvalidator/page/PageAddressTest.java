package uk.gov.business.fundingvalidator.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PageAddressTest {

    @ParameterizedTest
    @CsvSource({
        "https://funding.example, https://funding.example/",
        "HTTPS://Funding.Example/Grant?id=1&b=%20#apply, https://funding.example/Grant?id=1&b=%20",
        "https://funding.example:443/a b, https://funding.example/a%20b"
    })
    void secureWebAddressIsAllowed(String address, String used) throws AddressNotAllowedException {
        assertThat(PageAddress.of(address)).hasToString(used);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "funding.example",
                "/grant",
                "//funding.example/",
                "http://funding.example/",
                "ftp://funding.example/",
                "file:///etc/passwd",
                "javascript:alert(1)",
                "https:///grant",
                "https:funding.example",
                "https://funding.example:8443/",
                "https://funding.example:80/",
                "https://user@funding.example/",
                "https://user:password@funding.example/",
                "https://funding.example\\@inside.example/",
                "https://fund_ing.example/",
                "https://funding.example/\r\nHost: inside.example"
            })
    void anythingElseIsRefused(String address) {
        assertThatExceptionOfType(AddressNotAllowedException.class).isThrownBy(() -> PageAddress.of(address));
    }

    @Test
    void addressThatIsTooLongIsRefused() {
        assertThatExceptionOfType(AddressNotAllowedException.class)
                .isThrownBy(() -> PageAddress.of("https://funding.example/" + "a".repeat(2048)));
    }

    @ParameterizedTest
    @CsvSource({
        "/two, https://funding.example/two",
        "three?x=1, https://funding.example/one/three?x=1",
        "https://other.example/, https://other.example/",
        "//other.example/four, https://other.example/four"
    })
    void redirectCanBeWrittenAsPartOfAnAddress(String location, String used) throws AddressNotAllowedException {
        assertThat(PageAddress.redirect(URI.create("https://funding.example/one/two"), location))
                .hasToString(used);
    }
}
