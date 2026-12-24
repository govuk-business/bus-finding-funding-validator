package uk.gov.business.fundingvalidator.fundingdata;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Stands in for the funding data API in the tests, with its real specification and lists of areas and sectors, taken from
 * the API.
 * A test can change the specification, publish schemes, or make the API unavailable.
 */
public final class StandInFundingData implements FundingDataSource {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private UnaryOperator<ObjectNode> change = UnaryOperator.identity();
    private @Nullable RuntimeException failure;
    private List<PublishedScheme> published = List.of();

    public static JsonNode specification() {
        return resource("openapi.json");
    }

    public static JsonNode lists() {
        return resource("lists.json");
    }

    /** The data as the API gives it. */
    public static FundingData real() {
        return new FundingData(SchemeFormat.of(specification()), AreaList.of(lists()), Sector.listOf(lists()));
    }

    /** Changes the specification each time it is read, until {@link #reset()}. */
    public void changeSpecification(UnaryOperator<ObjectNode> change) {
        this.change = change;
    }

    /** Throws this each time it is read, until {@link #reset()}. */
    public void fail(RuntimeException failure) {
        this.failure = failure;
    }

    /** Publishes these, until {@link #reset()}. */
    public void publish(PublishedScheme... schemes) {
        this.published = List.of(schemes);
    }

    public void reset() {
        change = UnaryOperator.identity();
        failure = null;
        published = List.of();
    }

    @Override
    public List<PublishedScheme> published() {
        if (failure != null) {
            throw failure;
        }
        return published;
    }

    @Override
    public FundingData read() {
        if (failure != null) {
            throw failure;
        }
        return new FundingData(
                SchemeFormat.of(change.apply((ObjectNode) specification())),
                AreaList.of(lists()),
                Sector.listOf(lists()));
    }

    @Override
    public FundingData readWhileSomeoneWaits() {
        return read();
    }

    private static JsonNode resource(String name) {
        try (InputStream in = StandInFundingData.class.getResourceAsStream("/funding-data/" + name)) {
            if (in == null) {
                throw new IllegalStateException("No test resource " + name);
            }
            return JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Puts it in place of the real client in every test that starts the validator. */
    @TestConfiguration
    public static class Configuration {

        @Bean
        @Primary
        public StandInFundingData standInFundingData() {
            return new StandInFundingData();
        }
    }
}
