package uk.gov.business.fundingvalidator.fundingdata;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.config.FundingDataProperties;

/**
 * Reads the funding data API: its specification, which anyone can read, and its lists, which need a token with the
 * role that reads. The validator never has a token that can change schemes.
 */
@Component
public class FundingDataClient implements FundingDataSource {

    private static final Duration CONNECTING = Duration.ofSeconds(10);
    private static final Duration ANSWERING = Duration.ofSeconds(20);

    // For what is read while a person waits, as the Funding admin waits 10 seconds. A slow API must leave the published
    // list out well before then, not lose the draft. An answer that cannot be saved must be refused before then, not
    // saved after the person was told that it was not.
    static final Duration CONNECTING_WHILE_SOMEONE_WAITS = Duration.ofSeconds(2);
    static final Duration ANSWERING_WHILE_SOMEONE_WAITS = Duration.ofSeconds(4);

    private final FundingDataProperties properties;
    private final JsonMapper jsonMapper;
    private final RestClient client;
    private final RestClient quickClient;

    public FundingDataClient(FundingDataProperties properties, JsonMapper jsonMapper) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        this.client = client(properties, CONNECTING, ANSWERING);
        this.quickClient = client(properties, CONNECTING_WHILE_SOMEONE_WAITS, ANSWERING_WHILE_SOMEONE_WAITS);
    }

    private static RestClient client(FundingDataProperties properties, Duration connecting, Duration answering) {
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(connecting).build());
        factory.setReadTimeout(answering);
        return RestClient.builder()
                .requestFactory(factory)
                .baseUrl(properties.address())
                .build();
    }

    @Override
    public FundingData read() {
        return read(client);
    }

    @Override
    public FundingData readWhileSomeoneWaits() {
        return read(quickClient);
    }

    private FundingData read(RestClient client) {
        needsSettings();
        JsonNode specification = get(client, "/openapi.json", false);
        JsonNode lists = get(client, "/v1/lists", true);
        return new FundingData(SchemeFormat.of(specification), AreaList.of(lists), Sector.listOf(lists));
    }

    @Override
    public List<PublishedScheme> published() {
        needsSettings();
        JsonNode schemes = get(quickClient, "/v1/schemes", true).path("schemes");
        if (!schemes.isArray()) {
            throw new FundingDataNotAvailableException("The funding data API sent no list of schemes");
        }
        var published = new ArrayList<PublishedScheme>();
        for (JsonNode scheme : schemes) {
            String id = text(scheme, "id");
            String name = text(scheme, "name");
            String provider = text(scheme, "provider");
            // The API always gives these. One that does not cannot be matched, so it is left out.
            if (id != null && name != null && provider != null) {
                published.add(new PublishedScheme(id, name, provider, text(scheme, "url"), text(scheme, "status")));
            }
        }
        return published;
    }

    private void needsSettings() {
        if (properties.address().isEmpty() || properties.token().isEmpty()) {
            throw new FundingDataNotSetUpException();
        }
    }

    private static @Nullable String text(JsonNode scheme, String name) {
        JsonNode value = scheme.path(name);
        return value.isString() ? value.asString() : null;
    }

    private JsonNode get(RestClient client, String path, boolean withToken) {
        try {
            String body = client.get()
                    .uri(path)
                    .accept(MediaType.APPLICATION_JSON)
                    .headers(headers -> {
                        if (withToken) {
                            headers.setBearerAuth(properties.token());
                        }
                    })
                    .retrieve()
                    .body(String.class);
            if (body == null) {
                throw new FundingDataNotAvailableException("The funding data API sent nothing for " + path);
            }
            return jsonMapper.readTree(body);
        } catch (RestClientException | JacksonException e) {
            throw new FundingDataNotAvailableException("The funding data API could not be read at " + path, e);
        }
    }
}
