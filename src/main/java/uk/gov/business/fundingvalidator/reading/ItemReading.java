package uk.gov.business.fundingvalidator.reading;

import java.util.List;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.Mark;

/**
 * What was read for one data item.
 *
 * @param found one value if the mark is clear, and one or more if it is unclear. For a data item that is for a person to
 *     decide, what a site says about it in its own words, if anything. Otherwise none
 */
public record ItemReading(Mark mark, List<Found> found) {

    /**
     * @param value null if the page says something that could not be read with certainty. The evidence has its words
     * @param evidence each place on the page that gives this value
     */
    public record Found(@Nullable Value value, List<Evidence> evidence) {}
}
