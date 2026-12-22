package uk.gov.business.fundingvalidator.fundingdata;

/** Reads what the funding data API says a scheme can be. */
public interface FundingDataSource {

    /**
     * @throws FundingDataNotSetUpException if the validator has not been told where the API is, or has no token for it
     * @throws FundingDataNotAvailableException if the API could not be read
     */
    FundingData read();
}
