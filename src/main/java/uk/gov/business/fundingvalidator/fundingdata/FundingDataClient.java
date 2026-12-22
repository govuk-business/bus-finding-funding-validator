package uk.gov.business.fundingvalidator.fundingdata;

import java.net.http.HttpClient;
import java.time.Duration;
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

    private final FundingDataProperties properties;
    private final JsonMapper jsonMapper;
    private final RestClient client;

    public FundingDataClient(FundingDataProperties properties, JsonMapper jsonMapper) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(CONNECTING).build());
        factory.setReadTimeout(ANSWERING);
        this.client = RestClient.builder()
                .requestFactory(factory)
                .baseUrl(properties.address())
                .build();
    }

    @Override
    public FundingData read() {
        if (properties.address().isEmpty() || properties.token().isEmpty()) {
            throw new FundingDataNotSetUpException();
        }
        JsonNode specification = get("/openapi.json", false);
        JsonNode lists = get("/v1/lists", true);
        return new FundingData(SchemeFormat.of(specification), AreaList.of(lists));
    }

    private JsonNode get(String path, boolean withToken) {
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
