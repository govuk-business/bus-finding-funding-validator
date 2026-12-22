package uk.gov.business.fundingvalidator.fundingdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import uk.gov.business.fundingvalidator.config.FundingDataProperties;

// A stand-in for the funding data API on this computer, which answers with the API's real specification and lists.
class FundingDataClientTest {

    private static final String TOKEN = "read-token";

    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final Map<String, String> tokensSent = new ConcurrentHashMap<>();
    private HttpServer server;

    private record Answer(int status, String body) {}

    @BeforeEach
    void start() throws IOException {
        answers.put(
                "/openapi.json",
                new Answer(200, StandInFundingData.specification().toString()));
        answers.put("/v1/lists", new Answer(200, StandInFundingData.lists().toString()));
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String token = exchange.getRequestHeaders().getFirst("Authorization");
            tokensSent.put(path, token == null ? "none" : token);
            Answer answer = answers.getOrDefault(path, new Answer(404, "{}"));
            byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(answer.status(), body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void readsTheSpecificationAndListsSendingTheTokenOnlyForTheLists() {
        var data = client("http://127.0.0.1:" + server.getAddress().getPort(), TOKEN)
                .read();

        assertThat(data.format().properties()).containsKeys("id", "areas", "interestRate");
        assertThat(data.areas().match("North East")).isPresent();
        assertThat(tokensSent)
                .containsExactlyInAnyOrderEntriesOf(Map.of("/openapi.json", "none", "/v1/lists", "Bearer " + TOKEN));
    }

    @Test
    void nothingIsAskedForUntilAddressAndTokenAreGiven() {
        String address = "http://127.0.0.1:" + server.getAddress().getPort();

        for (var client : new FundingDataClient[] {client("", TOKEN), client(address, ""), client(null, null)}) {
            assertThatThrownBy(client::read).isInstanceOf(FundingDataNotSetUpException.class);
        }
        assertThat(tokensSent).isEmpty();
    }

    @Test
    void apiThatRefusesOrCannotBeReachedIsNotAvailable() throws IOException {
        String address = "http://127.0.0.1:" + server.getAddress().getPort();
        var client = client(address, TOKEN);

        answers.put("/v1/lists", new Answer(401, "{}"));
        assertNotAvailable(client, "The funding data API could not be read at /v1/lists");

        answers.put("/v1/lists", new Answer(200, "{\"areas\": [")); // Cut short.
        assertNotAvailable(client, "The funding data API could not be read at /v1/lists");
        answers.put("/v1/lists", new Answer(200, StandInFundingData.lists().toString()));

        answers.put("/openapi.json", new Answer(200, ""));
        assertNotAvailable(client, "The funding data API sent nothing for /openapi.json");

        answers.put("/openapi.json", new Answer(200, "{\"openapi\": \"3.1.0\"}"));
        assertNotAvailable(client, "The funding data API's specification does not describe a scheme");

        server.stop(0);
        assertNotAvailable(client, "The funding data API could not be read at /openapi.json");
    }

    private static void assertNotAvailable(FundingDataClient client, String message) {
        assertThatThrownBy(client::read)
                .isInstanceOf(FundingDataNotAvailableException.class)
                .hasMessage(message);
    }

    private static FundingDataClient client(@Nullable String address, @Nullable String token) {
        return new FundingDataClient(
                new FundingDataProperties(address, token), JsonMapper.builder().build());
    }
}
