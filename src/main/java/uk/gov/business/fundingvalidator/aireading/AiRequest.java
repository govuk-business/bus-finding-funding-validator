package uk.gov.business.fundingvalidator.aireading;

import java.util.List;
import uk.gov.business.fundingvalidator.fundingdata.Sector;

/**
 * What the AI reader is given: one page, and the list to choose sectors from. The list of areas is not given, as code
 * matches the names of places.
 *
 * @param text the words of the page, as {@link uk.gov.business.fundingvalidator.reading.PageText} gives them
 * @param sectors the sectors a scheme can be for, from the funding data API
 */
public record AiRequest(String text, List<Sector> sectors) {

    public AiRequest {
        sectors = List.copyOf(sectors);
    }
}
