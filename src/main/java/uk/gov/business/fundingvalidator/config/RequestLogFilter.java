package uk.gov.business.fundingvalidator.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Logs one line for each request: the request's identifier, method, path, status, how long it took, and the
 * client and token identifier from the token, if it had a valid one. See "Logs" in README.md.
 *
 * <p>It never logs the token, any other header, or the caller's IP address, which is personal data. The platform
 * in front of the validator logs IP addresses where they are needed. It does not log the query string either,
 * in case a token or anything else is sent in the address by mistake.
 *
 * <p>It runs first, so that a request refused by any later filter or by security is logged too. Health checks
 * that pass are not logged, because a load balancer makes them every few seconds.
 *
 * <p>The request's identifier comes from the {@code X-Request-Id} header, if the client
 * sends one, so a line here can be matched to the client's own. Without one, or with one that is not a plain identifier, a new
 * one is made. It is sent back in the same header, and added to every other line logged during the request.
 */
@Component
@ConditionalOnWebApplication
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLogFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";

    /** The name the request's identifier has in every log line, from the Elastic Common Schema. */
    public static final String REQUEST_ID_KEY = "http.request.id";

    private static final Logger log = LoggerFactory.getLogger(RequestLogFilter.class);

    // Letters, numbers, dots, hyphens and underscores only, so a caller cannot add anything else to the logs.
    private static final Pattern PLAIN_ID = Pattern.compile("[A-Za-z0-9._-]{1,128}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String requestId = requestId(request.getHeader(REQUEST_ID_HEADER));
        response.setHeader(REQUEST_ID_HEADER, requestId);

        long started = System.nanoTime();
        boolean failed = true;
        // Removed from the thread when the request ends, even if writing the line fails.
        try (var _ = MDC.putCloseable(REQUEST_ID_KEY, requestId)) {
            try {
                filterChain.doFilter(request, response);
                failed = false;
            } catch (IOException | ServletException | RuntimeException e) {
                // An error that no handler dealt with. ApiExceptionHandler logs errors in the endpoints, so this
                // is one from a filter or from Spring itself. Logged here, while the request's identifier is still
                // on the thread, so it can be matched to the request's own line. Tomcat then answers with 500.
                log.error("Request failed with an error that nothing else handled", e);
                throw e;
            } finally {
                // An error that escaped every handler becomes status 500, unless a status has already been sent,
                // for example when the client went away part way through a response.
                int status = failed && !response.isCommitted() ? 500 : response.getStatus();
                if (!isPassingHealthCheck(request, status)) {
                    log(request, status, System.nanoTime() - started, TokenDetails.of(request));
                }
            }
        }
    }

    private static String requestId(@Nullable String header) {
        return header != null && PLAIN_ID.matcher(header).matches()
                ? header
                : UUID.randomUUID().toString();
    }

    // The same paths as the health checks in ResourceServerConfiguration.OPEN_PATHS: /health and /health/...
    private static boolean isPassingHealthCheck(HttpServletRequest request, int status) {
        String path = request.getRequestURI();
        return (path.equals("/health") || path.startsWith("/health/")) && status < 400;
    }

    private static void log(
            HttpServletRequest request, int status, long durationNanos, @Nullable TokenDetails tokenDetails) {
        var line = log.atInfo()
                .addKeyValue("http.request.method", request.getMethod())
                .addKeyValue("url.path", request.getRequestURI())
                .addKeyValue("http.response.status_code", status)
                .addKeyValue("event.duration", durationNanos);
        // How many parts the query had, so something unexpected in the address shows up without its text being
        // logged.
        int leftOut = queryParts(request.getQueryString());
        if (leftOut > 0) {
            line = line.addKeyValue("labels.query_parts_left_out", leftOut);
        }
        if (tokenDetails != null && hasText(tokenDetails.client())) {
            line = line.addKeyValue("user.name", tokenDetails.client());
        }
        if (tokenDetails != null && hasText(tokenDetails.tokenId())) {
            line = line.addKeyValue("token.id", tokenDetails.tokenId());
        }
        line.log("{} {} {} in {} ms", request.getMethod(), request.getRequestURI(), status, durationNanos / 1_000_000);
    }

    /**
     * How many parts a query string has, without their text. Empty parts, as in {@code a=1&&b=2}, are not counted.
     */
    static int queryParts(@Nullable String queryString) {
        if (queryString == null) {
            return 0;
        }
        return (int) Arrays.stream(queryString.split("&"))
                .filter(part -> !part.isEmpty())
                .count();
    }

    private static boolean hasText(@Nullable String value) {
        return value != null && !value.isBlank();
    }
}
