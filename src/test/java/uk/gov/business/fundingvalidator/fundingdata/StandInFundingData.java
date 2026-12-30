package uk.gov.business.fundingvalidator.fundingdata;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
    private final List<PageUnchanged> unchanged = new ArrayList<>();
    private @Nullable String refusedFor;

    /** What the API was told about a page that has not changed. */
    public record PageUnchanged(String schemeId, String url, LocalDate on) {}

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

    /** A scheme with only these data items. */
    public static PublishedScheme scheme(
            String id, String name, String provider, @Nullable String url, @Nullable String status) {
        ObjectNode values =
                JSON.createObjectNode().put("id", id).put("name", name).put("provider", provider);
        if (url != null) {
            values.put("url", url);
        }
        if (status != null) {
            values.put("status", status);
        }
        return new PublishedScheme(id, name, provider, url, status, values);
    }

    /** The same scheme with another data item, or another value for one, given as JSON. */
    public static PublishedScheme with(PublishedScheme scheme, String item, String json) {
        ObjectNode values = (ObjectNode) scheme.values().deepCopy();
        values.set(item, JSON.readTree(json));
        return new PublishedScheme(
                scheme.id(), scheme.name(), scheme.provider(), scheme.url(), scheme.status(), values);
    }

    /** Publishes these, until {@link #reset()}. */
    public void publish(PublishedScheme... schemes) {
        this.published = List.of(schemes);
    }

    public void reset() {
        change = UnaryOperator.identity();
        failure = null;
        published = List.of();
        unchanged.clear();
        refusedFor = null;
    }

    /** What the API has been told about pages that have not changed, since {@link #reset()}. */
    public List<PageUnchanged> unchanged() {
        return List.copyOf(unchanged);
    }

    /** Refuses to record an unchanged page for this scheme, until {@link #reset()}. */
    public void refuseUnchangedFor(String schemeId) {
        this.refusedFor = schemeId;
    }

    @Override
    public void recordPageUnchanged(String schemeId, String url, LocalDate unchangedOn) {
        if (schemeId.equals(refusedFor)) {
            throw new FundingDataNotAvailableException("Refused");
        }
        unchanged.add(new PageUnchanged(schemeId, url, unchangedOn));
    }

    @Override
    public List<PublishedScheme> published() {
        if (failure != null) {
            throw failure;
        }
        return published;
    }

    @Override
    public Optional<PublishedScheme> published(String schemeId) {
        return published().stream()
                .filter(scheme -> scheme.id().equals(schemeId))
                .findFirst();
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
