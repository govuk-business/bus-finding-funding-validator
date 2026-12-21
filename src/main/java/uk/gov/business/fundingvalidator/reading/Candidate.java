package uk.gov.business.fundingvalidator.reading;

import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.DataItem;

/**
 * Something on the page that could give the value of a data item.
 *
 * @param sure whether it says what the data item is, and not something that is often different. One that is not sure is
 *     used only if there is nothing better
 * @param certain whether the value can be relied on. If not, a person has to look, whatever else is found
 * @param value null if the words could not be read with certainty
 * @param text the words on the page
 */
record Candidate(
        DataItem item,
        boolean sure,
        boolean certain,
        @Nullable Value value,
        String text) {

    Candidate(DataItem item, boolean sure, @Nullable Value value, String text) {
        this(item, sure, value != null, value, text);
    }
}
