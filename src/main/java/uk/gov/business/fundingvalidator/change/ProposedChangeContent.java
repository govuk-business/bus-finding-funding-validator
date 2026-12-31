package uk.gov.business.fundingvalidator.change;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import uk.gov.business.fundingvalidator.constants.Mark;
import uk.gov.business.fundingvalidator.draft.DraftContent.FoundValue;

/**
 * What a proposed change holds, as it is kept.
 *
 * @param items the data items that code reads differently from before and that differ from what is published, under
 *     their names in the funding data API. There can be none, as code does not read every sentence
 * @param linesRemoved the lines of the page that are no longer there
 * @param linesAdded the lines that were not there before
 * @param scheme every value of the scheme as it was published when the change was found, to tell whether it has been
 *     changed since
 */
public record ProposedChangeContent(
        Map<String, Item> items, List<String> linesRemoved, List<String> linesAdded, JsonNode scheme) {

    /** For a proposal that is not about a change to the page. */
    public static ProposedChangeContent withoutChange(JsonNode scheme) {
        return new ProposedChangeContent(Map.of(), List.of(), List.of(), scheme);
    }

    /**
     * One data item that differs.
     *
     * @param published the value that is published. Null if there is none
     * @param mark how sure code is of what the page says now
     * @param values what the page says now, each with the words it came from. None if it no longer says
     * @param problems why a value could not be published as it is, in words to show a person
     */
    public record Item(
            @Schema(types = {"object", "string", "number", "boolean", "array", "null"}) @Nullable JsonNode published,

            Mark mark,
            List<FoundValue> values,
            List<String> problems) {

        // Read back from the database, a null is a node that holds null.
        public Item {
            published = published == null || published.isNull() ? null : published;
        }
    }
}
