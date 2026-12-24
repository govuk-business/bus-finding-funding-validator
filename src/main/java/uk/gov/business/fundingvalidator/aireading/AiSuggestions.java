package uk.gov.business.fundingvalidator.aireading;

import java.util.List;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;
import uk.gov.business.fundingvalidator.reading.ItemReading;

/**
 * What stands of the AI reader's reply for one page, once code has checked it. They are suggestions for a person, and
 * never values to publish as they are.
 *
 * @param pageKindWords the words of the page that show what kind it is. Null if it gave none that are on the page
 * @param notOnPage how many values were left out because their words are not on the page
 * @param notOnList how many sectors were left out because they are not on the funding data API's list
 */
public record AiSuggestions(
        AiPageKind pageKind,
        @Nullable String pageKindWords,
        Item amount,
        Item areas,
        Item sectors,
        int notOnPage,
        int notOnList) {

    /**
     * One data item.
     *
     * @param said what stands of what the reader said. It is given only if a value stands, and no limit only if the
     *     sentence that says so is on the page
     * @param words where there is no limit, the sentence that says so
     * @param found where it is given, each value with the sentence it came from. An amount is one value, or none where
     *     its figures did not stand. An area is the name of a place, as the page writes it. A sector is its code
     */
    public record Item(AiSaid said, @Nullable String words, List<ItemReading.Found> found) {

        static final Item NOT_SAID = new Item(AiSaid.NOT_SAID, null, List.of());

        public Item {
            found = List.copyOf(found);
        }
    }
}
