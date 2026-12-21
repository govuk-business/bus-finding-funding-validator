package uk.gov.business.fundingvalidator.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static uk.gov.business.fundingvalidator.page.StandInSite.answer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.zip.GZIPOutputStream;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import uk.gov.business.fundingvalidator.constants.FetchOutcome;

@DisplayName("Reading a page")
class PageReaderTest {

    private static final String CONTACT = "https://www.example.org/contact";
    private static final String PAGE = "https://funding.example/grant";
    private static final String ROBOTS = "https://funding.example/robots.txt";
    private static final String OTHER_PAGE = "https://other.example/grant";
    private static final String OTHER_ROBOTS = "https://other.example/robots.txt";

    // Requests leave a second apart, and this is measured when they arrive. The first can take longer to arrive, as it
    // has to set up a secure connection, and longer still on a busy computer.
    private static final Duration NEARLY_ONE_SECOND = Duration.ofMillis(700);

    private static final PageLimits QUICK = new PageLimits(
            Duration.ofMillis(20), Duration.ofMillis(700), Duration.ofMillis(20), Duration.ofSeconds(5), 100_000);

    private StandInSite site;

    @BeforeEach
    void start() {
        site = new StandInSite().page(PAGE, "<h1>Growth Grant</h1>").page(OTHER_PAGE, "<h1>Other Grant</h1>");
    }

    @AfterEach
    void stop() {
        site.close();
    }

    @Test
    void publicPageIsRead() throws IOException {
        var reading = read(PAGE + "#apply");

        assertThat(reading.outcome()).isEqualTo(FetchOutcome.READ);
        assertThat(reading.statusCode()).isEqualTo(200);
        assertThat(reading.page()).isNotNull();
        assertThat(reading.page().address()).isEqualTo(PAGE);
        assertThat(reading.page().copy()).contains("<h1>Growth Grant</h1>");
        assertThat(site.asked()).containsExactly(ROBOTS, PAGE);
    }

    @Test
    void everyRequestSaysWhoWeAreAndNothingElseAboutUs() throws IOException {
        site.on(PAGE, exchange -> {
            exchange.getResponseHeaders().set("Set-Cookie", "id=1");
            exchange.getResponseHeaders().set("Location", "/two");
            answer(302, "text/html", "").handle(exchange);
        });
        site.page("https://funding.example/two", "<p>Two</p>");

        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.READ);
        assertThat(site.requests()).hasSize(3).allSatisfy(request -> {
            assertThat(request.headers().get("User-agent"))
                    .containsExactly("GOVUK-Business-Funding-Validator/1.0 (+" + CONTACT + ")");
            assertThat(request.headers()).doesNotContainKeys("Cookie", "Authorization", "Referer");
        });
    }

    @Test
    void nothingIsFetchedWithoutContactAddress() throws IOException {
        try (var client = site.client("", QUICK)) {
            assertThatIllegalStateException()
                    .isThrownBy(() -> new PageReader(client, QUICK).read(PAGE))
                    .withMessageContaining("SITE_CONTACT");
        }
        assertThat(site.requests()).isEmpty();
    }

    // Addresses that lead inside

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://inside.example/",
                "https://cloud.example/latest/meta-data/",
                "https://both.example/",
                "https://127.0.0.1/",
                "https://127.1/",
                "https://2130706433/",
                "https://169.254.169.254/",
                "https://[::1]/",
                "https://[::ffff:10.0.0.1]/",
                "http://funding.example/grant",
                "not an address"
            })
    void addressThatLeadsInsideOrIsNotSecureIsRefused(String address) throws IOException {
        assertThat(read(address)).isEqualTo(new PageReading(FetchOutcome.ADDRESS_NOT_ALLOWED, null, null));
        assertThat(site.requests()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://inside.example/", "https://cloud.example/", "https://127.0.0.1/", "https://[::1]/",
                "//169.254.169.254/latest/", "http://funding.example/", "https://funding.example:8443/",
                        "file:///etc/hosts"
            })
    void redirectThatLeadsInsideOrIsNotSecureIsRefused(String location) throws IOException {
        site.redirect(PAGE, location);

        assertThat(read(PAGE)).isEqualTo(new PageReading(FetchOutcome.ADDRESS_NOT_ALLOWED, null, null));
        assertThat(site.asked()).containsExactly(ROBOTS, PAGE);
    }

    @Test
    void redirectOfTheRulesThatLeadsInsideIsRefused() throws IOException {
        site.redirect(ROBOTS, "https://inside.example/robots.txt");

        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.ADDRESS_NOT_ALLOWED);
        assertThat(site.asked()).containsExactly(ROBOTS);
    }

    // Redirects

    @Test
    void redirectIsFollowedToAnotherSiteAndTheFinalAddressKept() throws IOException {
        site.redirect(PAGE, "/moved here").redirect("https://funding.example/moved%20here", OTHER_PAGE);

        var reading = read(PAGE);

        assertThat(reading.page()).isNotNull();
        assertThat(reading.page().address()).isEqualTo(OTHER_PAGE);
        assertThat(site.asked())
                .containsExactly(ROBOTS, PAGE, "https://funding.example/moved%20here", OTHER_ROBOTS, OTHER_PAGE);
    }

    @Test
    void redirectsAreFollowedFiveTimesAndNoMore() throws IOException {
        for (int i = 1; i <= 5; i++) {
            site.redirect("https://funding.example/" + i, i == 5 ? PAGE : "/" + (i + 1));
        }
        assertThat(read("https://funding.example/1").outcome()).isEqualTo(FetchOutcome.READ);

        site.redirect(PAGE, PAGE);
        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.TOO_MANY_REDIRECTS);
    }

    // The site's rules for automated reading

    @ParameterizedTest
    @ValueSource(
            strings = {
                "User-agent: *\nDisallow: /grant",
                "User-agent: *\nDisallow: /",
                "User-agent: *\nAllow: /\n\nUser-agent: GOVUK-Business-Funding-Validator\nDisallow: /",
                "User-agent: *\nDisallow: /*rant$",
                "User-agent: *\nCrawl-delay: 3600"
            })
    void pageTheSitesRulesForbidIsNotFetched(String rules) throws IOException {
        site.on(ROBOTS, answer(200, "text/plain", rules));

        assertThat(read(PAGE)).isEqualTo(new PageReading(FetchOutcome.FORBIDDEN_BY_SITE, null, null));
        assertThat(site.asked()).containsExactly(ROBOTS);
    }

    @Test
    void pageAnotherSitesRulesForbidIsNotFetchedAfterRedirect() throws IOException {
        site.redirect(PAGE, OTHER_PAGE).on(OTHER_ROBOTS, answer(200, "text/plain", "User-agent: *\nDisallow: /"));

        assertThat(read(PAGE)).isEqualTo(new PageReading(FetchOutcome.FORBIDDEN_BY_SITE, null, null));
        assertThat(site.asked()).containsExactly(ROBOTS, PAGE, OTHER_ROBOTS);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "User-agent: *\nDisallow: /private",
                "User-agent: another-robot\nDisallow: /",
                "User-agent: *\nDisallow: /\n\nUser-agent: govuk-business-funding-validator\nAllow: /",
                "<html><body>Not rules at all</body></html>",
                ""
            })
    void pageTheRulesDoNotForbidIsFetched(String rules) throws IOException {
        site.on(ROBOTS, answer(200, "text/plain", rules));

        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.READ);
    }

    // The standard for these rules says to take this as "read nothing" (RFC 9309).
    @ParameterizedTest
    @ValueSource(ints = {429, 500, 503})
    void pageIsNotFetchedIfTheSiteCannotSayWhatItsRulesAre(int status) throws IOException {
        site.on(ROBOTS, answer(status, "text/plain", ""));

        assertThat(read(PAGE)).isEqualTo(new PageReading(FetchOutcome.SITE_FAILED, status, null));
        assertThat(site.asked()).doesNotContain(PAGE);
    }

    @Test
    void pageIsNotFetchedIfTheRulesCannotBeReachedForRedirects() throws IOException {
        site.redirect(ROBOTS, ROBOTS);
        assertThat(read(PAGE)).isEqualTo(new PageReading(FetchOutcome.SITE_FAILED, 302, null));

        // The site of the page exists, so this is not "not found".
        site.redirect(ROBOTS, "https://no-such-site.example/robots.txt");
        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.SITE_FAILED);
        assertThat(site.asked()).doesNotContain(PAGE);
    }

    @Test
    void siteThatAsksForLongerBetweenRequestsIsGivenIt() throws IOException {
        site.on(ROBOTS, answer(200, "text/plain", "User-agent: *\nCrawl-delay: 1"));

        read(PAGE);

        assertThat(gaps()).hasSize(1).allSatisfy(gap -> assertThat(gap).isGreaterThanOrEqualTo(NEARLY_ONE_SECOND));
    }

    // How often a site is asked

    @Test
    void pagesFromOneSiteAreFetchedAtLeastOneSecondApartEvenAtTheSameTime() throws Exception {
        try (var client = site.client(CONTACT, PageLimits.USUAL);
                var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var reader = new PageReader(client, PageLimits.USUAL);
            var readings = List.of(threads.submit(() -> reader.read(PAGE)), threads.submit(() -> reader.read(PAGE)));
            for (var reading : readings) {
                assertThat(reading.get().outcome()).isEqualTo(FetchOutcome.READ);
            }
        }

        assertThat(gaps()).hasSize(3).allSatisfy(gap -> assertThat(gap).isGreaterThanOrEqualTo(NEARLY_ONE_SECOND));
    }

    // Pages that cannot be read

    @ParameterizedTest
    @CsvSource({
        "404, NOT_FOUND, 1", "410, NOT_FOUND, 1", "401, REFUSED, 1", "403, REFUSED, 1", "429, REFUSED, 1",
        "451, REFUSED, 1", "304, SITE_FAILED, 1", "500, SITE_FAILED, 2", "503, SITE_FAILED, 2", "204, NOT_READABLE, 1"
    })
    void statusOfTheSiteIsRecordedAndOnlyFailureIsTriedAgain(int status, FetchOutcome outcome, int times)
            throws IOException {
        site.on(PAGE, answer(status, "text/html", ""));

        assertThat(read(PAGE)).isEqualTo(new PageReading(outcome, status, null));
        assertThat(site.asked().stream().filter(PAGE::equals)).hasSize(times);
    }

    @Test
    void pageThatWorksTheSecondTimeIsRead() throws IOException {
        var tries = new AtomicInteger();
        site.on(
                PAGE,
                exchange -> answer(tries.incrementAndGet() == 1 ? 502 : 200, "text/html", "<p>Back</p>")
                        .handle(exchange));

        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.READ);
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/pdf", "text/plain", "application/json", "image/png", "nonsense"})
    void onlyWebPagesAreRead(String type) throws IOException {
        site.on(PAGE, answer(200, type, "<p>Text</p>"));

        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.NOT_READABLE);
    }

    @Test
    void pageWithNoTextUntilItsScriptsRunIsNotReadable() throws IOException {
        site.page(PAGE, "<body><div id='app'></div><script>show()</script></body>");

        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.NOT_READABLE);
    }

    @Test
    void siteThatDoesNotExistIsNotFound() throws IOException {
        assertThat(read("https://no-such-site.example/"))
                .isEqualTo(new PageReading(FetchOutcome.NOT_FOUND, null, null));
    }

    @Test
    void pageOfTheLargestSizeIsReadAndOneByteMoreIsNot() throws IOException {
        site.page(PAGE, "a".repeat(QUICK.bytes()));
        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.READ);

        site.page(PAGE, "a".repeat(QUICK.bytes() + 1));
        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.TOO_LARGE);
    }

    // Small to send, and very large once it is unpacked.
    @Test
    void pageThatUnpacksToMoreThanTheLimitIsTooLarge() throws IOException {
        var packed = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(packed)) {
            for (int i = 0; i < 200; i++) {
                gzip.write(new byte[100_000]);
            }
        }
        assertThat(packed.size()).isLessThan(QUICK.bytes());
        site.on(PAGE, exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Content-Type", "text/html");
                exchange.getResponseHeaders().set("Content-Encoding", "gzip");
                exchange.sendResponseHeaders(200, packed.size());
                exchange.getResponseBody().write(packed.toByteArray());
            }
        });

        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.TOO_LARGE);
    }

    @Test
    void pageThatNeverEndsIsLeftAtTheLimit() throws IOException {
        site.on(PAGE, exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/html");
            exchange.sendResponseHeaders(200, 0);
            while (true) {
                exchange.getResponseBody().write(new byte[10_000]);
            }
        });

        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.TOO_LARGE);
    }

    // It would time out if any of it were waited for.
    @ParameterizedTest
    @CsvSource({"200, application/pdf, NOT_READABLE", "404, text/html, NOT_FOUND", "403, text/html, REFUSED"})
    void answerThatIsNotWantedIsNotDownloaded(int status, String type, FetchOutcome outcome) throws IOException {
        site.on(PAGE, exchange -> {
            exchange.getResponseHeaders().set("Content-Type", type);
            exchange.sendResponseHeaders(status, 50_000);
            exchange.getResponseBody().flush();
            pause(Duration.ofSeconds(3));
        });

        assertThat(read(PAGE)).isEqualTo(new PageReading(outcome, status, null));
        assertThat(site.asked()).containsExactly(ROBOTS, PAGE);
    }

    // A page of 60 kilobytes that would give a copy of 20 megabytes.
    @Test
    void pageWhoseCopyWouldBeVeryLargeIsTooLarge() throws IOException {
        site.page(PAGE, "<base href='https://funding.example/" + "a".repeat(1900) + "/'>" + "<a href=x>".repeat(6000));

        assertThat(read(PAGE)).isEqualTo(new PageReading(FetchOutcome.TOO_LARGE, 200, null));
    }

    @Test
    void failureOfTheSiteIsRecordedAsThatWhenThereIsNoTimeToTryAgain() throws IOException {
        var limits = new PageLimits(
                QUICK.gap(), QUICK.request(), Duration.ofSeconds(4), Duration.ofSeconds(3), QUICK.bytes());
        site.on(PAGE, answer(503, "text/html", ""));

        assertThat(read(PAGE, limits)).isEqualTo(new PageReading(FetchOutcome.SITE_FAILED, 503, null));
        assertThat(site.asked()).containsExactly(ROBOTS, PAGE);
    }

    @Test
    void siteThatDoesNotAnswerIsTimedOutAfterTwoTries() throws IOException {
        site.on(PAGE, exchange -> pause(Duration.ofSeconds(3)));

        assertThat(read(PAGE)).isEqualTo(new PageReading(FetchOutcome.TIMED_OUT, null, null));
        assertThat(site.asked()).containsExactly(ROBOTS, PAGE, PAGE);
    }

    // Each piece comes quickly, so only a limit on the whole request stops it.
    @Test
    void siteThatSendsLittleAtTimeIsTimedOut() throws IOException {
        site.on(PAGE, exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/html");
            exchange.sendResponseHeaders(200, 0);
            for (int i = 0; i < 100; i++) {
                exchange.getResponseBody().write('a');
                exchange.getResponseBody().flush();
                pause(Duration.ofMillis(50));
            }
        });
        long start = System.nanoTime();

        assertThat(read(PAGE).outcome()).isEqualTo(FetchOutcome.TIMED_OUT);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void pageIsGivenUpWhenItsWholeTimeIsUp() throws IOException {
        var limits = new PageLimits(
                Duration.ofMillis(400), QUICK.request(), QUICK.pauseBeforeRetry(), Duration.ofMillis(1000), 1000);
        site.redirect(PAGE, PAGE);

        assertThat(read(PAGE, limits).outcome()).isEqualTo(FetchOutcome.TIMED_OUT);
        assertThat(site.requests()).hasSizeLessThanOrEqualTo(3);
    }

    @Test
    void siteWithCertificateForAnotherNameIsNotRead() throws IOException {
        assertThat(read("https://" + StandInSite.NOT_ON_CERTIFICATE + "/").outcome())
                .isEqualTo(FetchOutcome.SITE_FAILED);
        assertThat(site.requests()).isEmpty();
    }

    // The usual set-up trusts the certificates that browsers do, and not the one the stand-in made for itself.
    @Test
    void siteWithCertificateNobodyVouchesForIsNotRead() throws IOException {
        try (var stranger = new SiteClient(
                CONTACT,
                QUICK,
                new SystemDefaultDnsResolver() {
                    @Override
                    public InetAddress[] resolve(String host) {
                        return new InetAddress[] {InetAddress.getLoopbackAddress()};
                    }
                },
                host -> site.port(),
                DefaultClientTlsStrategy.createDefault())) {
            assertThat(new PageReader(stranger, QUICK).read(PAGE).outcome()).isEqualTo(FetchOutcome.SITE_FAILED);
        }
        assertThat(site.requests()).isEmpty();
    }

    private PageReading read(String address) throws IOException {
        return read(address, QUICK);
    }

    private PageReading read(String address, PageLimits limits) throws IOException {
        try (var client = site.client(CONTACT, limits)) {
            return new PageReader(client, limits).read(address);
        }
    }

    private List<Duration> gaps() {
        var requests = site.requests();
        return IntStream.range(1, requests.size())
                .mapToObj(i -> Duration.ofNanos(
                        requests.get(i).nanoTime() - requests.get(i - 1).nanoTime()))
                .toList();
    }

    private static void pause(Duration time) {
        try {
            Thread.sleep(time);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
