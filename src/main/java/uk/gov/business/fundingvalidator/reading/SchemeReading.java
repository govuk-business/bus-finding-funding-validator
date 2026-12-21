package uk.gov.business.fundingvalidator.reading;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import uk.gov.business.fundingvalidator.constants.DataItem;

/**
 * What code can read about a scheme from one page.
 *
 * @param items every data item, whether or not the page says anything about it
 * @param parts in the order they are on the page
 */
public record SchemeReading(Map<DataItem, ItemReading> items, List<PagePart> parts) {

    public ItemReading item(DataItem item) {
        return Objects.requireNonNull(items.get(item));
    }
}
