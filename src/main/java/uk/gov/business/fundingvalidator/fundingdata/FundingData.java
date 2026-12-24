package uk.gov.business.fundingvalidator.fundingdata;

import java.util.List;

/**
 * What the funding data API says a scheme can be, read at one time.
 *
 * @param sectors the sectors a scheme can be for. Only what the AI reader suggests is checked against them
 */
public record FundingData(SchemeFormat format, AreaList areas, List<Sector> sectors) {}
