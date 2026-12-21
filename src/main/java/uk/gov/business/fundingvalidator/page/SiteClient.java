package uk.gov.business.fundingvalidator.page;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SchemePortResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.ManagedHttpClientConnectionFactory;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.TlsSocketStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.config.Http1Config;
import org.apache.hc.core5.io.Closer;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;

/**
 * Makes one request at a time to an outside site: no faster than the site should be asked, for no longer than it is
 * given, and reading no more than it should. It says who we are, and keeps no cookies. It follows no redirects, so
 * that {@link PageReader} can check each one.
 */
public final class SiteClient implements AutoCloseable {

    /** The name a site can use for us in its rules for automated reading. */
    static final String ROBOT_NAME = "GOVUK-Business-Funding-Validator";

    private static final int MOST_HEADERS = 200;
    private static final int LONGEST_HEADER = 32 * 1024;

    private final String contact;
    private final PageLimits limits;
    private final SitePace pace = new SitePace();
    private final CloseableHttpClient client;
    // Set before connections are closed, so that a request this ends is not taken for a failure of the site.
    private volatile boolean closed;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("page-timer").daemon().factory());

    /**
     * @param contact how the owner of a site can reach us
     * @param resolver finds the network address of a site, and refuses those we must not connect to
     */
    public SiteClient(
            String contact,
            PageLimits limits,
            DnsResolver resolver,
            SchemePortResolver portResolver,
            TlsSocketStrategy tlsStrategy) {
        this.contact = contact;
        this.limits = limits;

        Timeout timeout = Timeout.of(limits.request());
        var connections = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(resolver)
                .setSchemePortResolver(portResolver)
                .setTlsSocketStrategy(tlsStrategy)
                .setConnectionFactory(ManagedHttpClientConnectionFactory.builder()
                        .http1Config(Http1Config.custom()
                                .setMaxHeaderCount(MOST_HEADERS)
                                .setMaxLineLength(LONGEST_HEADER)
                                .build())
                        .build())
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(timeout)
                        .setSocketTimeout(timeout)
                        .build())
                .build();
        // It does not read Java's own settings for a proxy, which would look up the address in our place.
        this.client = HttpClients.custom()
                .setConnectionManager(connections)
                .setSchemePortResolver(portResolver)
                .setDefaultRequestConfig(
                        RequestConfig.custom().setResponseTimeout(timeout).build())
                .setConnectionReuseStrategy((request, response, context) -> false)
                .setUserAgent(ROBOT_NAME + "/1.0 (+" + contact + ")")
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableCookieManagement()
                .disableAuthCaching()
                .build();
    }

    /** Whether we can say who we are. Without that, nothing is fetched. */
    boolean hasContact() {
        return !contact.isEmpty();
    }

    /** Whether an answer is worth reading, from its status and its content type. */
    @FunctionalInterface
    interface Wanted {
        boolean test(int status, @Nullable String contentType);
    }

    /**
     * Asks a site for one address. A site that fails or takes too long is asked once more, after a pause, if there is
     * time.
     *
     * @param wanted which answers to read. Any other has no body, however large it was
     * @param gap the least time since the last request to this site
     * @throws AddressNotAllowedException if the address does not lead to the public internet
     * @throws UnknownHostException if there is no such site
     * @throws SocketTimeoutException if it took too long
     * @throws IOException if the site could not be reached
     * @throws FetchStoppedException if the validator is stopping
     */
    Reply get(URI address, String accept, Wanted wanted, int mostBytes, Duration gap, Deadline deadline)
            throws IOException {
        try {
            Reply reply = getUnlessStopping(address, accept, wanted, mostBytes, gap, deadline);
            if (reply.status() < 500 || !hasTimeToRetry(deadline)) {
                return reply;
            }
        } catch (UnknownHostException e) {
            throw e;
        } catch (IOException e) {
            if (!hasTimeToRetry(deadline)) {
                throw e;
            }
        }
        deadline.pause(limits.pauseBeforeRetry());
        return getUnlessStopping(address, accept, wanted, mostBytes, gap, deadline);
    }

    private Reply getUnlessStopping(
            URI address, String accept, Wanted wanted, int mostBytes, Duration gap, Deadline deadline)
            throws IOException {
        try {
            return getOnce(address, accept, wanted, mostBytes, gap, deadline);
        } catch (IOException | RuntimeException e) {
            if (closed || Thread.currentThread().isInterrupted()) {
                throw new FetchStoppedException(e);
            }
            throw e;
        }
    }

    private boolean hasTimeToRetry(Deadline deadline) {
        return deadline.left().compareTo(limits.pauseBeforeRetry().plus(limits.gap())) > 0;
    }

    private Reply getOnce(URI address, String accept, Wanted wanted, int mostBytes, Duration gap, Deadline deadline)
            throws IOException {
        pace.waitForTurn(address.getHost(), gap, deadline);

        var request = new HttpGet(address);
        request.setHeader(HttpHeaders.ACCEPT, accept);
        request.setHeader(HttpHeaders.ACCEPT_LANGUAGE, "en-GB,en;q=0.8");

        // The client's own time limits are for each wait, so a site that sends a little at a time could go on for
        // ever. This one is for the whole request.
        var outOfTime = new AtomicBoolean();
        long millis = Math.min(limits.request().toMillis(), deadline.left().toMillis());
        if (millis <= 0) {
            throw new SocketTimeoutException("The page would take too long");
        }
        var stop = timer.schedule(
                () -> {
                    outOfTime.set(true);
                    request.cancel();
                },
                millis,
                TimeUnit.MILLISECONDS);
        ClassicHttpResponse response = null;
        try {
            response = client.executeOpen(new HttpHost("https", address.getHost()), request, null);
            return reply(response, wanted, mostBytes);
        } catch (IOException e) {
            if (outOfTime.get()) {
                var timedOut = new SocketTimeoutException("The site took too long to answer");
                timedOut.initCause(e);
                throw timedOut;
            }
            throw e;
        } finally {
            stop.cancel(false);
            // Closing an answer reads the rest of it, so the connection is dropped first. That makes closing it fail,
            // which says nothing about the page.
            request.cancel();
            Closer.closeQuietly(response);
        }
    }

    private static Reply reply(ClassicHttpResponse response, Wanted wanted, int mostBytes) throws IOException {
        byte[] body = new byte[0];
        boolean more = false;
        String contentType = header(response, HttpHeaders.CONTENT_TYPE);
        if (response.getEntity() != null && wanted.test(response.getCode(), contentType)) {
            // Not closed here, as that would read the rest of it. This counts what a compressed answer unpacks to.
            byte[] read = response.getEntity().getContent().readNBytes(mostBytes + 1);
            more = read.length > mostBytes;
            body = more ? Arrays.copyOf(read, mostBytes) : read;
        }
        return new Reply(response.getCode(), contentType, header(response, HttpHeaders.LOCATION), body, more);
    }

    private static @Nullable String header(ClassicHttpResponse response, String name) {
        Header header = response.getFirstHeader(name);
        return header == null ? null : header.getValue();
    }

    @Override
    public void close() throws IOException {
        closed = true;
        timer.shutdownNow();
        client.close();
    }

    /**
     * What a site answered.
     *
     * @param more whether there was more of it than was read
     */
    record Reply(
            int status,
            @Nullable String contentType,
            @Nullable String location,
            byte[] body,
            boolean more) {

        boolean isRedirect() {
            return switch (status) {
                case 301, 302, 303, 307, 308 -> location != null;
                default -> false;
            };
        }
    }
}
