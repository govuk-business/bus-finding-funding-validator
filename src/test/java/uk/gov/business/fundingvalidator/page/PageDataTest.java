package uk.gov.business.fundingvalidator.page;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Every person here is made up. */
class PageDataTest {

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "{\"@type\":\"Person\",\"name\":\"Jane\"} | {\"@type\":\"Person\",\"name\":\"[name removed]\"}",
                "{\"@type\":[\"Thing\",\"schema:Person\"],\"alternateName\":\"JS\"} | {\"@type\":[\"Thing\",\"schema:Person\"],\"alternateName\":\"[name removed]\"}",
                "{\"author\":\"Jane Smith\"} | {\"author\":\"[name removed]\"}",
                "{\"author\":[{\"name\":\"Jane Smith\"},\"Li Wei\"]} | {\"author\":[{\"name\":\"[name removed]\"},\"[name removed]\"]}",
                "{\"contactPoint\":{\"@type\":\"ContactPoint\",\"name\":\"Li Wei\"}} | {\"contactPoint\":{\"@type\":\"ContactPoint\",\"name\":\"[name removed]\"}}",
                "{\"contact_name\":\"jane\",\"lastName\":\"Smith\"} | {\"contact_name\":\"[name removed]\",\"lastName\":\"[name removed]\"}",
                "{\"a\":{\"text\":\"Key contact: Jane Smith\"}} | {\"a\":{\"text\":\"Key contact: [name removed]\"}}"
            })
    void namesOfPeopleAreRemoved(String data, String left) {
        assertThat(PageData.withoutNames(data)).contains(left);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"@type\": \"Organization\", \"name\": \"Jane Smith\"}",
                "{\"author\": {\"@type\": \"Organization\", \"name\": \"Purple Shoots\"}}",
                "{\"author\": \"Innovate UK\"}",
                "{\"name\": \"Growth Grant\",  \"amount\": 1000000.10, \"id\": 12345678901234567890}",
                "[]"
            })
    void anythingElseIsLeftExactlyAsItWas(String data) {
        assertThat(PageData.withoutNames(data)).contains(data);
    }

    @Test
    void numbersAreKeptAndTheScriptIsNotEndedEarlyWhenDataIsChanged() {
        assertThat(PageData.withoutNames(
                        "{\"surname\":\"Smith\",\"amount\":1000000.10,\"html\":\"<b>x<\\/b><\\/script>\"}"))
                .contains("{\"surname\":\"[name removed]\",\"amount\":1000000.10,\"html\":\"<b>x<\\/b><\\/script>\"}");
    }

    @Test
    void dataThatCannotBeCheckedIsNotKept() {
        assertThat(PageData.withoutNames("{\"author\": \"Jane Smith\"")).isEmpty();
        assertThat(PageData.withoutNames("{\"amount\": 1e9999999999999999999}")).isEmpty();
        assertThat(PageData.withoutNames("")).isEmpty();
        assertThat(PageData.withoutNames("[".repeat(100_000))).isEmpty();
    }
}
