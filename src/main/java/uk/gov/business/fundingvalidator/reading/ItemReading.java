package uk.gov.business.fundingvalidator.reading;

import java.util.List;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.Mark;

/**
 * What was read for one data item.
 *
 * @param found one value if the mark is clear, one or more if it is unclear, and otherwise none
 */
public record ItemReading(Mark mark, List<Found> found) {

    /**
     * @param value null if the page says something that could not be read with certainty. The evidence has its words
     * @param evidence each place on the page that gives this value
     */
    public record Found(@Nullable Value value, List<Evidence> evidence) {}
}
