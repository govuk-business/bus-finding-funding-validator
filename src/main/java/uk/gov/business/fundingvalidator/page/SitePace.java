package uk.gov.business.fundingvalidator.page;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Keeps requests to any one site apart. It is held in memory, so it covers one running copy of the validator. A second
 * copy would need it to be in the database.
 */
final class SitePace {

    // Longer than any gap a site can ask for, so a site is forgotten only when it no longer matters.
    private static final long FORGET_AFTER = Duration.ofMinutes(10).toNanos();

    // When the last request to each site was made, or will be.
    private final Map<String, Long> lastRequest = new HashMap<>();

    /** Waits until this site can be asked for something. Those waiting for one site are let through one at a time. */
    void waitForTurn(String host, Duration gap, Deadline deadline) throws SocketTimeoutException {
        deadline.pause(takeTurn(host, gap, deadline));
    }

    private synchronized Duration takeTurn(String host, Duration gap, Deadline deadline) throws SocketTimeoutException {
        long now = System.nanoTime();
        lastRequest.values().removeIf(last -> now - last > FORGET_AFTER);

        Long last = lastRequest.get(host);
        long wait = last == null ? 0 : Math.max(0, last + gap.toNanos() - now);
        if (wait >= deadline.left().toNanos()) {
            // No turn is taken, so nobody else waits for a request that will not be made.
            throw new SocketTimeoutException("The page would take too long");
        }
        lastRequest.put(host, now + wait);
        return Duration.ofNanos(wait);
    }
}
