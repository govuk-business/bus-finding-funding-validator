package uk.gov.business.fundingvalidator.fundingdata;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** Reads what the funding data API says a scheme can be, and tells it which pages have not changed. */
public interface FundingDataSource {

    /**
     * @throws FundingDataNotSetUpException if the validator has not been told where the API is, or has no token for it
     * @throws FundingDataNotAvailableException if the API could not be read
     */
    FundingData read();

    /**
     * The same, but gives up sooner, because a person is waiting for the answer.
     *
     * @throws FundingDataNotSetUpException if the validator has not been told where the API is, or has no token for it
     * @throws FundingDataNotAvailableException if the API could not be read in time
     */
    FundingData readWhileSomeoneWaits();

    /**
     * The schemes the API publishes now.
     *
     * @throws FundingDataNotSetUpException if the validator has not been told where the API is, or has no token for it
     * @throws FundingDataNotAvailableException if the API could not be read
     */
    List<PublishedScheme> published();

    /**
     * One scheme as the API publishes it now. None if it does not hold the scheme.
     *
     * @throws FundingDataNotSetUpException if the validator has not been told where the API is, or has no token for it
     * @throws FundingDataNotAvailableException if the API could not be read
     */
    Optional<PublishedScheme> published(String schemeId);

    /**
     * Records with the API that a scheme's page was read and had not changed since the time before. It is all the
     * validator can change there.
     *
     * @param url the page, as the API publishes it for the scheme. The API refuses it if the scheme now has another
     * @param unchangedOn the day it was read
     * @throws FundingDataNotSetUpException if the validator has not been told where the API is, or has no token for it
     * @throws FundingDataNotAvailableException if the API could not be reached, or did not accept it
     */
    void recordPageUnchanged(String schemeId, String url, LocalDate unchangedOn);
}
