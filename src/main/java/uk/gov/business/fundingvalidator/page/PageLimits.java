package uk.gov.business.fundingvalidator.page;

import java.time.Duration;

/**
 * How much time and space a page is given. The tests use shorter times.
 *
 * @param gap the least time between two requests to one site
 * @param request how long one request can take, from connecting to the last of the answer
 * @param pauseBeforeRetry how long to wait before trying a request again
 * @param whole how long a page can take altogether, with its redirects, waits and second tries
 * @param bytes the largest page that is read
 */
public record PageLimits(Duration gap, Duration request, Duration pauseBeforeRetry, Duration whole, int bytes) {

    public static final PageLimits USUAL = new PageLimits(
            Duration.ofSeconds(1),
            Duration.ofSeconds(20),
            Duration.ofSeconds(5),
            Duration.ofMinutes(2),
            3 * 1024 * 1024);
}
