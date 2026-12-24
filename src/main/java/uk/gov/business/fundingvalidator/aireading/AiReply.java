package uk.gov.business.fundingvalidator.aireading;

import java.util.List;
import org.jspecify.annotations.Nullable;
import uk.gov.business.fundingvalidator.constants.AiPageKind;
import uk.gov.business.fundingvalidator.constants.AiSaid;

/**
 * The set format of what the AI reader says about a page. There is one part for each data item it reads, added by
 * name, and nothing else: no comment, no explanation and no score.
 *
 * <p>Every value comes with the sentence of the page that gives it, copied as it is written. Code checks each one, so
 * nothing here is used as it stands: see {@link AiReplyCheck}.
 *
 * @param pageKind what the page is about. Only a page about one scheme gives values
 * @param pageKindWords the words of the page that show it
 */
public record AiReply(
        AiPageKind pageKind, @Nullable String pageKindWords, Amount amount, Areas areas, Sectors sectors) {

    public AiReply {
        needs(pageKind, "the kind of page");
        needs(amount, "the amount");
        needs(areas, "the areas");
        needs(sectors, "the sectors");
    }

    /**
     * How much one business can get.
     *
     * @param said given, or not said. An amount has no "no limit": either end is left out instead. One that says "no
     *     limit" is taken as not said, so the format that a model is given must not offer it for an amount
     * @param min the least, in pounds. Null if the page gives none
     * @param max the most, in pounds. Null if the page gives none
     * @param sentence the sentence that gives the amount
     */
    public record Amount(
            AiSaid said,
            @Nullable Long min,
            @Nullable Long max,
            @Nullable String sentence) {

        public Amount {
            needs(said, "whether the page gives the amount");
        }
    }

    /**
     * Where a business must be.
     *
     * @param said given, no limit if the page says the whole of the UK, or not said
     * @param sentence where there is no limit, the sentence that says so
     * @param places where it is given, each place
     */
    public record Areas(AiSaid said, @Nullable String sentence, List<Place> places) {

        public Areas {
            needs(said, "whether the page gives the areas");
            places = places == null ? List.of() : List.copyOf(places);
        }
    }

    /**
     * @param name the name of the place as the page writes it. Code matches it to the list of areas
     * @param sentence the sentence that names it
     */
    public record Place(@Nullable String name, @Nullable String sentence) {}

    /**
     * The sectors a business must be in.
     *
     * @param said given if the scheme is only for some sectors, no limit if the page says it is open to all, or not said
     * @param sentence where there is no limit, the sentence that says so
     * @param values where it is given, each sector
     */
    public record Sectors(AiSaid said, @Nullable String sentence, List<SectorValue> values) {

        public Sectors {
            needs(said, "whether the page gives the sectors");
            values = values == null ? List.of() : List.copyOf(values);
        }
    }

    /**
     * @param code the sector's code on the funding data API's list
     * @param sentence the sentence that shows the scheme is for it
     */
    public record SectorValue(
            @Nullable String code, @Nullable String sentence) {}

    // A reply read from JSON can lack a part, whatever the code says of nulls.
    private static void needs(@Nullable Object part, String what) {
        if (part == null) {
            throw new IllegalArgumentException("The reply is not in the set format: it does not give " + what);
        }
    }
}
