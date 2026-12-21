package uk.gov.business.fundingvalidator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;
import static org.assertj.core.api.Assertions.assertThatRuntimeException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.FilterChain;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The request log's own rules, without starting the validator. RequestLogTest checks it over HTTP. */
@DisplayName("The request log filter")
class RequestLogFilterTest {

    private final RequestLogFilter filter = new RequestLogFilter();
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(RequestLogFilter.class);

    @BeforeEach
    void captureTheLog() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void stopCapturing() {
        logger.detachAppender(appender);
    }

    @Test
    void requestIdIsOnEveryLineDuringTheRequestAndRemovedAfterIt() throws Exception {
        var seen = new HashMap<String, @Nullable String>();
        handle(request("/v1/checks", "during-and-after"), (request, response) -> {
            seen.put("during", MDC.get(RequestLogFilter.REQUEST_ID_KEY));
        });

        assertThat(seen.get("during")).isEqualTo("during-and-after");
        assertThat(MDC.get(RequestLogFilter.REQUEST_ID_KEY)).isNull();
        assertThat(onlyLine().getMDCPropertyMap()).containsEntry(RequestLogFilter.REQUEST_ID_KEY, "during-and-after");
    }

    @Test
    void errorThatEscapesBeforeTheResponseStartsIsLoggedAsStatus500() {
        assertThatRuntimeException()
                .isThrownBy(() -> handle(request("/v1/checks", "escaped"), (request, response) -> {
                    throw new IllegalStateException("escaped");
                }));

        assertThat(fields(requestLine())).containsEntry("http.response.status_code", 500);
        assertThat(MDC.get(RequestLogFilter.REQUEST_ID_KEY)).isNull();
    }

    @Test
    void errorThatEscapesIsLoggedWithTheRequestId() {
        var error = new IllegalStateException("nothing handled this");
        assertThatRuntimeException()
                .isThrownBy(() -> handle(request("/v1/checks", "logged-error"), (request, response) -> {
                    throw error;
                }))
                .isSameAs(error);

        ILoggingEvent logged = appender.list.stream()
                .filter(line -> line.getLevel() == Level.ERROR)
                .findFirst()
                .orElseThrow();
        assertThat(logged.getThrowableProxy().getMessage()).isEqualTo("nothing handled this");
        assertThat(logged.getMDCPropertyMap()).containsEntry(RequestLogFilter.REQUEST_ID_KEY, "logged-error");
        assertThat(fields(requestLine())).containsEntry("http.response.status_code", 500);
    }

    @Test
    void errorAfterTheResponseHasStartedKeepsTheStatusAlreadySent() {
        assertThatIOException()
                .isThrownBy(() -> handle(request("/v1/checks", "client-left"), (request, response) -> {
                    ((MockHttpServletResponse) response).setStatus(200);
                    response.flushBuffer();
                    throw new IOException("the client went away");
                }));

        assertThat(fields(requestLine())).containsEntry("http.response.status_code", 200);
    }

    @Test
    void clientAndTokenIdAreEachLoggedOnlyWhenTheTokenHasThem() throws Exception {
        handle(request("/v1/checks", "both"), withToken("funding-admin", "token-1"));
        handle(request("/v1/checks", "no-jti"), withToken("funding-admin", null));
        handle(request("/v1/checks", "no-sub"), withToken(null, "token-2"));
        handle(request("/v1/checks", "blank"), withToken(" ", ""));
        handle(request("/v1/checks", "no-token"), (request, response) -> {});

        List<Map<String, Object>> lines =
                appender.list.stream().map(RequestLogFilterTest::fields).toList();
        assertThat(lines.get(0)).containsEntry("user.name", "funding-admin").containsEntry("token.id", "token-1");
        assertThat(lines.get(1)).containsEntry("user.name", "funding-admin").doesNotContainKey("token.id");
        assertThat(lines.get(2)).doesNotContainKey("user.name").containsEntry("token.id", "token-2");
        assertThat(lines.get(3)).doesNotContainKeys("user.name", "token.id");
        assertThat(lines.get(4)).doesNotContainKeys("user.name", "token.id");
    }

    @Test
    void onlyHealthChecksThatPassAreLeftOut() throws Exception {
        handle(request("/health", "health"), (request, response) -> {});
        handle(request("/health/readiness", "readiness"), (request, response) -> {});
        handle(request("/healthy", "not-a-health-check"), (request, response) -> {});
        handle(
                request("/health/liveness", "failing"),
                (request, response) -> ((MockHttpServletResponse) response).setStatus(503));

        assertThat(appender.list)
                .extracting(line -> line.getMDCPropertyMap().get(RequestLogFilter.REQUEST_ID_KEY))
                .containsExactly("not-a-health-check", "failing");
    }

    @Test
    void queryIsNotLoggedButHowManyPartsItHadIs() throws Exception {
        var withQuery = request("/v1/checks", "query");
        withQuery.setQueryString("access_token=eyJ.secret.sig&name=Jane");
        handle(withQuery, (request, response) -> {});
        handle(request("/v1/checks", "no-query"), (request, response) -> {});

        assertThat(fields(appender.list.get(0)))
                .doesNotContainKey("url.query")
                .containsEntry("labels.query_parts_left_out", 2);
        assertThat(appender.list.get(0).getFormattedMessage()).doesNotContain("secret", "Jane");
        assertThat(fields(appender.list.get(1))).doesNotContainKey("labels.query_parts_left_out");
    }

    @Test
    void emptyPartsOfTheQueryAreNotCounted() {
        assertThat(RequestLogFilter.queryParts(null)).isZero();
        assertThat(RequestLogFilter.queryParts("")).isZero();
        assertThat(RequestLogFilter.queryParts("a=1&&b&%zz=1&")).isEqualTo(3);
    }

    private void handle(MockHttpServletRequest request, FilterChain chain) throws Exception {
        filter.doFilter(request, new MockHttpServletResponse(), chain);
    }

    private static MockHttpServletRequest request(String path, String requestId) {
        var request = new MockHttpServletRequest("GET", path);
        request.addHeader(RequestLogFilter.REQUEST_ID_HEADER, requestId);
        return request;
    }

    // What security does for a valid token: keeps who it was for with the request.
    private static FilterChain withToken(@Nullable String client, @Nullable String tokenId) {
        return (request, response) ->
                new TokenDetails(client, tokenId).keepWith((jakarta.servlet.http.HttpServletRequest) request);
    }

    // The request's own line, when an error may have been logged as well.
    private ILoggingEvent requestLine() {
        var lines = appender.list.stream()
                .filter(line -> line.getLevel() == Level.INFO)
                .toList();
        assertThat(lines).hasSize(1);
        return lines.getFirst();
    }

    private ILoggingEvent onlyLine() {
        assertThat(appender.list).hasSize(1);
        return appender.list.getFirst();
    }

    private static Map<String, Object> fields(ILoggingEvent line) {
        var fields = new HashMap<String, Object>();
        if (line.getKeyValuePairs() != null) {
            line.getKeyValuePairs().forEach(pair -> fields.put(pair.key, pair.value));
        }
        return fields;
    }
}
