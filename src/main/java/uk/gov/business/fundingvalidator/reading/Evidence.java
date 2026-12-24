package uk.gov.business.fundingvalidator.reading;

import java.time.Instant;

/**
 * Where something was read.
 *
 * @param address the page
 * @param text the words on the page
 * @param readBy how it was read
 * @param fetchedAt when the page was fetched, which is when it said this. Reading the copy again does not change it
 */
public record Evidence(String address, String text, ReadBy readBy, Instant fetchedAt) {

    public enum ReadBy {
        CODE,
        /** Suggested by the AI reader, and never taken as clear. The words are checked by code to be on the page. */
        AI
    }
}
