package uk.gov.business.fundingvalidator.page;

import java.net.SocketTimeoutException;
import java.time.Duration;

/** The moment by which a page must have been read. */
record Deadline(long nanoTime) {

    static Deadline in(Duration time) {
        return new Deadline(System.nanoTime() + time.toNanos());
    }

    Duration left() {
        return Duration.ofNanos(nanoTime - System.nanoTime());
    }

    /** Waits, unless the wait would go past the deadline. */
    void pause(Duration time) throws SocketTimeoutException {
        if (time.compareTo(left()) >= 0) {
            throw new SocketTimeoutException("The page would take too long");
        }
        try {
            Thread.sleep(time);
        } catch (InterruptedException e) {
            // The validator is stopping. That says nothing about the page, so it is not a result to record.
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Stopped while waiting to fetch a page", e);
        }
    }
}
