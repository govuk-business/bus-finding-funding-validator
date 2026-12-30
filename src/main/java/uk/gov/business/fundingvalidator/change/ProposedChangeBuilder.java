package uk.gov.business.fundingvalidator.change;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import uk.gov.business.fundingvalidator.change.ProposedChangeContent.Item;
import uk.gov.business.fundingvalidator.constants.DataItem;
import uk.gov.business.fundingvalidator.draft.DraftBuilder;
import uk.gov.business.fundingvalidator.draft.DraftContent;
import uk.gov.business.fundingvalidator.fundingdata.FundingData;
import uk.gov.business.fundingvalidator.fundingdata.PublishedScheme;
import uk.gov.business.fundingvalidator.reading.PageComparison;
import uk.gov.business.fundingvalidator.reading.SchemeReader;

/**
 * Compares the page of a published scheme with an earlier copy of it, and with the scheme.
 *
 * <p>Only a data item that has changed on the page is proposed. One that was already different from the scheme stays out,
 * as a person chose what to publish when the page said the same as it does now.
 */
public final class ProposedChangeBuilder {

    private ProposedChangeBuilder() {}

    /**
     * @param before the page from before it changed
     * @param now the page as it is now
     * @return none if nothing that could matter to a business is different between the two
     */
    public static Optional<ProposedChangeContent> build(
            FundingData data, PublishedScheme scheme, PageComparison.Copy before, PageComparison.Copy now) {
        PageComparison comparison = PageComparison.between(before, now);
        if (!comparison.hasChanged()) {
            return Optional.empty();
        }
        var page =
                new DraftBuilder.Page(now.address(), SchemeReader.read(now.markup(), now.address(), now.fetchedAt()));
        // Which details a scheme can have depends on its type. The one that is published counts, not what the page
        // says.
        JsonNode type = scheme.values().get(DataItem.TYPE.apiName());
        Map<String, JsonNode> answers = type == null ? Map.of() : Map.of(DataItem.TYPE.apiName(), type);
        Map<String, DraftContent.Item> read =
                DraftBuilder.build(data, List.of(page), answers).items();
        var items = new LinkedHashMap<String, Item>();
        for (DataItem changed : comparison.items()) {
            DraftContent.Item item = read.get(changed.apiName());
            JsonNode published = scheme.values().get(changed.apiName());
            // The API may no longer have the data item.
            if (item != null && !saysWhatIsPublished(item, published)) {
                items.put(changed.apiName(), new Item(published, item.mark(), item.values(), item.problems()));
            }
        }
        PageComparison kept = comparison.shortened();
        return Optional.of(new ProposedChangeContent(items, kept.removed(), kept.added(), scheme.values()));
    }

    private static boolean saysWhatIsPublished(DraftContent.Item item, @Nullable JsonNode published) {
        if (item.values().isEmpty()) {
            return isNothing(published);
        }
        return item.values().size() == 1
                && item.values().getFirst().value() != null
                && isSame(item.values().getFirst().value(), published);
    }

    /**
     * Whether two values from the funding data API mean the same. The order of a list makes no difference, and neither does
     * whether a value that is not there is left out or null.
     */
    public static boolean isSame(@Nullable JsonNode one, @Nullable JsonNode other) {
        return plain(one).equals(plain(other));
    }

    private static boolean isNothing(@Nullable JsonNode value) {
        return isSame(value, null);
    }

    // Nothing is an empty text, and so is an object or a list with nothing in it.
    private static Object plain(@Nullable JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return "";
        }
        if (node.isObject()) {
            var values = new TreeMap<String, Object>();
            node.properties().forEach(entry -> {
                Object value = plain(entry.getValue());
                if (!value.equals("")) {
                    values.put(entry.getKey(), value);
                }
            });
            return values.isEmpty() ? "" : values;
        }
        if (node.isArray()) {
            var values = new HashSet<Object>();
            node.forEach(value -> values.add(plain(value)));
            values.remove("");
            return values.isEmpty() ? "" : values;
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        // A number can be held in more than one way, such as 5000 as an int or a long.
        return node.isNumber() ? node.decimalValue().stripTrailingZeros() : node.asString();
    }
}
