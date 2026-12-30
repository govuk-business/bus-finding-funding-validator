package uk.gov.business.fundingvalidator.fundingdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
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
    // The method, the kind of content and the content, by path
    private final Map<String, String> sent = new ConcurrentHashMap<>();
    private HttpServer server;
    private volatile Duration delay = Duration.ZERO;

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
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            String token = exchange.getRequestHeaders().getFirst("Authorization");
            tokensSent.put(path, token == null ? "none" : token);
            sent.put(
                    path,
                    exchange.getRequestMethod() + " "
                            + exchange.getRequestHeaders().getFirst("Content-Type") + " "
                            + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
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
        assertThat(data.sectors()).hasSize(30).contains(new Sector("manufacturing", "Manufacturing"));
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

    @Test
    void readsThePublishedSchemesWithTheToken() {
        answers.put("/v1/schemes", new Answer(200, """
                        {"example": false, "count": 3, "schemes": [
                          {"id": "growth-grant", "name": "Growth Grant", "provider": "Example Council",
                           "url": "https://example.org/growth", "type": "grant", "status": "open"},
                          {"id": "no-page", "name": "No Page", "provider": "Example Council"},
                          {"id": "no-name", "provider": "Example Council"}
                        ]}"""));

        var published = client("http://127.0.0.1:" + server.getAddress().getPort(), TOKEN)
                .published();

        assertThat(published)
                .extracting(PublishedSchemeWithoutValues::of)
                .containsExactly(
                        new PublishedSchemeWithoutValues(
                                "growth-grant",
                                "Growth Grant",
                                "Example Council",
                                "https://example.org/growth",
                                "open"),
                        new PublishedSchemeWithoutValues("no-page", "No Page", "Example Council", null, null));
        assertThat(tokensSent).containsExactlyEntriesOf(Map.of("/v1/schemes", "Bearer " + TOKEN));
    }

    private record PublishedSchemeWithoutValues(
            String id,
            String name,
            String provider,
            @Nullable String url,
            @Nullable String status) {

        static PublishedSchemeWithoutValues of(PublishedScheme scheme) {
            return new PublishedSchemeWithoutValues(
                    scheme.id(), scheme.name(), scheme.provider(), scheme.url(), scheme.status());
        }
    }

    @Test
    void publishedSchemesNeedTheSettingsAndAList() {
        String address = "http://127.0.0.1:" + server.getAddress().getPort();
        assertThatThrownBy(() -> client(address, "").published()).isInstanceOf(FundingDataNotSetUpException.class);
        assertThat(tokensSent).isEmpty();

        answers.put("/v1/schemes", new Answer(200, "{\"schemes\": {}}"));
        assertThatThrownBy(() -> client(address, TOKEN).published())
                .isInstanceOf(FundingDataNotAvailableException.class)
                .hasMessage("The funding data API sent no list of schemes");

        answers.put("/v1/schemes", new Answer(403, "{}"));
        assertThatThrownBy(() -> client(address, TOKEN).published())
                .isInstanceOf(FundingDataNotAvailableException.class)
                .hasMessage("The funding data API could not be read at /v1/schemes");
    }

    @Test
    void readsOnePublishedSchemeWithTheToken() {
        var client = client("http://127.0.0.1:" + server.getAddress().getPort(), TOKEN);
        assertThat(client.published("growth-grant")).isEmpty(); // Not held

        answers.put("/v1/schemes/growth-grant", new Answer(200, """
                        {"id": "growth-grant", "name": "Growth Grant", "provider": "Example Council",
                         "url": "https://example.org/growth", "type": "grant", "status": "open",
                         "pageUnchangedOn": "2026-12-30"}"""));
        assertThat(client.published("growth-grant")).hasValueSatisfying(scheme -> {
            assertThat(PublishedSchemeWithoutValues.of(scheme))
                    .isEqualTo(new PublishedSchemeWithoutValues(
                            "growth-grant", "Growth Grant", "Example Council", "https://example.org/growth", "open"));
            // The validator sets the last one itself, so it says nothing about the scheme.
            assertThat(scheme.values().propertyNames())
                    .containsExactlyInAnyOrder("id", "name", "provider", "url", "type", "status");
        });
        assertThat(tokensSent).containsExactlyEntriesOf(Map.of("/v1/schemes/growth-grant", "Bearer " + TOKEN));

        for (var answer : new Answer[] {new Answer(403, "{}"), new Answer(500, "{}"), new Answer(200, "{\"id\": ")}) {
            answers.put("/v1/schemes/growth-grant", answer);
            assertThatThrownBy(() -> client.published("growth-grant"))
                    .isInstanceOf(FundingDataNotAvailableException.class)
                    .hasMessage("The funding data API could not be read for one scheme");
        }
    }

    @Test
    void recordsThatPageHasNotChangedWithTheToken() {
        answers.put("/v1/schemes/growth-grant/page-unchanged", new Answer(204, ""));

        client("http://127.0.0.1:" + server.getAddress().getPort(), TOKEN)
                .recordPageUnchanged("growth-grant", "https://example.org/growth", LocalDate.of(2026, 12, 30));

        assertThat(tokensSent)
                .containsExactlyEntriesOf(Map.of("/v1/schemes/growth-grant/page-unchanged", "Bearer " + TOKEN));
        assertThat(sent.get("/v1/schemes/growth-grant/page-unchanged")).startsWith("PUT application/json ");
        assertThat(JsonMapper.builder()
                        .build()
                        .readTree(sent.get("/v1/schemes/growth-grant/page-unchanged")
                                .substring("PUT application/json ".length())))
                .isEqualTo(JsonMapper.builder().build().readTree("""
                        {"url": "https://example.org/growth", "unchangedOn": "2026-12-30"}"""));
    }

    @Test
    void pageThatTheApiDoesNotRecordIsReported() {
        String address = "http://127.0.0.1:" + server.getAddress().getPort();
        var day = LocalDate.of(2026, 12, 30);
        assertThatThrownBy(() -> client(address, "").recordPageUnchanged("growth-grant", "https://example.org", day))
                .isInstanceOf(FundingDataNotSetUpException.class);
        assertThat(tokensSent).isEmpty();

        // As when the token can only read, or the scheme has another page now
        for (int status : new int[] {400, 403, 404, 500}) {
            answers.put("/v1/schemes/growth-grant/page-unchanged", new Answer(status, "{}"));
            assertThatThrownBy(() ->
                            client(address, TOKEN).recordPageUnchanged("growth-grant", "https://example.org", day))
                    .isInstanceOf(FundingDataNotAvailableException.class)
                    .hasMessage("The funding data API did not record that a page has not changed");
        }
    }

    // A person is waiting for the draft, and the Funding admin waits 10 seconds.
    @Test
    void publishedSchemesAreGivenUpOnWithinSecondsWhenTheApiIsSlow() {
        answers.put("/v1/schemes", new Answer(200, "{\"schemes\": []}"));
        delay = FundingDataClient.ANSWERING_WHILE_SOMEONE_WAITS.plusSeconds(2);
        var client = client("http://127.0.0.1:" + server.getAddress().getPort(), TOKEN);

        long started = System.nanoTime();
        assertThatThrownBy(client::published).isInstanceOf(FundingDataNotAvailableException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(6));
    }

    @Test
    void whatASchemeCanBeIsGivenUpOnWithinSecondsWhenSomeoneWaits() {
        var client = client("http://127.0.0.1:" + server.getAddress().getPort(), TOKEN);
        assertThat(client.readWhileSomeoneWaits().format().properties()).containsKey("name");
        delay = FundingDataClient.ANSWERING_WHILE_SOMEONE_WAITS.plusSeconds(2);

        long started = System.nanoTime();
        assertThatThrownBy(client::readWhileSomeoneWaits).isInstanceOf(FundingDataNotAvailableException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(6));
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
