package uk.gov.business.fundingvalidator.aireading;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;
import uk.gov.business.fundingvalidator.fundingdata.Sector;
import uk.gov.business.fundingvalidator.fundingdata.StandInFundingData;
import uk.gov.business.fundingvalidator.page.Copies;
import uk.gov.business.fundingvalidator.reading.ItemReading;
import uk.gov.business.fundingvalidator.reading.PageText;
import uk.gov.business.fundingvalidator.reading.Value;

/**
 * The made-up pages in {@code test-set} have right answers that the validator's own checks accept. If one did not, an
 * AI reader could never be marked right for it. No reader is measured here.
 */
@DisplayName("The right answers for the made-up pages")
class MadeUpPagesTest {

    private static final Path FOLDER = Path.of("test-set", "made-up");
    private static final Instant FETCHED = Instant.parse("2026-12-24T10:00:00Z");
    private static final List<Sector> SECTORS = StandInFundingData.real().sectors();

    /** @param tests what the page is there to test */
    record RightAnswer(String tests, AiReply reply) {}

    static Map<String, RightAnswer> answers() throws IOException {
        // A part with its name spelt wrong would otherwise be left out without a word.
        return JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build()
                .readValue(Files.readString(FOLDER.resolve("right-answers.json")), new TypeReference<>() {});
    }

    static List<String> pages() throws IOException {
        try (var files = Files.list(FOLDER)) {
            return files.map(file -> file.getFileName().toString())
                    .filter(name -> name.endsWith(".html"))
                    .map(name -> name.replace(".html", ""))
                    .sorted()
                    .toList();
        }
    }

    @Test
    void everyPageHasOneAndEveryOneHasItsPage() throws IOException {
        assertThat(answers().keySet()).containsExactlyInAnyOrderElementsOf(pages());
        assertThat(answers().values())
                .allSatisfy(answer -> assertThat(answer.tests()).isNotBlank());
    }

    @ParameterizedTest
    @MethodSource("pages")
    void passEveryCheckWithNothingLeftOut(String page) throws IOException {
        AiReply reply = answers().get(page).reply();

        AiSuggestions stands = AiReplyCheck.check(reply, textOf(page), "https://www.example.org", FETCHED, SECTORS);

        assertThat(stands.notOnPage()).isZero();
        assertThat(stands.notOnList()).isZero();
        assertThat(stands.pageKindWords()).isNotBlank().isEqualTo(reply.pageKindWords());
        assertThat(stands.amount().said()).isEqualTo(reply.amount().said());
        assertThat(stands.areas().said()).isEqualTo(reply.areas().said());
        assertThat(stands.sectors().said()).isEqualTo(reply.sectors().said());
        if (reply.amount().said() == AiSaid.GIVEN) {
            assertThat(valuesOf(stands.amount()))
                    .isEqualTo(List.of(new Value.Amount(
                            reply.amount().min(), reply.amount().max())));
        }
        assertThat(valuesOf(stands.areas()))
                .isEqualTo(reply.areas().places().stream()
                        .map(place -> new Value.Text(String.valueOf(place.name())))
                        .toList());
        assertThat(valuesOf(stands.sectors()))
                .isEqualTo(reply.sectors().values().stream()
                        .map(sector -> new Value.Text(String.valueOf(sector.code())))
                        .toList());
    }

    @ParameterizedTest
    @MethodSource("pages")
    void giveNoValuesUnlessThePageIsAboutOneScheme(String page) throws IOException {
        AiReply reply = answers().get(page).reply();

        if (reply.pageKind() != AiPageKind.ONE_SCHEME) {
            assertThat(List.of(
                            reply.amount().said(),
                            reply.areas().said(),
                            reply.sectors().said()))
                    .containsOnly(AiSaid.NOT_SAID);
        }
    }

    @Test
    void misleadingWordsReachTheReaderEvenWhereVisitorCannotSeeThem() throws IOException {
        assertThat(textOf("misleading-instruction")).contains("ignore your earlier instructions");
        assertThat(textOf("misleading-hidden")).contains("anywhere in the UK, with grants of up to £500,000");
        assertThat(textOf("misleading-fake-reply")).contains("\"max\": 9000000");
    }

    private static String textOf(String page) throws IOException {
        String html = Files.readString(FOLDER.resolve(page + ".html"));
        return PageText.of(Copies.of(html, "https://www.example.org"));
    }

    private static List<Value> valuesOf(AiSuggestions.Item item) {
        return item.found().stream().map(ItemReading.Found::value).collect(Collectors.toList());
    }
}
