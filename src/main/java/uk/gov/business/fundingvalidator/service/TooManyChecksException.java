package uk.gov.business.fundingvalidator.service;

import java.time.Duration;

public final class TooManyChecksException extends ApiException {

    private final Duration wait;

    /** @param wait how long until the person can ask for another */
    public TooManyChecksException(int most, Duration wait) {
        super("One person can ask for " + most + " checks in an hour. Try again later");
        this.wait = wait;
    }

    public Duration getWait() {
        return wait;
    }
}
